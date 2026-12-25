param([switch]$Build)

$ErrorActionPreference = 'Stop'
$projectDirectory = Split-Path $PSScriptRoot -Parent
$settingsPath = Join-Path $projectDirectory '.env.local'
if (Test-Path -LiteralPath $settingsPath) {
  foreach ($line in Get-Content -LiteralPath $settingsPath) {
    if ($line -match '^\s*(?:#|$)') { continue }
    if ($line -notmatch '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$') {
      throw 'Invalid setting in .env.local. Use NAME=value without shell commands.'
    }
    $settingName = $matches[1]
    $settingValue = $matches[2].Trim()
    if ($settingValue.Length -ge 2 -and
        (($settingValue.StartsWith('"') -and $settingValue.EndsWith('"')) -or
         ($settingValue.StartsWith("'") -and $settingValue.EndsWith("'")))) {
      $settingValue = $settingValue.Substring(1, $settingValue.Length - 2)
    }
    [Environment]::SetEnvironmentVariable($settingName, $settingValue, 'Process')
  }
}

$toolsDirectory = Join-Path $projectDirectory '.tools'
$javaCommand = Get-Command java.exe -ErrorAction SilentlyContinue
if ($javaCommand) {
  $javaExecutable = $javaCommand.Source
} else {
  $jdkDirectory = Get-ChildItem -LiteralPath $toolsDirectory -Directory -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -like 'jdk-*' } | Select-Object -First 1
  if (-not $jdkDirectory) { throw 'Install a JDK 17+ or place one under .tools/jdk-*.' }
  $env:JAVA_HOME = $jdkDirectory.FullName
  $javaExecutable = Join-Path $jdkDirectory.FullName 'bin/java.exe'
}

Push-Location (Join-Path $projectDirectory 'backend')
try {
  if ($Build) {
    $mavenCommand = Get-Command mvn.cmd -ErrorAction SilentlyContinue
    if ($mavenCommand) {
      $mavenExecutable = $mavenCommand.Source
    } else {
      $mavenDirectory = Get-ChildItem -LiteralPath $toolsDirectory -Directory -ErrorAction SilentlyContinue |
        Where-Object { $_.Name -like 'apache-maven-*' } | Select-Object -First 1
      if (-not $mavenDirectory) { throw 'Install Maven 3.9+ or place it under .tools/apache-maven-*.' }
      $mavenExecutable = Join-Path $mavenDirectory.FullName 'bin/mvn.cmd'
    }
    $ErrorActionPreference = 'Continue'
    & $mavenExecutable '-B' '-ntp' '-DskipTests' ("-Dmaven.repo.local=" + (Join-Path $toolsDirectory 'm2')) 'package'
    $buildExit = $LASTEXITCODE
    $ErrorActionPreference = 'Stop'
    if ($buildExit -ne 0) { throw 'Backend build failed.' }
  }
  if (-not (Test-Path -LiteralPath 'target/apim-0.4.0.jar')) {
    throw 'Build the backend first, or run this script with -Build.'
  }
  $ErrorActionPreference = 'Continue'
  & $javaExecutable '-jar' 'target/apim-0.4.0.jar' '--spring.profiles.active=dev' '--server.address=127.0.0.1'
  $backendExit = $LASTEXITCODE
  $ErrorActionPreference = 'Stop'
  if ($backendExit -ne 0) { throw 'Backend exited with an error. Check its startup log.' }
} finally {
  Pop-Location
}
