# Installs the "Market Hours calendar sync" scheduled task for the current Windows user:
# every 15 minutes (and at log-on) it runs upload-calendar.ps1 without a window.
# Run again after changing upload-calendar.ps1. Remove with:
#   Unregister-ScheduledTask -TaskName 'Market Hours calendar sync' -Confirm:$false

$ErrorActionPreference = 'Stop'
$taskName = 'Market Hours calendar sync'
# In the user's profile, not AppData: files a packaged app (like the Claude app) creates under
# AppData go to its private copy, which Task Scheduler can't see.
$installDir = Join-Path $env:USERPROFILE 'MarketHoursSync'
New-Item -ItemType Directory -Force -Path $installDir | Out-Null
Copy-Item -Path (Join-Path $PSScriptRoot 'upload-calendar.ps1') -Destination (Join-Path $installDir 'upload-calendar.ps1') -Force

# A tiny windowless program starts PowerShell hidden, so nothing flashes up every 15 minutes.
# (conhost --headless and VBScript launchers don't work reliably from Task Scheduler on Windows 11.)
$launcher = Join-Path $installDir 'MarketHoursSyncLauncher.exe'
$csc = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319\csc.exe'
& $csc /nologo /target:winexe "/out:$launcher" (Join-Path $PSScriptRoot 'launcher.cs')
if ($LASTEXITCODE -ne 0) { throw "Couldn't build the launcher (csc exit code $LASTEXITCODE)." }
Remove-Item (Join-Path $installDir 'run-hidden.vbs') -ErrorAction SilentlyContinue

$action = New-ScheduledTaskAction -Execute $launcher -WorkingDirectory $installDir
$every15 = New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(1) -RepetitionInterval (New-TimeSpan -Minutes 15)
$atLogOn = New-ScheduledTaskTrigger -AtLogOn -User "$env:USERDOMAIN\$env:USERNAME"
$settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable `
    -ExecutionTimeLimit (New-TimeSpan -Minutes 5) -MultipleInstances IgnoreNew
Register-ScheduledTask -TaskName $taskName -Action $action -Trigger $every15, $atLogOn -Settings $settings `
    -Description 'Uploads SesCompanion''s MT5 calendar figures to the Market Hours phone app (secret GitHub gist).' -Force | Out-Null
Write-Host "Installed '$taskName': runs every 15 minutes while you're logged in."
