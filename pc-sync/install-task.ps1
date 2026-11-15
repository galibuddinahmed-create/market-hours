# Installs the "Market Hours calendar sync" scheduled task for the current Windows user:
# every 15 minutes (and at log-on) it runs upload-calendar.ps1 without a window.
# Run again after changing upload-calendar.ps1. Remove with:
#   Unregister-ScheduledTask -TaskName 'Market Hours calendar sync' -Confirm:$false

$taskName = 'Market Hours calendar sync'
$installDir = Join-Path $env:LOCALAPPDATA 'MarketHoursSync'
New-Item -ItemType Directory -Force -Path $installDir | Out-Null
$script = Join-Path $installDir 'upload-calendar.ps1'
Copy-Item -Path (Join-Path $PSScriptRoot 'upload-calendar.ps1') -Destination $script -Force

# conhost --headless keeps PowerShell's window from flashing up every 15 minutes.
$action = New-ScheduledTaskAction -Execute 'conhost.exe' `
    -Argument "--headless powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$script`""
$every15 = New-ScheduledTaskTrigger -Once -At (Get-Date).AddMinutes(1) -RepetitionInterval (New-TimeSpan -Minutes 15)
$atLogOn = New-ScheduledTaskTrigger -AtLogOn -User "$env:USERDOMAIN\$env:USERNAME"
$settings = New-ScheduledTaskSettingsSet -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries -StartWhenAvailable `
    -ExecutionTimeLimit (New-TimeSpan -Minutes 5) -MultipleInstances IgnoreNew
Register-ScheduledTask -TaskName $taskName -Action $action -Trigger $every15, $atLogOn -Settings $settings `
    -Description 'Uploads SesCompanion''s MT5 calendar figures to the Market Hours phone app (secret GitHub gist).' -Force | Out-Null
Write-Host "Installed '$taskName': runs every 15 minutes while you're logged in."
