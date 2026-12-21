param([Parameter(Mandatory)][ValidatePattern('^[a-zA-Z0-9][a-zA-Z0-9_-]*$')][string]$ProjectName)
# Run from the repository root and pass the intended Compose project explicitly.
$ErrorActionPreference = 'Stop'
function Invoke-LocalCompose {
    docker compose -p $ProjectName @args
    if ($LASTEXITCODE) { throw "Compose failed: $args" }
}

function Get-SeedSnapshot {
    $query = @'
select (select count(*) from pg_tables where schemaname='public' and tablename <> 'flyway_schema_history'),
       (select count(*) from flyway_schema_history where success),
       (select count(*) from procedures),
       (select count(*) from roles),
       (select md5(string_agg(id::text, ',' order by code)) from procedures),
       (select md5(string_agg(id::text, ',' order by code)) from roles);
'@
    $row = Invoke-LocalCompose exec -T postgres psql -U dkdn -At -v ON_ERROR_STOP=1 -c $query
    if ($row -notlike '14|4|5|3|*') { throw "Unexpected seed: $row" }
    return $row
}

function Test-ObjectDownload($phase) {
    Invoke-LocalCompose run --rm s3cli s3 cp $uri "/work/$phase.bin" --no-progress
    $actual = (Get-FileHash ".local/$phase.bin" -Algorithm SHA256).Hash
    "$phase SHA256 $actual"
    if ($actual -ne $expected) { throw 'Content mismatch' }
}

Get-Date -Format o
$initial = Get-SeedSnapshot
"tables|migrations|procedures|roles|procedure IDs digest|role IDs digest"
"Initial $initial"
Invoke-LocalCompose run --rm migrate
$again = Get-SeedSnapshot
"After migration $again"
if ($initial -ne $again) { throw 'Seed changed' }

New-Item -ItemType Directory -Force .local | Out-Null
$key = [guid]::NewGuid().ToString()
$uri = "s3://dkdn-local/smoke/$key.bin"
"Dummy file $key" | Set-Content .local/source.bin -Encoding ascii
$expected = (Get-FileHash .local/source.bin -Algorithm SHA256).Hash
"Source SHA256 $expected"
Invoke-LocalCompose run --rm s3cli s3 cp /work/source.bin $uri --no-progress
Test-ObjectDownload 'before'
Invoke-LocalCompose restart postgres seaweed
$deadline = (Get-Date).AddMinutes(4)
do {
    Start-Sleep -Seconds 5
    docker compose -p $ProjectName exec -T postgres pg_isready -U dkdn
    if ($LASTEXITCODE -eq 0) {
        docker compose -p $ProjectName run --rm s3cli s3api head-bucket --bucket dkdn-local
        if ($LASTEXITCODE -eq 0) { break }
    }
    if ((Get-Date) -gt $deadline) { throw 'Storage did not recover' }
} while ($true)
$after = Get-SeedSnapshot
"After restart $after"
if ($after -ne $initial) { throw 'Database changed' }
Test-ObjectDownload 'after'
Get-Date -Format o
