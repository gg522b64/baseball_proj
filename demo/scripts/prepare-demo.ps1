# 데모 DB에 판매 중 경기와 판매 좌석을 넣고, API로 데모 사용자·테스트 카드를 준비한다.
# 다시 실행하면 기존 데모 경기와 예약·결제·알림을 비운 뒤 Fixture를 다시 넣는다.
# 개발 DB ticket 과 부하 DB ticket_load 는 변경하지 않는다.
$ErrorActionPreference = "Stop"
$OutputEncoding = [Console]::OutputEncoding = [System.Text.UTF8Encoding]::new()
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
Set-Location $root

& "$PSScriptRoot\assert-demo-db.ps1"

function Invoke-DemoSqlFile {
    param(
        [Parameter(Mandatory = $true)][string]$Path,
        [switch]$TuplesOnly
    )
    $sql = Get-Content -Raw -Encoding utf8 $Path
    $dockerArgs = @("exec", "-i", "ticket-demo-postgres", "psql", "-U", "ticket", "-d", "ticket_demo", "-v", "ON_ERROR_STOP=1")
    if ($TuplesOnly) {
        $dockerArgs += @("-t", "-A")
    }
    $output = $sql | & docker @dockerArgs
    if ($LASTEXITCODE -ne 0) {
        throw "demo SQL failed: $Path"
    }
    return $output
}

# 이전 Fixture 경기와 예약을 교체한다. 시드 구단·좌석, 데모 사용자·카드는 유지한다.
Invoke-DemoSqlFile -Path "$root\demo\sql\reset-business.sql" | Out-Null
Invoke-DemoSqlFile -Path "$root\demo\sql\clear-fixture-games.sql" | Out-Null
Invoke-DemoSqlFile -Path "$root\demo\sql\fixture-onsale-game.sql" | Out-Null

$baseUrl = if ($env:DEMO_BASE_URL) { $env:DEMO_BASE_URL } else { "http://localhost:8082" }
$password = if ($env:DEMO_USER_PASSWORD) { $env:DEMO_USER_PASSWORD } else { "DemoUser123!" }
$users = @(
    "demo-user-001@example.com",
    "demo-user-002@example.com"
)

foreach ($email in $users) {
    try {
        Invoke-RestMethod -Method Post -Uri "$baseUrl/api/v1/auth/signup" -ContentType "application/json" -Body (@{
            email = $email
            password = $password
        } | ConvertTo-Json) | Out-Null
    } catch {
        $status = $_.Exception.Response.StatusCode.value__
        if ($status -ne 409) {
            throw
        }
    }

    $token = (Invoke-RestMethod -Method Post -Uri "$baseUrl/api/v1/auth/login" -ContentType "application/json; charset=utf-8" -Body (@{
        email = $email
        password = $password
    } | ConvertTo-Json)).accessToken

    $headers = @{ Authorization = "Bearer $token" }
    $cards = Invoke-RestMethod -Method Get -Uri "$baseUrl/api/v1/cards" -Headers $headers
    if (-not $cards -or $cards.Count -eq 0) {
        $expiresOn = (Get-Date).AddYears(2).ToString("yyyy-MM-dd")
        $cardBody = [System.Text.Encoding]::UTF8.GetBytes((@{
            alias = "데모카드"
            cardNumber = "4111111111111111"
            expiresOn = $expiresOn
            brand = "VISA"
        } | ConvertTo-Json))
        Invoke-RestMethod -Method Post -Uri "$baseUrl/api/v1/cards" -Headers $headers -ContentType "application/json; charset=utf-8" -Body $cardBody | Out-Null
    }
}

$gameId = ((Invoke-DemoSqlFile -Path "$root\demo\sql\select-game-id.sql" -TuplesOnly) | Out-String).Trim()
if (-not $gameId) {
    throw "demo fixture gameId를 찾지 못했다."
}

Write-Host "demo fixture ready. gameId=$gameId baseUrl=$baseUrl"
Write-Host "users: $($users -join ', ')"
