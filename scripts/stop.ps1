$ErrorActionPreference = 'SilentlyContinue'

$port = 4173
$shutdownUrl = "http://127.0.0.1:$port/__wordapp_shutdown"
$pidFile = Join-Path $PSScriptRoot '.server.pid'

$stopped = $false
try {
  $resp = Invoke-WebRequest -Uri $shutdownUrl -Method Post -UseBasicParsing -TimeoutSec 2
  if ($resp.StatusCode -eq 200) {
    $stopped = $true
  }
} catch {
  # Fallback to PID file if server did not respond
}

if (-not $stopped -and (Test-Path $pidFile)) {
  $serverPid = (Get-Content $pidFile -Raw).Trim()
  if ($serverPid -match '^\d+$') {
    Stop-Process -Id ([int]$serverPid) -Force -ErrorAction SilentlyContinue
  }
  Remove-Item $pidFile -Force -ErrorAction SilentlyContinue
}
