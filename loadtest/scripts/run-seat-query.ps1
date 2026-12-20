param(
    [int]$Vus = 10,
    [string]$Duration = "15s",
    [string]$SummaryName,
    [switch]$SampleRuntime
)

. (Join-Path $PSScriptRoot "common.ps1")

if (-not $SummaryName) {
    $SummaryName = "c-seat-query-vus$Vus"
}

New-Item -ItemType Directory -Force -Path $ResultsDir | Out-Null
Wait-HttpOk "$BaseUrl/actuator/health"
& (Join-Path $PSScriptRoot "export-fixture.ps1") | Out-Null
$fx = Get-Content (Join-Path $ResultsDir "fixture.json") -Raw | ConvertFrom-Json

$summary = Join-Path $ResultsDir "$SummaryName.json"
$k6Args = @(
    "run", "--summary-export", $summary,
    "-e", "BASE_URL=$BaseUrl",
    "-e", "GAME_ID=$($fx.gameId)",
    "-e", "SECTION_ID=$($fx.sectionId)",
    "-e", "SEAT_IDS=$($fx.seatIds -join ',')",
    "-e", "QUERY_VUS=$Vus",
    "-e", "QUERY_DURATION=$Duration",
    (Join-Path $RepoRoot "loadtest\k6\c-seat-query.js")
)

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
        throw "k6 failed: $SummaryName"
    }
} finally {
    if ($SampleRuntime) {
        New-Item -ItemType File -Force -Path $stopFile | Out-Null
        if ($sampler -and -not $sampler.HasExited) {
            Wait-Process -Id $sampler.Id -Timeout 20 -ErrorAction SilentlyContinue
        }
        Remove-Item $stopFile -Force -ErrorAction SilentlyContinue
    }
}

Write-Output $summary
