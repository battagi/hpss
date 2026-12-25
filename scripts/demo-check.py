from pathlib import Path
import urllib.request,urllib.error,json,datetime
import argparse,uuid
parser=argparse.ArgumentParser(description='Create fictional demo data and verify local Sprint 4 HTTP workflows.')
parser.add_argument('--base-url',default='http://localhost:8080')
parser.add_argument('--compose',action='store_true',help='Use the packaged Docker environment')
args=parser.parse_args()
settings={}
settings_file=Path(__file__).resolve().parents[1]/('.env' if args.compose else '.env.local')
if settings_file.exists():
 for line in settings_file.read_text().splitlines():
  if line and not line.startswith('#'):
   k,v=line.split('=',1)
   settings[k]=v.strip().strip('\"\'')
if args.compose:
 args.base_url=settings['FRONTEND_URL']
base=args.base_url.rstrip('/');token=''
suffix=uuid.uuid4().hex[:8]
def call(method,path,payload=None,key=None):
 headers={}
 if path.startswith('/api/') and token: headers['Authorization']='Bearer '+token
 # APIM client access only. The backend supplies its separate upstream token.
 if key: headers['X-API-Key']=key
 data=json.dumps(payload).encode() if payload is not None else None
 if data:headers['Content-Type']='application/json'
 request=urllib.request.Request(base+path,data=data,headers=headers,method=method)
 try:
  r=urllib.request.urlopen(request,timeout=10);return r.status,json.loads(r.read() or b'null')
 except urllib.error.HTTPError as e:
  return e.code,json.loads(e.read() or b'null')
import time
for _ in range(10):
 status,auth=call('POST','/api/auth/login',{'email':settings.get('APIM_ADMIN_EMAIL','admin@powerconnect.local'),'password':settings.get('APIM_ADMIN_PASSWORD','LocalDemo!2026')})
 if status==200: break
 time.sleep(1)
else: raise AssertionError(('Login failed',status,auth))
token=auth['accessToken'];owner=auth['user']['id']
_,api=call('POST','/api/catalog',{'name':'Payment Sandbox '+suffix,'description':'Fictional local upstream for Sprint 4 demonstration','enabled':True})
assert 'id' in api,api
_,v=call('POST',f'/api/catalog/{api["id"]}/versions',{'label':'v1','upstreamUrl':settings.get('APIM_DEMO_UPSTREAM_URL','http://localhost:9099/echo'),'enabled':True,'timeoutMs':1000,'openapiDocument':json.dumps({'openapi':'3.0.3','info':{'title':'Local Demo','version':'1.0'},'paths':{}})})
assert 'id' in v,v
_,issued=call('POST','/api/keys',{'label':'Presentation key','applicationName':'Presentation client','ownerId':owner,'expiresAt':(datetime.datetime.now(datetime.timezone.utc)+datetime.timedelta(days=30)).isoformat(),'versionIds':[v['id']]})
assert 'secret' in issued,issued
key=issued['secret'];route='/gateway/'+v['id'];results=[]
for label,method,path,payload,k,expect in [
 ('GET preserves path and query','GET',route+'/ping?demo=1',None,key,200),
 ('POST preserves method and JSON','POST',route+'/payments?source=demo',{'amount':100,'currency':'MAD'},key,200),
 ('Missing key rejected','GET',route+'/ping',None,None,401),
 ('Upstream timeout','GET',route+'/slow',None,key,504)]:
 status,body=call(method,path,payload,k);assert status==expect,(label,status,body)
 if status==200 and 'apiKeyReceived' in body:
  assert body['apiKeyReceived'] is False
  if settings.get('APIM_UPSTREAM_AUTH_MODE')=='bearer': assert body['tokenAccepted'] is True
 results.append({'scenario':label,'status':status,'response':body})
policy='/api/rate-policies/'+issued['key']['id']+'/'+v['id']
status,_=call('PUT',policy,{'algorithm':'SLIDING_WINDOW_LOG','quota':1,'seconds':60})
assert status in (200,204),status
for expected in (200,429):
 status,_=call('GET',route+'/ping',key=key)
 assert status==expected,(status,expected)
 results.append({'scenario':'Rate policy decision','status':status})
status,_=call('DELETE',policy)
assert status in (200,204),status
_,nextkey=call('POST','/api/keys/'+issued['key']['id']+'/rotate',{})
status,body=call('GET',route+'/ping',key=key);assert status==401;results.append({'scenario':'Rotated old key rejected','status':status,'response':body})
status,body=call('GET',route+'/ping',key=nextkey['secret']);assert status==200;results.append({'scenario':'Replacement key accepted','status':status,'response':body})
call('POST','/api/keys/'+nextkey['key']['id']+'/revoke',{})
status,body=call('GET',route+'/ping',key=nextkey['secret']);assert status==401;results.append({'scenario':'Revoked key rejected','status':status,'response':body})
call('PUT','/api/catalog/'+api['id'],{'name':api['name'],'description':api['description'],'enabled':False})
status,body=call('GET',route+'/ping',key=key);assert status==503;results.append({'scenario':'Disabled API rejected','status':status,'response':body})
call('PUT','/api/catalog/'+api['id'],{'name':api['name'],'description':api['description'],'enabled':True})
status,body=call('DELETE',f'/api/catalog/{api["id"]}/versions/{v["id"]}');assert status==400;results.append({'scenario':'Deletion with dependencies guarded','status':status,'response':body})
# Never send an external email as a side effect of this gateway smoke test.
if settings.get('APIM_MAIL_DELIVERY','file')=='file':
 status,body=call('POST','/api/admin/accounts',{'email':'demo.admin.'+suffix+'@example.test','fullName':'Demo API Admin'});assert status==201
_,events=call('GET','/api/events');_,pipeline=call('GET','/api/events/pipeline')
output={'environment':'Local PowerConnect with fictional upstream','scenarios':results,'pipeline':pipeline,'eventCount':len(events),'recordedAt':datetime.datetime.now(datetime.timezone.utc).isoformat()}
(Path(__file__).resolve().parents[1]/'docs/demo-results.json').write_text(json.dumps(output,indent=2)+'\n');print(json.dumps({'checks':len(results),'statuses':[r['status'] for r in results],'pipeline':pipeline}))
