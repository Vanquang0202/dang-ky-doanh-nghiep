# V5Only uses a disposable database. The storage smoke test needs an explicit Compose project.
param([ValidatePattern('^[a-zA-Z0-9][a-zA-Z0-9_-]*$')][string]$ProjectName,[switch]$V5Only)

if ($V5Only) {
    $ErrorActionPreference = 'Stop'
    $project = "dkdn-v5-" + [guid]::NewGuid().ToString('N').Substring(0,12)
    $root = (Resolve-Path "$PSScriptRoot/..").Path
    function Invoke-TestCompose {
        docker compose --project-directory $root -p $project @args
        if ($LASTEXITCODE) { throw "Compose failed ($LASTEXITCODE)" }
    }
    function Invoke-TestSql([string]$sql) {
        Invoke-TestCompose exec -T postgres psql -XAtq -U dkdn -v ON_ERROR_STOP=1 -c $sql
    }
    function Assert-Value($actual,$expected) {
        if ("$actual" -cne "$expected") { throw "Expected '$expected', got '$actual'" }
    }
    # Compose validates all service variables even when starting only PostgreSQL.
    $names = 'POSTGRES_PASSWORD','CITIZEN_PASSWORD','OFFICER_PASSWORD','CITIZEN_JWT_SECRET','OFFICER_JWT_SECRET','S3_ACCESS_KEY','S3_SECRET_KEY','POSTGRES_PORT'
    $previous = @{}
    foreach ($name in $names) {
        $previous[$name] = [Environment]::GetEnvironmentVariable($name)
        [Environment]::SetEnvironmentVariable($name,[guid]::NewGuid().ToString('N'))
    }
    $env:POSTGRES_PORT = '0'
    try {
        Invoke-TestCompose run --rm migrate -target=4 migrate
        Assert-Value (Invoke-TestSql 'select count(*) from flyway_schema_history where success') 4
        foreach ($scenario in 'upgrade','fresh') {
            if ($scenario -eq 'fresh') { Invoke-TestCompose down -v }
            Invoke-TestCompose run --rm migrate
            Invoke-TestCompose run --rm migrate
            Assert-Value (Invoke-TestSql 'select count(*) from flyway_schema_history where success') 5
            Assert-Value (Invoke-TestSql "select string_agg(code,',' order by code) from document_types where code in ('DEMO_A','DEMO_B')") 'DEMO_A,DEMO_B'
            "PASS $scenario and repeated migration"
        }
        Assert-Value (Invoke-TestSql "set role officer_api; select lock_form_procedure('P01')=id from procedures where code='P01'") t
        Assert-Value (Invoke-TestSql "set role officer_api; select lock_form_procedure('UNKNOWN') is null") t
        Assert-Value (Invoke-TestSql "begin; update procedures set active=false where code='P01'; set local role officer_api; select lock_form_procedure('P01') is null; rollback") t
        # Catch PostgreSQL insufficient_privilege explicitly. An unrelated failure must fail the test.
        Invoke-TestSql 'set role citizen_api; do $$ begin perform lock_form_procedure(''P01''); raise exception ''unexpected access''; exception when insufficient_privilege then null; end $$'
        Invoke-TestSql 'set role officer_api; do $$ begin update procedures set active=false where code=''P01''; raise exception ''unexpected access''; exception when insufficient_privilege then null; end $$'
        'PASS lookup and role restrictions'
        $holder = Start-Job -ArgumentList $root,$project -ScriptBlock {
            param($root,$project)
            docker compose --project-directory $root -p $project exec -T postgres psql -XAtq -U dkdn -v ON_ERROR_STOP=1 -c "begin; set role officer_api; set application_name='v5_holder'; select lock_form_procedure('P01'); select pg_sleep(12); commit"
            if ($LASTEXITCODE) { throw 'Holder failed' }
        }
        try {
            $deadline=(Get-Date).AddSeconds(30)
            while ((Invoke-TestSql "select count(*) from pg_stat_activity where application_name='v5_holder' and wait_event='PgSleep'") -ne '1') {
                if ((Get-Date) -gt $deadline) { throw 'Holder did not acquire the lock' }
                Start-Sleep -Milliseconds 150
            }
            Invoke-TestSql 'set role officer_api; set lock_timeout=''500ms''; do $$ begin perform lock_form_procedure(''P01''); raise exception ''expected lock timeout''; exception when lock_not_available then null; end $$'
            Assert-Value (Invoke-TestSql "set role officer_api; set lock_timeout='500ms'; select lock_form_procedure('P02') is not null") t
            Wait-Job $holder | Out-Null
            Receive-Job $holder -ErrorAction Stop | Out-Null
            Assert-Value (Invoke-TestSql "set role officer_api; select lock_form_procedure('P01') is not null") t
            'PASS concurrent sessions and lock release'
        } finally { Remove-Job $holder -Force }
    } finally {
        try { Invoke-TestCompose down -v } finally {
            foreach ($name in $names) { [Environment]::SetEnvironmentVariable($name,$previous[$name]) }
        }
    }
    return
}
if (-not $ProjectName) { throw 'ProjectName is required for the storage smoke test' }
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
    if ($row -notlike '14|5|5|3|*') { throw "Unexpected seed: $row" }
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
