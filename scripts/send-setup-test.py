"""Exercise Super Admin provisioning/resend for the single authorized test recipient.

No credential, message body, or password-setup token is printed or persisted here.
"""
import argparse
import json
import os
from pathlib import Path
import urllib.error
import urllib.parse
import urllib.request

ROOT = Path(__file__).resolve().parents[1]


def read_settings(path):
    settings = {}
    if path.exists():
        for line in path.read_text(encoding='utf-8-sig').splitlines():
            if not line.strip() or line.lstrip().startswith('#'):
                continue
            name, value = line.split('=', 1)
            value = value.strip()
            if len(value) >= 2 and value[0] == value[-1] and value[0] in '\"\'':
                value = value[1:-1]
            settings[name.strip()] = value
    return settings


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--base-url', default='http://localhost:4200')
    parser.add_argument('--recipient', required=True, help='Explicit invitation recipient; never inferred from the SMTP sender')
    parser.add_argument('--full-name', required=True, help='Admin name to use only when creating a new invitation')
    parser.add_argument('--compose', action='store_true', help='Read root .env instead of .env.local')
    parser.add_argument('--resend-only', action='store_true',
                        help='Require an existing invited Admin; never create a replacement account')
    args = parser.parse_args()
    recipient = args.recipient.strip().lower()
    full_name = args.full_name.strip()
    if not recipient or '@' not in recipient or not full_name:
        parser.error('Provide the invitation recipient and Admin full name explicitly.')
    settings = dict(os.environ)
    settings.update(read_settings(ROOT / ('.env' if args.compose else '.env.local')))
    base = args.base_url.rstrip('/')
    access_token = ''

    def call(method, route, payload=None):
        headers = {'Content-Type': 'application/json'}
        if access_token:
            headers['Authorization'] = 'Bearer ' + access_token
        body = None if payload is None else json.dumps(payload).encode()
        request = urllib.request.Request(base + route, data=body, headers=headers, method=method)
        try:
            response = urllib.request.urlopen(request, timeout=20)
        except urllib.error.HTTPError as failure:
            response = failure
        with response:
            try:
                result = json.load(response)
            except (ValueError, UnicodeError):
                result = {}
            return response.status, response.headers.get('X-APIM-Mail-Delivery'), result

    status, _, auth = call('POST', '/api/auth/login', {
        'email': settings.get('APIM_ADMIN_EMAIL', 'admin@powerconnect.local'),
        'password': settings.get('APIM_ADMIN_PASSWORD', 'LocalDemo!2026'),
    })
    if status != 200:
        print(json.dumps({'stage': 'Super Admin login', 'httpStatus': status,
                          'code': auth.get('code', 'LOGIN_FAILED')}))
        return 1
    access_token = auth['accessToken']
    if auth['user']['role'] != 'SUPER_ADMIN':
        print(json.dumps({'stage': 'Super Admin login', 'code': 'SUPER_ADMIN_REQUIRED'}))
        return 1

    def find_account():
        status, _, page = call('GET', '/api/admin/accounts?' + urllib.parse.urlencode({'q': recipient, 'size': 100}))
        if status != 200:
            raise RuntimeError('Cannot inspect the existing Admin account safely.')
        matches = [a for a in page['items'] if a['email'].lower() == recipient]
        if len(matches) > 1:
            raise RuntimeError('Multiple exact recipient matches; no invitation was requested.')
        return matches[0] if matches else None

    before = find_account()
    if before is None and args.resend_only:
        print(json.dumps({'recipient': recipient, 'code': 'SETUP_RESEND_ACCOUNT_NOT_FOUND',
                          'generated': False, 'smtpAccepted': False,
                          'existingAccountPreserved': True,
                          'note': 'No account was created. Check that the application uses the existing account database.'}))
        return 1
    if before and before['status'] != 'INVITED':
        print(json.dumps({'recipient': recipient, 'code': 'EXISTING_ACCOUNT_PRESERVED',
                          'accountStatus': before['status'], 'generated': False,
                          'smtpAccepted': False, 'note': 'Setup resend is available only for invited accounts.'}))
        return 1
    route = '/api/admin/accounts' if before is None else '/api/admin/accounts/' + before['id'] + '/invite'
    payload = {'email': recipient, 'fullName': full_name} if before is None else {}
    status, delivery, response = call('POST', route, payload)
    after = find_account()
    preserved = after == before if status >= 400 else before is None or after['id'] == before['id']
    generated = status in (200, 201) and delivery in ('FILE', 'SMTP_ACCEPTED')
    print(json.dumps({'recipient': recipient, 'operation': 'create' if before is None else 'resend',
                      'httpStatus': status, 'code': response.get('code'),
                      'message': response.get('message') if status >= 400 else None,
                      'generated': generated, 'mailDelivery': delivery,
                      'smtpAccepted': generated and delivery == 'SMTP_ACCEPTED',
                      'inboxDeliveryConfirmed': False, 'existingAccountPreserved': preserved}))
    return 0 if generated and delivery == 'SMTP_ACCEPTED' else 1


if __name__ == '__main__':
    try:
        raise SystemExit(main())
    except (OSError, ValueError, KeyError, RuntimeError):
        print(json.dumps({'code': 'TEST_UNAVAILABLE', 'message': 'Check application health and local configuration; no credentials or links were printed.'}))
        raise SystemExit(1)
