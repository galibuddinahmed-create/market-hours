# Uploads SesCompanion's MT5 calendar file to the Market Hours app's secret gist, when it has changed.
# Run every 15 minutes by the "Market Hours calendar sync" scheduled task (see install-task.ps1).
# Uses the GitHub CLI (gh) login already on this PC. Log: %LOCALAPPDATA%\MarketHoursSync\upload.log
param(
    [string]$GistId = '5136ddd82ad37063ace4c2df5f9672da'
)

$src = Join-Path $env:APPDATA 'MetaQuotes\Terminal\Common\Files\SesCompanion\calendar.json'
$stateDir = Join-Path $env:LOCALAPPDATA 'MarketHoursSync'
New-Item -ItemType Directory -Force -Path $stateDir | Out-Null
$logFile = Join-Path $stateDir 'upload.log'
$hashFile = Join-Path $stateDir 'last-hash.txt'

function Write-Log([string]$message) {
    "$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss') $message" | Add-Content -Path $logFile -Encoding UTF8
    # Keep the log short.
    $lines = @(Get-Content -Path $logFile)
    if ($lines.Count -gt 500) { $lines[-300..-1] | Set-Content -Path $logFile -Encoding UTF8 }
}

if (-not (Test-Path $src)) {
    Write-Log 'No calendar file yet: is MT5 open with SesCompanion 1.10 on a chart?'
    exit 0
}

$hash = (Get-FileHash -Path $src -Algorithm SHA256).Hash
if ((Test-Path $hashFile) -and ((Get-Content -Path $hashFile -Raw).Trim() -eq $hash)) {
    exit 0
}

$content = [IO.File]::ReadAllText($src, [Text.Encoding]::UTF8)
$payload = @{ files = @{ 'calendar.json' = @{ content = $content } } } | ConvertTo-Json -Depth 5 -Compress
$payloadFile = Join-Path $stateDir 'payload.json'
[IO.File]::WriteAllText($payloadFile, $payload, (New-Object Text.UTF8Encoding $false))

$gh = (Get-Command gh -ErrorAction SilentlyContinue).Source
if (-not $gh) { $gh = Join-Path $env:ProgramFiles 'GitHub CLI\gh.exe' }
& $gh api --method PATCH "/gists/$GistId" --input $payloadFile --silent
if ($LASTEXITCODE -ne 0) {
    Write-Log "Upload failed (gh exit code $LASTEXITCODE); will try again next run."
    exit 1
}
Set-Content -Path $hashFile -Value $hash -Encoding ASCII
Write-Log "Uploaded $((Get-Item $src).Length) bytes."
