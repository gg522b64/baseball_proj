. (Join-Path $PSScriptRoot "common.ps1")

$adminToken = (Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/auth/login" -ContentType "application/json" -Body (@{
    email = $AdminEmail
    password = $AdminPassword
} | ConvertTo-Json)).accessToken
$headers = @{ Authorization = "Bearer $adminToken" }

function Get-MetricValue([string]$name) {
    try {
        $metric = Invoke-RestMethod -Uri "$BaseUrl/actuator/metrics/$name" -Headers $headers
        return $metric.measurements
    } catch {
        return $null
    }
}

$snapshot = [ordered]@{
    collectedAt = (Get-Date).ToString("o")
    hikariActive = Get-MetricValue "hikaricp.connections.active"
    hikariIdle = Get-MetricValue "hikaricp.connections.idle"
    hikariPending = Get-MetricValue "hikaricp.connections.pending"
    hikariMax = Get-MetricValue "hikaricp.connections.max"
    jvmMemoryUsed = Get-MetricValue "jvm.memory.used"
    jvmGcPause = Get-MetricValue "jvm.gc.pause"
    processCpu = Get-MetricValue "process.cpu.usage"
    pgActivity = (Invoke-LoadSql -Sql "SELECT state, COUNT(*) FROM pg_stat_activity WHERE datname = 'ticket_load' GROUP BY state ORDER BY state;")
    pgLocks = (Invoke-LoadSql -Sql "SELECT mode, COUNT(*) FROM pg_locks l JOIN pg_database d ON d.oid = l.database WHERE d.datname = 'ticket_load' GROUP BY mode ORDER BY mode;")
    dockerStats = (docker stats --no-stream --format "{{.Name}} {{.CPUPerc}} {{.MemUsage}}" ticket-load-postgres ticket-load-redis ticket-load-kafka)
}

$out = Join-Path $ResultsDir ("runtime-{0}.json" -f (Get-Date -Format "yyyyMMdd-HHmmss"))
$snapshot | ConvertTo-Json -Depth 6 | Set-Content -Encoding utf8 $out
Write-Output $out
