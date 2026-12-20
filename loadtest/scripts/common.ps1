$ErrorActionPreference = "Stop"
$OutputEncoding = [Console]::OutputEncoding = [System.Text.UTF8Encoding]::new()

$script:RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$script:LoadCompose = Join-Path $RepoRoot "docker-compose.load.yml"
$script:LoadProject = "ticket-load"
$script:BaseUrl = "http://localhost:8081"
$script:K6 = "C:\Program Files\k6\k6.exe"
$script:ResultsDir = Join-Path $RepoRoot "loadtest\results"
$script:UserPassword = "LoadUser123!"
$script:AdminEmail = "load-admin@example.com"
$script:AdminPassword = "LoadAdmin123!"

function Invoke-LoadSql {
    param(
        [Parameter(Mandatory = $true)][string]$Sql,
        [switch]$TuplesOnly
    )
    $dockerArgs = @("exec", "-i", "ticket-load-postgres", "psql", "-U", "ticket", "-d", "ticket_load", "-v", "ON_ERROR_STOP=1")
    if ($TuplesOnly) {
        $dockerArgs += @("-t", "-A")
    }
    $output = $Sql | & docker @dockerArgs
    if ($LASTEXITCODE -ne 0) {
        throw "load SQL failed"
    }
    return $output
}

function Invoke-LoadSqlFileTuples {
    param([Parameter(Mandatory = $true)][string]$Path)
    $sql = Get-Content -Raw -Encoding utf8 $Path
    return Invoke-LoadSql -TuplesOnly -Sql $sql
}

function Invoke-LoadSqlFile {
    param([Parameter(Mandatory = $true)][string]$Path)
    Get-Content -Raw -Encoding utf8 $Path | & docker exec -i ticket-load-postgres psql -U ticket -d ticket_load -v ON_ERROR_STOP=1
    if ($LASTEXITCODE -ne 0) {
        throw "load SQL file failed: $Path"
    }
}

function Wait-HttpOk {
    param([string]$Url, [int]$TimeoutSec = 120)
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    while ((Get-Date) -lt $deadline) {
        try {
            $res = Invoke-WebRequest -Uri $Url -UseBasicParsing -TimeoutSec 3
            if ($res.StatusCode -ge 200 -and $res.StatusCode -lt 300) {
                return
            }
        } catch {
            Start-Sleep -Seconds 2
        }
    }
    throw "Timed out waiting for $Url"
}

function Get-Json {
    param([string]$Method, [string]$Url, [hashtable]$Headers, [string]$Body)
    $params = @{
        Method = $Method
        Uri = $Url
        Headers = $Headers
        ContentType = "application/json"
    }
    if ($Body) {
        $params.Body = $Body
    }
    return Invoke-RestMethod @params
}
