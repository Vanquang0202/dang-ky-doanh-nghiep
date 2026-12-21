param([Parameter(Mandatory)][ValidatePattern('^[a-zA-Z0-9][a-zA-Z0-9_-]*$')][string]$ProjectName)
$ErrorActionPreference = 'Stop'
$services = docker compose -p $ProjectName config --services
if ($LASTEXITCODE -or 'postgres' -notin $services -or 'seaweed' -notin $services) {
    throw "Compose project '$ProjectName' is not configured with PostgreSQL and SeaweedFS."
}
docker compose -p $ProjectName exec -T postgres pg_isready -U dkdn -d dkdn
if ($LASTEXITCODE) { throw "PostgreSQL is not ready in '$ProjectName'." }
docker compose -p $ProjectName run --rm s3cli s3api list-buckets
if ($LASTEXITCODE) { throw "SeaweedFS S3 API is not ready in '$ProjectName'." }
docker compose -p $ProjectName ps -a
