#!/usr/bin/env python3
"""Fictional local upstream for the Sprint 4 demonstration. No HPS connection."""
from http.server import ThreadingHTTPServer, BaseHTTPRequestHandler
import os
import json
import time
import hmac
from pathlib import Path
EXPECTED_TOKEN = os.getenv('DEMO_UPSTREAM_TOKEN', '')
local_settings = Path(__file__).resolve().parent.parent / '.env.local'
if not EXPECTED_TOKEN and local_settings.exists():
    for setting in local_settings.read_text(encoding='utf-8-sig').splitlines():
        if setting.strip().startswith('APIM_DEMO_UPSTREAM_TOKEN='):
            EXPECTED_TOKEN = setting.split('=', 1)[1].strip().strip('\"\'')
class Echo(BaseHTTPRequestHandler):
    def handle_request(self):
        authenticated = bool(EXPECTED_TOKEN) and hmac.compare_digest(
            self.headers.get('Authorization', ''), 'Bearer ' + EXPECTED_TOKEN)
        if self.headers.get('X-API-Key') is not None or (EXPECTED_TOKEN and not authenticated):
            payload = b'{"code":"UPSTREAM_UNAUTHORIZED"}'
            self.send_response(401)
            self.send_header('Content-Type', 'application/json')
            self.send_header('Content-Length', str(len(payload)))
            self.end_headers()
            if self.command != 'HEAD': self.wfile.write(payload)
            return
        if self.path.split('?')[0].endswith('/slow'):
            time.sleep(2)
        data=self.rfile.read(min(int(self.headers.get('Content-Length',0)),4194304))
        payload=json.dumps({'service':'Local demonstration upstream','method':self.command,'path':self.path,'body':data.decode('utf-8',errors='replace'),'tokenAccepted':authenticated,'apiKeyReceived':False}).encode()
        self.send_response(200)
        self.send_header('Content-Type','application/json')
        self.send_header('Content-Length',str(len(payload)))
        self.end_headers()
        if self.command!='HEAD':
            try: self.wfile.write(payload)
            except BrokenPipeError: pass
    do_GET=do_POST=do_PUT=do_PATCH=do_DELETE=do_HEAD=do_OPTIONS=handle_request
    def log_message(self,*args): pass
if __name__=='__main__':
    print('Local demo upstream: http://localhost:9099/echo',flush=True)
    ThreadingHTTPServer((os.getenv('DEMO_BIND','127.0.0.1'),9099),Echo).serve_forever()
