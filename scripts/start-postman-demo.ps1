param(
  [switch]$OpenPostman,
  [switch]$SkipFrontend,
  [switch]$PrepareOnly,
  [switch]$Build
)

$ErrorActionPreference = 'Stop'
$projectDirectory = Split-Path $PSScriptRoot -Parent
$demoDirectory = Join-Path $projectDirectory '.tools/postman'
$templatePath = Join-Path $projectDirectory 'postman/PowerConnect-Local.postman_environment.json'
$environmentPath = Join-Path $demoDirectory 'PowerConnect.local.postman_environment.json'
$desktopEnvironmentPath = Join-Path $demoDirectory 'PowerConnect.desktop.postman_environment.json'
$utf8 = New-Object System.Text.UTF8Encoding($false)
New-Item -ItemType Directory -Path $demoDirectory -Force | Out-Null

# Read dotenv as data. Never evaluate or print local configuration values.
$settings = @{}
$settingsPath = Join-Path $projectDirectory '.env.local'
if (Test-Path -LiteralPath $settingsPath) {
  $lineNumber = 0
  foreach ($line in Get-Content -LiteralPath $settingsPath -Encoding UTF8) {
    $lineNumber++
    if ($line -match '^\s*(?:#|$)') { continue }
    if ($line -notmatch '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$') {
      throw "Invalid .env.local setting on line $lineNumber. Expected NAME=value."
    }
    $settingName = $matches[1]
    $settingValue = $matches[2].Trim()
    if ($settingValue.Length -ge 2 -and
        (($settingValue.StartsWith('"') -and $settingValue.EndsWith('"')) -or
         ($settingValue.StartsWith("'") -and $settingValue.EndsWith("'")))) {
      $settingValue = $settingValue.Substring(1, $settingValue.Length - 2)
    }
    $settings[$settingName] = $settingValue
  }
}

function Get-NativeSetting([string]$Name, [string]$Fallback) {
  if ($settings.ContainsKey($Name)) {
    if ([string]::IsNullOrWhiteSpace($settings[$Name])) {
      throw "$Name is empty in .env.local. Set the existing native account's value locally."
    }
    return $settings[$Name]
  }
  $processValue = [Environment]::GetEnvironmentVariable($Name, 'Process')
  if (-not [string]::IsNullOrWhiteSpace($processValue)) { return $processValue }
  return $Fallback
}

if (-not (Test-Path -LiteralPath $templatePath)) {
  throw 'Postman environment template is missing from postman/.'
}
$localEnvironment = Get-Content -LiteralPath $templatePath -Encoding UTF8 -Raw | ConvertFrom-Json
$localEnvironment.name = 'PowerConnect - Local demo'
$previousValues = @{}
if (Test-Path -LiteralPath $environmentPath) {
  try {
    $previousEnvironment = Get-Content -LiteralPath $environmentPath -Encoding UTF8 -Raw | ConvertFrom-Json
    foreach ($entry in $previousEnvironment.values) { $previousValues[$entry.key] = $entry.value }
  } catch {
    throw 'The existing local Postman environment is not valid JSON. Preserve it and correct it before retrying.'
  }
}
$secretKeys = @('adminPassword', 'accessToken', 'clientKey', 'independentKey')
foreach ($entry in $localEnvironment.values) {
  # Retain generated IDs and client credentials so individual folders can be rerun.
  if ($previousValues.ContainsKey($entry.key)) { $entry.value = $previousValues[$entry.key] }
  switch ($entry.key) {
    'baseUrl' { $entry.value = 'http://localhost:8080' }
    'upstreamUrl' { $entry.value = 'http://localhost:9099/echo' }
    'adminEmail' { $entry.value = Get-NativeSetting 'APIM_ADMIN_EMAIL' 'admin@powerconnect.local' }
    'adminPassword' { $entry.value = Get-NativeSetting 'APIM_ADMIN_PASSWORD' 'LocalDemo!2026' }
  }
  $entry.enabled = $true
  if ($secretKeys -contains $entry.key) { $entry.type = 'secret' }
}
[IO.File]::WriteAllText($environmentPath, ($localEnvironment | ConvertTo-Json -Depth 12), $utf8)

# Import fresh runtime variables into Desktop. Populated secret JWT imports can
# become Vault bindings that do not follow later pm.environment.set updates.
$desktopEnvironment = Get-Content -LiteralPath $templatePath -Encoding UTF8 -Raw | ConvertFrom-Json
$desktopEnvironment.name = 'PowerConnect - Local demo'
$staticKeys = @('baseUrl', 'upstreamUrl', 'adminEmail', 'adminPassword')
$preparedValues = @{}
foreach ($entry in $localEnvironment.values) { $preparedValues[$entry.key] = $entry.value }
foreach ($entry in $desktopEnvironment.values) {
  $entry.enabled = $true
  if ($staticKeys -contains $entry.key) {
    $entry.value = $preparedValues[$entry.key]
  } else {
    $entry.value = ''
  }
  if ($entry.key -eq 'accessToken') { $entry.type = 'default' }
}
[IO.File]::WriteAllText($desktopEnvironmentPath, ($desktopEnvironment | ConvertTo-Json -Depth 12), $utf8)
Write-Host 'Prepared local Postman environments; credential values are hidden.'
Write-Host "Postman import environment: $desktopEnvironmentPath"
Write-Host "CLI environment (saved runtime state): $environmentPath"
if ($PrepareOnly) { return }

function Test-LocalPort([int]$Port) {
  foreach ($address in @('127.0.0.1', '::1')) {
    $client = New-Object System.Net.Sockets.TcpClient
    try {
      $connection = $client.ConnectAsync($address, $Port)
      if ($connection.Wait(250) -and $client.Connected) { return $true }
    } catch {
      # A closed loopback port is expected before startup.
    } finally {
      $client.Dispose()
    }
  }
  return $false
}

function Wait-Http([string]$Name, [string]$Url, [int[]]$AcceptedStatuses, [int]$TimeoutSeconds = 90) {
  $deadline = [DateTime]::UtcNow.AddSeconds($TimeoutSeconds)
  while ([DateTime]::UtcNow -lt $deadline) {
    try {
      $response = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 5
      if ($AcceptedStatuses -contains [int]$response.StatusCode) { return }
    } catch {
      if ($_.Exception.Response -and
          ($AcceptedStatuses -contains [int]$_.Exception.Response.StatusCode)) { return }
    }
    Start-Sleep -Milliseconds 400
  }
  throw "$Name did not become ready. Check its logs under .tools/postman; existing processes were preserved."
}

$startedProcesses = New-Object System.Collections.Generic.List[object]
function Start-HiddenService([string]$Name, [string]$Executable, [string[]]$Arguments, [string]$WorkingDirectory) {
  $stamp = Get-Date -Format 'yyyyMMdd-HHmmss-fff'
  $outputPath = Join-Path $demoDirectory "$Name-$stamp.stdout.log"
  $errorPath = Join-Path $demoDirectory "$Name-$stamp.stderr.log"
  $process = Start-Process -FilePath $Executable -ArgumentList $Arguments -WorkingDirectory $WorkingDirectory `
    -WindowStyle Hidden -RedirectStandardOutput $outputPath -RedirectStandardError $errorPath -PassThru
  $startedProcesses.Add([ordered]@{
    name = $Name
    pid = $process.Id
    startedAt = [DateTime]::UtcNow.ToString('o')
    stdout = $outputPath
    stderr = $errorPath
  })
  Write-Host "Started $Name in the background."
}

try {
  if (-not (Test-LocalPort 9099)) {
    $pythonCommand = Get-Command python.exe -ErrorAction SilentlyContinue
    if (-not $pythonCommand) { throw 'Python 3 is needed for the local demonstration upstream.' }
    $upstreamScript = Join-Path $projectDirectory 'scripts/demo-upstream.py'
    Start-HiddenService 'upstream' $pythonCommand.Source @(('"' + $upstreamScript + '"')) $projectDirectory
  } else {
    Write-Host 'Preserving the existing service on port 9099.'
  }
  Wait-Http 'Demo upstream' 'http://127.0.0.1:9099/echo/ping' @(200, 401) 30

  $powershellExecutable = Join-Path $env:SystemRoot 'System32/WindowsPowerShell/v1.0/powershell.exe'
  if (-not (Test-LocalPort 8080)) {
    $backendScript = Join-Path $projectDirectory 'scripts/run-backend.ps1'
    $backendArguments = @('-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', ('"' + $backendScript + '"'))
    if ($Build -or -not (Test-Path -LiteralPath (Join-Path $projectDirectory 'backend/target/apim-0.4.0.jar'))) {
      $backendArguments += '-Build'
    }
    Start-HiddenService 'backend' $powershellExecutable $backendArguments $projectDirectory
  } else {
    Write-Host 'Preserving the existing service on port 8080.'
  }
  # The native backend binds IPv4; Windows can spend over two seconds trying ::1
  # before falling back for localhost. Probe its bound address directly.
  Wait-Http 'PowerConnect backend' 'http://127.0.0.1:8080/api/health' @(200)
  Write-Host 'Backend ready: http://localhost:8080/api/health'

  if (-not $SkipFrontend) {
    if (-not (Test-LocalPort 4200)) {
      $nodeCommand = Get-Command node.exe -ErrorAction SilentlyContinue
      $frontendDirectory = Join-Path $projectDirectory 'frontend'
      $angularCli = Join-Path $frontendDirectory 'node_modules/@angular/cli/bin/ng.js'
      if (-not $nodeCommand -or -not (Test-Path -LiteralPath $angularCli)) {
        throw 'Frontend dependencies are missing. Install Node.js and run npm ci in frontend, or use -SkipFrontend.'
      }
      Start-HiddenService 'frontend' $nodeCommand.Source @(('"' + $angularCli + '"'), 'serve', '--host', 'localhost', '--port', '4200') $frontendDirectory
    } else {
      Write-Host 'Preserving the existing service on port 4200.'
    }
    # Probe Angular itself here; the backend was checked above. This avoids
    # counting both localhost connection fallbacks in one readiness timeout.
    Wait-Http 'PowerConnect frontend' 'http://localhost:4200/' @(200)
    Write-Host 'Gateway events: http://localhost:4200/events'
  }

  if ($OpenPostman) {
    $postmanExecutable = Join-Path $env:LOCALAPPDATA 'Postman/Postman.exe'
    if (-not (Test-Path -LiteralPath $postmanExecutable)) {
      $postmanExecutable = Join-Path $env:LOCALAPPDATA 'Programs/Postman/Postman.exe'
    }
    if (Test-Path -LiteralPath $postmanExecutable) {
      # The user requested this interactive window. Services above remain hidden.
      # IDE terminals can set this Electron flag; Postman needs its desktop mode.
      $electronRunAsNode = [Environment]::GetEnvironmentVariable('ELECTRON_RUN_AS_NODE', 'Process')
      try {
        [Environment]::SetEnvironmentVariable('ELECTRON_RUN_AS_NODE', $null, 'Process')
        Start-Process -FilePath $postmanExecutable | Out-Null
      } finally {
        [Environment]::SetEnvironmentVariable('ELECTRON_RUN_AS_NODE', $electronRunAsNode, 'Process')
      }
    } else {
      Write-Warning 'Postman desktop was not found in its usual user install locations. Open your installed copy manually.'
    }
  }
  Write-Host 'Run tests: node scripts/run-postman-tests.cjs'
  Write-Host 'Import the collection from postman/ and the Desktop import environment shown above into Postman.'
  Write-Host 'If login fails, use the existing account password; editing bootstrap settings does not reset an existing account.'
} finally {
  if ($startedProcesses.Count -gt 0) {
    $manifestPath = Join-Path $demoDirectory 'processes.json'
    [IO.File]::WriteAllText($manifestPath, (ConvertTo-Json -InputObject @($startedProcesses.ToArray()) -Depth 6), $utf8)
  }
}
