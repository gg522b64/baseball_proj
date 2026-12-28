# 데모 DB의 예약·결제·환불·알림만 초기화한다. 개발 DB와 부하 DB는 변경하지 않는다.
$ErrorActionPreference = "Stop"
$OutputEncoding = [Console]::OutputEncoding = [System.Text.UTF8Encoding]::new()
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
Set-Location $root

& "$PSScriptRoot\assert-demo-db.ps1"

$sql = Get-Content -Raw -Encoding utf8 "$root\demo\sql\reset-business.sql"
$sql | docker exec -i ticket-demo-postgres psql -U ticket -d ticket_demo -v ON_ERROR_STOP=1
if ($LASTEXITCODE -ne 0) {
    throw "demo reset SQL failed"
}

Write-Host "ticket_demo business data reset. seed, users, cards, fixture game kept."
