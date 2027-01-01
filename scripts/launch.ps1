$ErrorActionPreference = 'SilentlyContinue'

$projectRoot = Split-Path -Parent $PSScriptRoot
$port = 4173
$healthUrl = "http://127.0.0.1:$port/__wordapp_health"
$appUrl = "http://localhost:$port"

function Test-WordAppHealthy {
  try {
    $resp = Invoke-WebRequest -Uri $healthUrl -UseBasicParsing -TimeoutSec 1
    return ($resp.StatusCode -eq 200 -and $resp.Content.Trim() -eq 'word-app-ok')
  } catch {
    return $false
  }
}

if (-not (Test-WordAppHealthy)) {
  $distIndex = Join-Path $projectRoot 'dist\index.html'
  if (-not (Test-Path $distIndex)) {
    Push-Location $projectRoot
    & npm.cmd run build
    Pop-Location
  }

  $nodeExe = (Get-Command node.exe -ErrorAction SilentlyContinue).Source
  if (-not $nodeExe) {
    $nodeExe = 'node.exe'
  }

  $serverScript = Join-Path $PSScriptRoot 'local-server.mjs'
  Start-Process -FilePath $nodeExe -ArgumentList "`"$serverScript`" $port" -WorkingDirectory $projectRoot -WindowStyle Hidden

  for ($i = 0; $i -lt 50; $i++) {
    if (Test-WordAppHealthy) { break }
    Start-Sleep -Milliseconds 100
  }
}

$edgeCandidates = @(
  "${env:ProgramFiles(x86)}\Microsoft\Edge\Application\msedge.exe",
  "$env:ProgramFiles\Microsoft\Edge\Application\msedge.exe",
  "$env:LocalAppData\Microsoft\Edge\Application\msedge.exe"
)
$edgeExe = $edgeCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1

if ($edgeExe) {
  Start-Process -FilePath $edgeExe -ArgumentList "--app=$appUrl --window-size=1160,820"
  exit 0
}

$chromeCandidates = @(
  "$env:ProgramFiles\Google\Chrome\Application\chrome.exe",
  "${env:ProgramFiles(x86)}\Google\Chrome\Application\chrome.exe",
  "$env:LocalAppData\Google\Chrome\Application\chrome.exe"
)
$chromeExe = $chromeCandidates | Where-Object { Test-Path $_ } | Select-Object -First 1

if ($chromeExe) {
  Start-Process -FilePath $chromeExe -ArgumentList "--app=$appUrl --window-size=1160,820"
  exit 0
}

Start-Process $appUrl
