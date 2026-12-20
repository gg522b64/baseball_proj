. (Join-Path $PSScriptRoot "common.ps1")

New-Item -ItemType Directory -Force -Path $ResultsDir | Out-Null
Wait-HttpOk "$BaseUrl/actuator/health"

function Reset-BusinessData {
    Invoke-LoadSqlFile (Join-Path $RepoRoot "loadtest\sql\reset-business.sql")
}

function Apply-OnSaleFixture {
    Invoke-LoadSqlFile (Join-Path $RepoRoot "loadtest\sql\fixture-onsale-game.sql")
}

function Get-Fixture {
    & (Join-Path $PSScriptRoot "export-fixture.ps1") | Out-Null
    return Get-Content (Join-Path $ResultsDir "fixture.json") -Raw | ConvertFrom-Json
}

function Invoke-K6 {
    param(
        [string]$Script,
        [hashtable]$EnvVars,
        [string]$SummaryName,
        [switch]$SampleRuntime
    )
    $summary = Join-Path $ResultsDir "$SummaryName.json"
    $k6Args = @("run", "--summary-export", $summary)
    foreach ($key in $EnvVars.Keys) {
        $k6Args += @("-e", "$key=$($EnvVars[$key])")
    }
    $k6Args += (Join-Path $RepoRoot "loadtest\k6\$Script")

    $sampler = $null
    $stopFile = Join-Path $ResultsDir "$SummaryName.stop"
    if ($SampleRuntime) {
        if (Test-Path $stopFile) { Remove-Item $stopFile -Force }
        $sampleOut = Join-Path $ResultsDir "$SummaryName-runtime.json"
        $sampler = Start-Process -FilePath "powershell" -ArgumentList @(
            "-NoProfile", "-ExecutionPolicy", "Bypass",
            "-File", (Join-Path $PSScriptRoot "sample-runtime.ps1"),
            "-StopFile", $stopFile,
            "-OutFile", $sampleOut
        ) -PassThru -WindowStyle Hidden
    }

    try {
        & $K6 @k6Args
        if ($LASTEXITCODE -ne 0) {
            throw "k6 failed: $Script"
        }
    } finally {
        if ($SampleRuntime) {
            New-Item -ItemType File -Force -Path $stopFile | Out-Null
            if ($sampler -and -not $sampler.HasExited) {
                Wait-Process -Id $sampler.Id -Timeout 15 -ErrorAction SilentlyContinue
            }
            Remove-Item $stopFile -Force -ErrorAction SilentlyContinue
        }
    }
}

Apply-OnSaleFixture
& (Join-Path $PSScriptRoot "setup-users.ps1")

$repeats = 3
for ($run = 1; $run -le $repeats; $run++) {
    Reset-BusinessData
    Apply-OnSaleFixture
    $fx = Get-Fixture
    $seatCsv = ($fx.seatIds -join ",")
    Invoke-K6 "a-hold-contention.js" @{
        BASE_URL = $BaseUrl
        GAME_ID = $fx.gameId
        SECTION_ID = $fx.sectionId
        SEAT_IDS = $seatCsv
    } "a-hold-contention-run$run" -SampleRuntime
    & (Join-Path $PSScriptRoot "collect-runtime.ps1") | Out-Null
    $verify = Invoke-LoadSql -Sql @"
SELECT
    (SELECT COUNT(*) FROM reservations r
     JOIN game_seats gs ON gs.id = r.game_seat_id
     WHERE r.game_id = $($fx.gameId)
       AND gs.seat_id = $($fx.seatIds[0])
       AND r.status IN ('HELD', 'CONFIRMED')) AS active_reservations,
    (SELECT gs.status FROM game_seats gs
     WHERE gs.game_id = $($fx.gameId) AND gs.seat_id = $($fx.seatIds[0])) AS game_seat_status;
"@
    $verify | Set-Content -Encoding utf8 (Join-Path $ResultsDir "a-verify-run$run.txt")
}

for ($run = 1; $run -le $repeats; $run++) {
    Reset-BusinessData
    Apply-OnSaleFixture
    $fx = Get-Fixture
    $seatCsv = ($fx.seatIds -join ",")
    Invoke-K6 "b-hold-distinct.js" @{
        BASE_URL = $BaseUrl
        GAME_ID = $fx.gameId
        SECTION_ID = $fx.sectionId
        SEAT_IDS = $seatCsv
    } "b-hold-distinct-run$run" -SampleRuntime
    & (Join-Path $PSScriptRoot "collect-runtime.ps1") | Out-Null
    $verify = Invoke-LoadSql -Sql @"
SELECT COUNT(*) AS active_reservations
FROM reservations
WHERE game_id = $($fx.gameId) AND status IN ('HELD', 'CONFIRMED');
"@
    $verify | Set-Content -Encoding utf8 (Join-Path $ResultsDir "b-verify-run$run.txt")
}

Reset-BusinessData
Apply-OnSaleFixture
$fx = Get-Fixture
foreach ($vus in @(10, 50, 100)) {
    foreach ($run in 1..2) {
        Invoke-K6 "c-seat-query.js" @{
            BASE_URL = $BaseUrl
            GAME_ID = $fx.gameId
            SECTION_ID = $fx.sectionId
            SEAT_IDS = ($fx.seatIds -join ",")
            QUERY_VUS = $vus
            QUERY_DURATION = "15s"
        } "c-seat-query-vus$vus-run$run" -SampleRuntime
        & (Join-Path $PSScriptRoot "collect-runtime.ps1") | Out-Null
    }
}

for ($run = 1; $run -le $repeats; $run++) {
    Reset-BusinessData
    Apply-OnSaleFixture
    $fx = Get-Fixture
    $token = (Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/auth/login" -ContentType "application/json" -Body (@{
        email = "load-user-001@example.com"
        password = $UserPassword
    } | ConvertTo-Json)).accessToken
    $headers = @{ Authorization = "Bearer $token" }
    $hold = Invoke-WebRequest -Method Post -Uri "$BaseUrl/api/v1/games/$($fx.gameId)/seats/$($fx.seatIds[0])/holds" -Headers $headers -UseBasicParsing
    $reservationId = ($hold.Content | ConvertFrom-Json).reservationId
    $cardId = (Invoke-RestMethod -Method Get -Uri "$BaseUrl/api/v1/cards" -Headers $headers)[0].id
    $idemKey = "load-d-run$run"
    Invoke-K6 "d-payment-idempotency.js" @{
        BASE_URL = $BaseUrl
        RESERVATION_ID = $reservationId
        CARD_ID = $cardId
        IDEMPOTENCY_KEY = $idemKey
    } "d-payment-idempotency-run$run" -SampleRuntime
    $verify = Invoke-LoadSql -Sql @"
SELECT
    (SELECT COUNT(*) FROM payments WHERE reservation_id = $reservationId) AS payments,
    (SELECT status FROM reservations WHERE id = $reservationId) AS reservation_status,
    (SELECT gs.status FROM reservations r JOIN game_seats gs ON gs.id = r.game_seat_id WHERE r.id = $reservationId) AS seat_status,
    (SELECT COUNT(*) FROM outbox_events WHERE event_type = 'RESERVATION_CONFIRMED' AND aggregate_id = $reservationId) AS confirmed_outbox;
"@
    $verify | Set-Content -Encoding utf8 (Join-Path $ResultsDir "d-verify-run$run.txt")
}

Reset-BusinessData
Apply-OnSaleFixture
$fx = Get-Fixture
$before = Invoke-LoadSql -Sql (Get-Content (Join-Path $RepoRoot "loadtest\sql\snapshot-kafka.sql") -Raw)
$sw = [System.Diagnostics.Stopwatch]::StartNew()
Invoke-K6 "e-prepare-payments.js" @{
    BASE_URL = $BaseUrl
    GAME_ID = $fx.gameId
    SECTION_ID = $fx.sectionId
    SEAT_IDS = ($fx.seatIds -join ",")
    PAY_USERS = 50
} "e-prepare-payments"
$paidAt = $sw.ElapsedMilliseconds

$deadline = (Get-Date).AddSeconds(40)
do {
    Start-Sleep -Seconds 2
    $snap = Invoke-LoadSql -TuplesOnly -Sql "SELECT COUNT(*) FROM notifications;"
    $pending = Invoke-LoadSql -TuplesOnly -Sql "SELECT COUNT(*) FROM outbox_events WHERE publish_status = 'PENDING';"
} while ((([int]$snap.Trim()) -lt 50 -or ([int]$pending.Trim()) -gt 0) -and (Get-Date) -lt $deadline)
$caughtUpMs = $sw.ElapsedMilliseconds

$after = Invoke-LoadSql -Sql (Get-Content (Join-Path $RepoRoot "loadtest\sql\snapshot-kafka.sql") -Raw)
$adminToken = (Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/auth/login" -ContentType "application/json" -Body (@{
    email = $AdminEmail
    password = $AdminPassword
} | ConvertTo-Json)).accessToken
$lag = Invoke-RestMethod -Uri "$BaseUrl/api/v1/admin/kafka/consumer-lag" -Headers @{ Authorization = "Bearer $adminToken" }

# Kafka 장애 후 복구
Reset-BusinessData
Apply-OnSaleFixture
$fx = Get-Fixture
docker pause ticket-load-kafka | Out-Null
try {
    Invoke-K6 "e-prepare-payments.js" @{
        BASE_URL = $BaseUrl
        GAME_ID = $fx.gameId
        SECTION_ID = $fx.sectionId
        SEAT_IDS = ($fx.seatIds -join ",")
        PAY_USERS = 20
    } "e-prepare-payments-kafka-down"
    $pendingDuringOutage = (Invoke-LoadSql -TuplesOnly -Sql "SELECT COUNT(*) FROM outbox_events WHERE publish_status = 'PENDING';").Trim()
} finally {
    docker unpause ticket-load-kafka | Out-Null
}
$recoverWatch = [System.Diagnostics.Stopwatch]::StartNew()
$recoverDeadline = (Get-Date).AddSeconds(60)
do {
    Start-Sleep -Seconds 2
    $pending = (Invoke-LoadSql -TuplesOnly -Sql "SELECT COUNT(*) FROM outbox_events WHERE publish_status = 'PENDING';").Trim()
    $notes = (Invoke-LoadSql -TuplesOnly -Sql "SELECT COUNT(*) FROM notifications;").Trim()
} while ((([int]$pending) -gt 0 -or ([int]$notes) -lt 20) -and (Get-Date) -lt $recoverDeadline)
$recoverMs = $recoverWatch.ElapsedMilliseconds
$afterRecover = Invoke-LoadSql -Sql (Get-Content (Join-Path $RepoRoot "loadtest\sql\snapshot-kafka.sql") -Raw)

$eReport = [ordered]@{
    paymentsPreparedMs = $paidAt
    catchUpMs = $caughtUpMs
    before = "$before"
    after = "$after"
    lag = $lag
    pendingDuringOutage = $pendingDuringOutage
    recoverMs = $recoverMs
    afterRecover = "$afterRecover"
}
$eReport | ConvertTo-Json -Depth 6 | Set-Content -Encoding utf8 (Join-Path $ResultsDir "e-kafka-async.json")

Write-Output "baseline complete"
