param(
    [int]$PoolSize = 10,
    [switch]$Compression
)

. (Join-Path $PSScriptRoot "common.ps1")

$listeners = Get-NetTCPConnection -LocalPort 8081 -State Listen -ErrorAction SilentlyContinue
foreach ($listener in $listeners) {
    Stop-Process -Id $listener.OwningProcess -Force -ErrorAction SilentlyContinue
}
Start-Sleep -Seconds 2

$env:SPRING_PROFILES_ACTIVE = "load"
$env:SPRING_DATASOURCE_HIKARI_MAXIMUM_POOL_SIZE = "$PoolSize"
if ($Compression) {
    $env:SERVER_COMPRESSION_ENABLED = "true"
    $env:SERVER_COMPRESSION_MIME_TYPES = "application/json"
    $env:SERVER_COMPRESSION_MIN_RESPONSE_SIZE = "1024"
} else {
    Remove-Item Env:SERVER_COMPRESSION_ENABLED -ErrorAction SilentlyContinue
    Remove-Item Env:SERVER_COMPRESSION_MIME_TYPES -ErrorAction SilentlyContinue
    Remove-Item Env:SERVER_COMPRESSION_MIN_RESPONSE_SIZE -ErrorAction SilentlyContinue
}

$compressFlag = 0
if ($Compression) { $compressFlag = 1 }
$log = Join-Path $ResultsDir ("boot-pool{0}-compress{1}.log" -f $PoolSize, $compressFlag)
$proc = Start-Process -FilePath ".\gradlew.bat" -ArgumentList "bootRun" -WorkingDirectory $RepoRoot -RedirectStandardOutput $log -RedirectStandardError "$log.err" -PassThru
Wait-HttpOk "$BaseUrl/actuator/health" 180
Write-Output ("started pid={0} pool={1} compression={2}" -f $proc.Id, $PoolSize, [bool]$Compression)
