param([Parameter(Mandatory)][ValidatePattern('^[a-zA-Z0-9][a-zA-Z0-9_-]*$')][string]$ProjectName)
$ErrorActionPreference = 'Stop'
function Invoke-ProjectCompose {
    docker compose -p $ProjectName @args
    if ($LASTEXITCODE) { throw "Compose command failed for project '$ProjectName'." }
}
$services = Invoke-ProjectCompose config --services
if ('postgres' -notin $services -or 'seaweed' -notin $services) {
    throw "Compose project '$ProjectName' is missing PostgreSQL or SeaweedFS."
}
Invoke-ProjectCompose exec -T postgres pg_isready -U dkdn -d dkdn
Invoke-ProjectCompose run --rm s3cli s3api list-buckets

foreach ($service in 'citizen-api', 'officer-api', 'citizen-web', 'officer-web') {
    if ($service -notin $services) { continue }
    $api = $service.EndsWith('-api')
    $port = if ($api) { 8080 } else { 3000 }
    $address = Invoke-ProjectCompose port $service $port | Select-Object -First 1
    if (!$address) { throw "No published port for '$service' in '$ProjectName'." }
    $url = "http://$address/"
    if ($api) { $url += 'actuator/health' } else { $url += 'login' }
    $deadline = (Get-Date).AddMinutes(3)
    do {
        try {
            $response = Invoke-WebRequest -Uri $url -UseBasicParsing -TimeoutSec 8
            $body = $response.Content
            if ($body -is [byte[]]) { $body = [Text.Encoding]::UTF8.GetString($body) }
            if ($api) {
                $status = (ConvertFrom-Json -InputObject $body).status
                if ($status -ne 'UP') { throw "Health status is '$status'." }
            } elseif ($body -notmatch 'autocomplete="current-password"') {
                throw 'Login form was not rendered.'
            }
            "$service HTTP $($response.StatusCode) healthy"
            break
        } catch {
            if ((Get-Date) -gt $deadline) { throw }
            Start-Sleep -Seconds 3
        }
    } while ($true)
}
Invoke-ProjectCompose ps -a
