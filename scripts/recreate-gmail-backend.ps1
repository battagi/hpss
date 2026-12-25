param([switch]$ValidateOnly)

$ErrorActionPreference = 'Stop'
$projectDirectory = Split-Path $PSScriptRoot -Parent
$settingsPath = Join-Path $projectDirectory '.env.local'
if (-not (Test-Path -LiteralPath $settingsPath)) {
  throw 'Create the ignored root .env.local before configuring Gmail.'
}

# Import only these fields. Native upstream/database settings must not override Docker.
$mailNames = @('APIM_MAIL_DELIVERY', 'MAIL_HOST', 'MAIL_PORT', 'MAIL_USERNAME',
  'MAIL_PASSWORD', 'MAIL_FROM', 'MAIL_SMTP_AUTH', 'MAIL_STARTTLS_ENABLED',
  'MAIL_STARTTLS_REQUIRED', 'MAIL_SSL_ENABLED')
$settings = @{}
foreach ($line in Get-Content -LiteralPath $settingsPath) {
  if ($line -match '^\s*(?:#|$)') { continue }
  if ($line -notmatch '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$') {
    throw 'Invalid setting in .env.local. Use NAME=value without shell commands.'
  }
  $settingName = $matches[1]
  if ($mailNames -notcontains $settingName) { continue }
  $settingValue = $matches[2].Trim()
  if ($settingValue.Length -ge 2 -and
      (($settingValue.StartsWith('"') -and $settingValue.EndsWith('"')) -or
       ($settingValue.StartsWith("'") -and $settingValue.EndsWith("'")))) {
    $settingValue = $settingValue.Substring(1, $settingValue.Length - 2)
  }
  $settings[$settingName] = $settingValue
}

$expected = @{
  APIM_MAIL_DELIVERY = 'smtp'
  MAIL_HOST = 'smtp.gmail.com'
  MAIL_PORT = '587'
  MAIL_SMTP_AUTH = 'true'
  MAIL_STARTTLS_ENABLED = 'true'
  MAIL_STARTTLS_REQUIRED = 'true'
  MAIL_SSL_ENABLED = 'false'
}
foreach ($settingName in $expected.Keys) {
  if ($settings[$settingName] -cne $expected[$settingName]) {
    throw ('Correct ' + $settingName + ' in .env.local for Gmail port 587 with required STARTTLS.')
  }
}
$missing = @('MAIL_USERNAME', 'MAIL_PASSWORD', 'MAIL_FROM') |
  Where-Object { [string]::IsNullOrWhiteSpace($settings[$_]) }
if ($ValidateOnly) {
  Write-Output 'Gmail transport settings are valid. No container was changed and no email was sent.'
  if ($missing.Count -gt 0) { Write-Output ('Still enter locally: ' + ($missing -join ', ')) }
  else { Write-Output 'All three credential fields are populated; values were not displayed.' }
  exit 0
}
if ($missing.Count -gt 0) {
  throw ('Enter ' + ($missing -join ', ') + ' directly in the ignored .env.local before continuing.')
}
if ($settings.MAIL_USERNAME -ine $settings.MAIL_FROM) {
  throw 'MAIL_USERNAME and MAIL_FROM must contain the same sending Gmail address.'
}
try {
  $senderAddress = [System.Net.Mail.MailAddress]::new($settings.MAIL_USERNAME)
  if ($senderAddress.Address -cne $settings.MAIL_USERNAME) { throw 'Invalid sender format' }
} catch {
  throw 'MAIL_USERNAME and MAIL_FROM must contain the full sending Gmail address without a display name.'
}
# Google displays App Passwords in groups. Normalize whitespace only in process memory.
$settings.MAIL_PASSWORD = $settings.MAIL_PASSWORD -replace '\s', ''
if ([string]::IsNullOrEmpty($settings.MAIL_PASSWORD)) { throw 'MAIL_PASSWORD must contain the Google App Password.' }

$pythonCommand = Get-Command python.exe -ErrorAction SilentlyContinue
if (-not $pythonCommand) { $pythonCommand = Get-Command python3.exe -ErrorAction SilentlyContinue }
if (-not $pythonCommand) {
  throw 'Python 3 is required to invoke the Compose mail-settings wrapper.'
}
$composeScript = Join-Path $PSScriptRoot 'compose.py'
foreach ($settingName in $mailNames) {
  [Environment]::SetEnvironmentVariable($settingName, $settings[$settingName], 'Process')
}

Push-Location $projectDirectory
try {
  $ErrorActionPreference = 'Continue'
  & $pythonCommand.Source $composeScript 'ps' '--quiet' 'backend' 2>$null | Out-Null
  $dockerExit = $LASTEXITCODE
  $ErrorActionPreference = 'Stop'
  if ($dockerExit -ne 0) { throw 'Docker is unavailable. Start the Docker engine or its WSL distribution before continuing.' }

  # Quiet validation never prints resolved environment values or credentials.
  $ErrorActionPreference = 'Continue'
  & $pythonCommand.Source $composeScript 'config' '--quiet'
  $configExit = $LASTEXITCODE
  $ErrorActionPreference = 'Stop'
  if ($configExit -ne 0) { throw 'Docker Compose validation failed; no container was recreated.' }

  $ErrorActionPreference = 'Continue'
  & $pythonCommand.Source $composeScript 'up' '-d' '--build' '--no-deps' '--force-recreate' 'backend'
  $recreateExit = $LASTEXITCODE
  $ErrorActionPreference = 'Stop'
  if ($recreateExit -ne 0) { throw 'Backend recreation failed. No setup email was requested.' }

  $containerCheck = 'test x${APIM_MAIL_DELIVERY} = xsmtp && test x${MAIL_HOST} = xsmtp.gmail.com && test x${MAIL_PORT} = x587 && test x${MAIL_SMTP_AUTH} = xtrue && test x${MAIL_STARTTLS_ENABLED} = xtrue && test x${MAIL_STARTTLS_REQUIRED} = xtrue && test x${MAIL_SSL_ENABLED} = xfalse && test x${MAIL_USERNAME:+set} = xset && test x${MAIL_USERNAME} = x${MAIL_FROM} && test x${MAIL_PASSWORD:+set} = xset'
  $ErrorActionPreference = 'Continue'
  & $pythonCommand.Source $composeScript 'exec' '-T' 'backend' 'sh' '-c' $containerCheck
  $checkExit = $LASTEXITCODE
  $ErrorActionPreference = 'Stop'
  if ($checkExit -ne 0) { throw 'Gmail settings did not validate inside the backend container. No setup email was requested.' }
  Write-Output 'Gmail variables verified inside the recreated backend container. No values were displayed and no email was sent by this script.'
  Write-Output 'Verify the target container database/account and frontend route before one resend-only request.'
} finally {
  Pop-Location
}
