. (Join-Path $PSScriptRoot "common.ps1")

$sqlDir = Join-Path $RepoRoot "loadtest\sql"
$gameId = "$(Invoke-LoadSqlFileTuples (Join-Path $sqlDir "select-game-id.sql"))".Trim()
$sectionId = "$(Invoke-LoadSqlFileTuples (Join-Path $sqlDir "select-section-id.sql"))".Trim()
$seatIds = @(Invoke-LoadSqlFileTuples (Join-Path $sqlDir "select-seat-ids.sql")) |
    ForEach-Object { "$_".Trim() } |
    Where-Object { $_ -ne "" }

if (-not $gameId -or -not $sectionId -or $seatIds.Count -lt 100) {
    throw "fixture ids are incomplete. gameId=$gameId sectionId=$sectionId seats=$($seatIds.Count)"
}

$fixture = [ordered]@{
    gameId = [int]$gameId
    sectionId = [int]$sectionId
    seatIds = @($seatIds | ForEach-Object { [int]$_ })
}

New-Item -ItemType Directory -Force -Path $ResultsDir | Out-Null
$fixturePath = Join-Path $ResultsDir "fixture.json"
$fixture | ConvertTo-Json | Set-Content -Encoding utf8 $fixturePath
Write-Output $fixturePath
