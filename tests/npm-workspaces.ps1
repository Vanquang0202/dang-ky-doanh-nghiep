param([string]$NodeImage = 'node:20.18.1-bookworm-slim')
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..')).Path
$mount = "${root}:/project"
docker run --rm -e NEXT_TELEMETRY_DISABLED=1 -v $mount -w /project $NodeImage sh -lc 'npm ci --no-audit --no-fund && npm run lint && npm run typecheck && npm run build'
if ($LASTEXITCODE) { throw "npm workspace verification failed in $NodeImage." }
Write-Output "npm workspace verification passed in $NodeImage."
