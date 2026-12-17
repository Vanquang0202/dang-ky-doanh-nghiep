$ErrorActionPreference = 'Stop'
Get-Date -Format o
foreach ($service in 'citizen-api','officer-api','citizen-web','officer-web') {
    $api = $service.EndsWith('-api')
    $port = if ($api) { 8080 } else { 3000 }
    $address = docker compose -p dkdn-local port $service $port
    if ($LASTEXITCODE -or !$address) { throw "Missing service: $service" }
    $url = "http://$address/"
    if ($api) { $url += 'actuator/health' } else { $url += 'login' }
    $deadline = (Get-Date).AddMinutes(3)
    do {
        try {
            $response = Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 8
            $body = $response.Content
            if ($body -is [byte[]]) { $body = [Text.Encoding]::UTF8.GetString($body) }
            if ($api) {
                $status = ($body | ConvertFrom-Json).status
                if ($status -ne 'UP') { throw $body }
            } else {
                if ($body -notmatch 'autocomplete="current-password"') { throw 'Missing login form' }
                $status = 'login form'
            }
            "$service $url HTTP $($response.StatusCode) $status"
            break
        } catch {
            Write-Warning "$url $($_.Exception.Message)"
            if ((Get-Date) -gt $deadline) { throw }
            Start-Sleep -Seconds 3
        }
    } while ($true)
}
docker compose -p dkdn-local ps -a
