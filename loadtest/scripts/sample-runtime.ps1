param(
    [Parameter(Mandatory = $true)][string]$StopFile,
    [Parameter(Mandatory = $true)][string]$OutFile
)

. (Join-Path $PSScriptRoot "common.ps1")

$adminToken = (Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/auth/login" -ContentType "application/json" -Body (@{
    email = $AdminEmail
    password = $AdminPassword
} | ConvertTo-Json)).accessToken
$headers = @{ Authorization = "Bearer $adminToken" }

function Get-Metric([string]$name) {
    try {
        return (Invoke-RestMethod -Uri "$BaseUrl/actuator/metrics/$name" -Headers $headers).measurements
    } catch {
        return $null
    }
}

$samples = @()
while (-not (Test-Path $StopFile)) {
    $waiting = (Invoke-LoadSql -TuplesOnly -Sql "SELECT COUNT(*) FROM pg_stat_activity WHERE datname = 'ticket_load' AND wait_event_type = 'Lock';").Trim()
    $active = (Invoke-LoadSql -TuplesOnly -Sql "SELECT COUNT(*) FROM pg_stat_activity WHERE datname = 'ticket_load' AND state = 'active';").Trim()
    $waits = (Invoke-LoadSql -TuplesOnly -Sql "SELECT COALESCE(wait_event_type, 'CPU') || ':' || COALESCE(wait_event, 'running') || '=' || COUNT(*) FROM pg_stat_activity WHERE datname = 'ticket_load' AND state = 'active' GROUP BY wait_event_type, wait_event ORDER BY 1;")
    $samples += [ordered]@{
        at = (Get-Date).ToString("o")
        hikariActive = Get-Metric "hikaricp.connections.active"
        hikariPending = Get-Metric "hikaricp.connections.pending"
        hikariIdle = Get-Metric "hikaricp.connections.idle"
        hikariAcquire = Get-Metric "hikaricp.connections.acquire"
        processCpu = Get-Metric "process.cpu.usage"
        jvmMemoryUsed = Get-Metric "jvm.memory.used"
        jvmGcPause = Get-Metric "jvm.gc.pause"
        pgLockWaiting = $waiting
        pgActive = $active
        pgWaitEvents = @($waits)
    }
    Start-Sleep -Milliseconds 400
}

$samples | ConvertTo-Json -Depth 8 | Set-Content -Encoding utf8 $OutFile
