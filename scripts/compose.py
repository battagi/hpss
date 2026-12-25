"""Run Compose with local mail settings without exposing credentials.

Docker's database/network configuration remains in .env. Only the mail whitelist
is imported from .env.local; no other native development settings are exported.
"""
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
MAIL_NAMES = (
    'APIM_MAIL_DELIVERY', 'MAIL_HOST', 'MAIL_PORT', 'MAIL_USERNAME',
    'MAIL_PASSWORD', 'MAIL_FROM', 'MAIL_SMTP_AUTH', 'MAIL_STARTTLS_ENABLED',
    'MAIL_STARTTLS_REQUIRED', 'MAIL_SSL_ENABLED',
)


def local_mail_settings():
    """Read dotenv values as data, without shell evaluation or interpolation."""
    path = ROOT / '.env.local'
    result = {}
    if not path.exists():
        return result
    for number, line in enumerate(path.read_text(encoding='utf-8-sig').splitlines(), 1):
        if not line.strip() or line.lstrip().startswith('#'):
            continue
        match = re.fullmatch(r'\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)', line)
        if not match:
            raise ValueError(f'Invalid .env.local setting on line {number}; use NAME=value.')
        name, value = match.groups()
        if name not in MAIL_NAMES:
            continue
        value = value.strip()
        if len(value) >= 2 and value[0] == value[-1] and value[0] in '\"\'':
            value = value[1:-1]
        result[name] = value
    return result


def mail_environment(local):
    environment = os.environ.copy()
    environment.update(local)
    # Google presents App Passwords in groups. Keep the file untouched.
    if 'MAIL_PASSWORD' in environment:
        environment['MAIL_PASSWORD'] = ''.join(environment['MAIL_PASSWORD'].split())
    return environment


def password_is_placeholder(password):
    return not password or any(part in password.lower() for part in (
        'replace', 'placeholder', 'yourpassword', 'apppassword', 'changeme',
    ))


def compose_subcommand(arguments):
    value_options = {'--ansi', '--env-file', '-f', '--file', '--parallel',
                     '--profile', '--progress', '--project-directory', '-p', '--project-name'}
    index = 0
    while index < len(arguments):
        argument = arguments[index]
        if argument in value_options:
            index += 2
        elif argument.startswith('-'):
            index += 1
        else:
            return argument
    return None


def require_smtp_credentials_for_start(arguments, environment):
    if compose_subcommand(arguments) not in ('up', 'create', 'run'):
        return
    if environment.get('APIM_MAIL_DELIVERY', '').lower() != 'smtp':
        return
    missing = [name for name in ('MAIL_USERNAME', 'MAIL_FROM') if not environment.get(name, '').strip()]
    if password_is_placeholder(environment.get('MAIL_PASSWORD', '')):
        missing.append('MAIL_PASSWORD')
    if not missing:
        return
    positions = {}
    path = ROOT / '.env.local'
    if path.exists():
        for number, line in enumerate(path.read_text(encoding='utf-8-sig').splitlines(), 1):
            match = re.match(r'\s*([A-Za-z_][A-Za-z0-9_]*)\s*=', line)
            if match:
                positions[match[1]] = number
    fields = ', '.join(name + (f' (line {positions[name]})' if name in positions else '') for name in missing)
    raise ValueError('SMTP startup stopped before container changes. Enter ' + fields +
                     ' directly in the ignored .env.local; MAIL_PASSWORD must be a Google App Password, not a placeholder.')


def check_mail(local):
    environment = mail_environment(local)
    password = environment.get('MAIL_PASSWORD', '')
    placeholder = password_is_placeholder(password)
    report = {
        'localSettingsFileExists': (ROOT / '.env.local').exists(),
        'fields': {name: {
            'presentInLocalFile': name in local,
            'effectiveValuePresent': bool(environment.get(name)),
        } for name in MAIL_NAMES},
        'smtpDeliverySelected': environment.get('APIM_MAIL_DELIVERY', '').lower() == 'smtp',
        'gmailHostSelected': environment.get('MAIL_HOST') == 'smtp.gmail.com',
        'port587Selected': environment.get('MAIL_PORT') == '587',
        'authenticationEnabled': environment.get('MAIL_SMTP_AUTH', '').lower() == 'true',
        'starttlsEnabled': environment.get('MAIL_STARTTLS_ENABLED', '').lower() == 'true',
        'starttlsRequired': environment.get('MAIL_STARTTLS_REQUIRED', '').lower() == 'true',
        'implicitSslDisabled': environment.get('MAIL_SSL_ENABLED', '').lower() == 'false',
        'senderMatchesUsername': bool(environment.get('MAIL_USERNAME')) and
            environment.get('MAIL_USERNAME') == environment.get('MAIL_FROM'),
        'passwordConfiguredWithoutPlaceholder': not placeholder,
        'passwordWhitespaceNormalized': bool(re.search(r'\s', local.get('MAIL_PASSWORD', ''))),
    }
    print(json.dumps(report, indent=2))


def docker_command():
    command = shutil.which('docker')
    if command:
        return command
    if os.name != 'nt':
        snap_docker = Path('/snap/bin/docker')
        if snap_docker.is_file() and os.access(snap_docker, os.X_OK):
            return str(snap_docker)
    else:
        candidate = Path(os.environ.get('ProgramFiles', 'C:/Program Files')) / 'Docker/Docker/resources/bin/docker.exe'
        if candidate.is_file():
            return str(candidate)
    return None


def delegate_to_wsl(arguments):
    command = shutil.which('wsl.exe')
    if not command:
        program_files = Path(os.environ.get('ProgramFiles', 'C:/Program Files'))
        system_root = Path(os.environ.get('SystemRoot', 'C:/Windows'))
        candidates = (
            program_files / 'WSL/wsl.exe',
            system_root / 'System32/wsl.exe',
            system_root / 'Sysnative/wsl.exe',
        )
        command = next((str(candidate) for candidate in candidates if candidate.is_file()), None)
    if not command:
        raise RuntimeError('Docker CLI was not found. Start Docker or use a WSL distribution with Docker installed.')
    invocation = [command]
    distribution = os.environ.get('APIM_WSL_DISTRO')
    if distribution:
        invocation += ['--distribution', distribution]
    project_directory = str(ROOT)
    if re.fullmatch(r'[A-Za-z]:', ROOT.drive):
        project_directory = '/mnt/' + ROOT.drive[0].lower() + '/' + '/'.join(ROOT.parts[1:])
    # Use the mounted checkout path; no mail values cross argv.
    invocation += ['--cd', project_directory, '--exec', 'python3', 'scripts/compose.py', *arguments]
    return subprocess.run(invocation, cwd=ROOT, check=False).returncode


def main(arguments=None):
    arguments = list(sys.argv[1:] if arguments is None else arguments)
    if arguments == ['--check-mail']:
        check_mail(local_mail_settings())
        return 0
    if '--check-mail' in arguments:
        raise ValueError('Use --check-mail by itself; it does not run Docker or send email.')
    # Resolved Compose configuration includes credentials. Validate it quietly.
    if compose_subcommand(arguments) == 'config':
        config_index = arguments.index('config')
        if arguments[config_index + 1:] not in (['--quiet'], ['-q']):
            raise ValueError('Use config --quiet; resolved Compose configuration can contain credentials.')
    environment = mail_environment(local_mail_settings())
    require_smtp_credentials_for_start(arguments, environment)
    command = docker_command()
    if command is None and os.name == 'nt':
        return delegate_to_wsl(arguments)
    if command is None:
        raise RuntimeError('Docker CLI was not found on PATH or at /snap/bin/docker.')
    invocation = [command, 'compose', '--project-directory', str(ROOT), '--env-file', str(ROOT / '.env'), *arguments]
    return subprocess.run(invocation, cwd=ROOT, env=environment, check=False).returncode


if __name__ == '__main__':
    try:
        raise SystemExit(main())
    except (OSError, UnicodeError, ValueError, RuntimeError) as failure:
        # Messages above contain only field names/paths, never dotenv values.
        if isinstance(failure, (ValueError, RuntimeError)):
            print(str(failure), file=sys.stderr)
        else:
            print('Compose could not start; check the local settings file and Docker availability.', file=sys.stderr)
        raise SystemExit(1)
