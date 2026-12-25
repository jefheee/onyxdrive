<#
.SYNOPSIS
    Launches the Chevrolet MyLink 3 PC simulator (Google Desktop Head Unit + TCP relay).

.DESCRIPTION
    Verifies adb.exe, desktop-head-unit.exe, Python, and a connected Android phone,
    sets up `adb reverse tcp:<Port> tcp:<Port>`, starts `tools/dhu_relay.py` in the
    background (automatically stopped on exit), prints a quick-reference table of
    interactive DHU console commands, and launches Google Desktop Head Unit.

.PARAMETER Profile
    Display profile to load: `720p60` (default, 1280x720 @ 60fps, 145 dpi)
    or `480p` (fallback, 800x480 @ 60fps, 120 dpi).

.PARAMETER Port
    TCP port used by OnyxDrive's DHU Test Session over `adb reverse` (default: 5000).

.PARAMETER DhuPort
    Local PC TCP port where `desktop-head-unit.exe` connects to `dhu_relay.py` (default: 5277).
#>
[CmdletBinding()]
param(
    [ValidateSet('720p60', '480p')]
    [string]$Profile = '720p60',

    [ValidateRange(1024, 65535)]
    [int]$Port = 5000,

    [ValidateRange(1024, 65535)]
    [int]$DhuPort = 5277
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

function Resolve-ToolPath {
    param(
        [Parameter(Mandatory = $true)]
        [string]$CommandName,
        [Parameter(Mandatory = $true)]
        [string[]]$FallbackPaths
    )

    $cmd = Get-Command -Name $CommandName -ErrorAction SilentlyContinue
    if ($null -ne $cmd -and -not [string]::IsNullOrWhiteSpace($cmd.Source)) {
        return $cmd.Source
    }

    foreach ($candidate in $FallbackPaths) {
        if (-not [string]::IsNullOrWhiteSpace($candidate) -and (Test-Path -LiteralPath $candidate)) {
            return $candidate
        }
    }

    return $null
}

$repoRoot = Split-Path -Parent $PSScriptRoot
$relayScript = Join-Path $repoRoot 'tools\dhu_relay.py'

if ($Profile -eq '720p60') {
    $configFile = Join-Path $repoRoot 'tools\dhu_configs\mylink3_8inch_720p60.ini'
} else {
    $configFile = Join-Path $repoRoot 'tools\dhu_configs\mylink3_8inch_480p.ini'
}

if (-not (Test-Path -LiteralPath $relayScript)) {
    throw "Relay script not found: $relayScript"
}
if (-not (Test-Path -LiteralPath $configFile)) {
    throw "DHU config file not found: $configFile"
}

$sdkRootCandidates = @()
if (-not [string]::IsNullOrWhiteSpace($env:ANDROID_HOME)) {
    $sdkRootCandidates += $env:ANDROID_HOME
}
if (-not [string]::IsNullOrWhiteSpace($env:ANDROID_SDK_ROOT)) {
    $sdkRootCandidates += $env:ANDROID_SDK_ROOT
}
$sdkRootCandidates += (Join-Path $env:LOCALAPPDATA 'Android\Sdk')

$adbFallbacks = @()
$dhuFallbacks = @()
foreach ($sdkRoot in $sdkRootCandidates) {
    $adbFallbacks += (Join-Path $sdkRoot 'platform-tools\adb.exe')
    $dhuFallbacks += (Join-Path $sdkRoot 'extras\google\auto\desktop-head-unit.exe')
}

$adbPath = Resolve-ToolPath -CommandName 'adb' -FallbackPaths $adbFallbacks
if ($null -eq $adbPath) {
    throw "adb.exe not found on PATH or in Android SDK platform-tools ($($adbFallbacks -join ', '))."
}

$dhuPath = Resolve-ToolPath -CommandName 'desktop-head-unit' -FallbackPaths $dhuFallbacks
if ($null -eq $dhuPath) {
    throw "desktop-head-unit.exe not found on PATH or in Android SDK extras\google\auto ($($dhuFallbacks -join ', '))."
}

$pythonPath = Resolve-ToolPath -CommandName 'python' -FallbackPaths @()
if ($null -eq $pythonPath) {
    throw 'Python 3.10+ (python.exe) not found on PATH.'
}

Write-Host ''
Write-Host '=== OnyxDrive MyLink 3 PC Simulator ===' -ForegroundColor Cyan
Write-Host "Profile    : $Profile ($configFile)"
Write-Host "ADB        : $adbPath"
Write-Host "DHU        : $dhuPath"
Write-Host "Python     : $pythonPath"
Write-Host "Ports      : phone/proxy=127.0.0.1:$Port  <=>  DHU=127.0.0.1:$DhuPort"
Write-Host ''

# 1. Verify connected Android device
$adbDevicesOutput = & $adbPath devices 2>&1
if ($LASTEXITCODE -ne 0) {
    throw "Failed to run 'adb devices': $adbDevicesOutput"
}

$connectedDevices = @(
    $adbDevicesOutput |
        Where-Object { $_ -match '^\S+\s+device$' }
)

if ($connectedDevices.Count -eq 0) {
    Write-Host 'ADB device list:' -ForegroundColor Yellow
    $adbDevicesOutput | ForEach-Object { Write-Host "  $_" }
    throw 'No authorized Android device detected. Connect your phone via USB, enable USB Debugging, and accept the RSA prompt.'
}

Write-Host "Connected device(s): $($connectedDevices.Count)" -ForegroundColor Green

# 2. Configure adb reverse (and ensure no conflicting adb forward on DhuPort)
& $adbPath forward --remove "tcp:$DhuPort" 2>$null | Out-Null
$global:LASTEXITCODE = 0

Write-Host "Setting up adb reverse tcp:$Port tcp:$Port ..."
& $adbPath reverse "tcp:$Port" "tcp:$Port"
if ($LASTEXITCODE -ne 0) {
    throw "adb reverse tcp:$Port tcp:$Port failed with exit code $LASTEXITCODE."
}

# 3. Start dhu_relay.py in background
$relayOutLog = Join-Path $env:TEMP 'onyxdrive-dhu-relay.out.log'
$relayErrLog = Join-Path $env:TEMP 'onyxdrive-dhu-relay.err.log'
$relayArgs = @($relayScript, '--car-port', $Port.ToString(), '--dhu-port', $DhuPort.ToString())

$relayProc = $null
try {
    Write-Host "Starting dhu_relay.py in background (log: $relayOutLog) ..."
    $relayProc = Start-Process -FilePath $pythonPath `
        -ArgumentList $relayArgs `
        -WorkingDirectory $repoRoot `
        -WindowStyle Hidden `
        -RedirectStandardOutput $relayOutLog `
        -RedirectStandardError $relayErrLog `
        -PassThru

    Start-Sleep -Milliseconds 400
    if ($relayProc.HasExited) {
        $errText = ''
        if (Test-Path -LiteralPath $relayErrLog) {
            $errText = Get-Content -LiteralPath $relayErrLog -Raw
        }
        throw "dhu_relay.py exited prematurely (code $($relayProc.ExitCode)). $errText"
    }

    Write-Host "Relay running (PID $($relayProc.Id))." -ForegroundColor Green
    Write-Host ''
    Write-Host 'Next step on your phone:' -ForegroundColor Yellow
    Write-Host "  Open OnyxDrive -> tap 'Iniciar Sessao de Teste DHU (127.0.0.1:$Port)'"
    Write-Host ''
    Write-Host 'Interactive DHU Console Commands (Quick Reference):' -ForegroundColor Cyan
    Write-Host '+-----------------------------------+----------------------------------------------+'
    Write-Host '| Command                           | Action                                       |'
    Write-Host '+-----------------------------------+----------------------------------------------+'
    Write-Host '| day / night / daynight            | Switch or toggle Day/Night sensor mode       |'
    Write-Host '| driving_status 0                  | Parked (unrestricted UI / keyboard allowed)  |'
    Write-Host '| driving_status 1                  | Moving - no video                            |'
    Write-Host '| driving_status 31                 | Moving - full driving restrictions           |'
    Write-Host '| keycode search                    | Steering wheel Voice / Google Assistant key  |'
    Write-Host '| keycode next                      | Steering wheel Next Track key                |'
    Write-Host '| keycode prev                      | Steering wheel Previous Track key            |'
    Write-Host '| keycode playpause                 | Steering wheel Play / Pause media key        |'
    Write-Host '| keycode home / keycode back       | Head unit Home / Back navigation keys        |'
    Write-Host '| Mouse click & drag on DHU window  | Capacitive 8" touchscreen input              |'
    Write-Host '| exit  (or Ctrl+C)                 | Close DHU and stop background relay          |'
    Write-Host '+-----------------------------------+----------------------------------------------+'
    Write-Host ''

    # 4. Launch Desktop Head Unit in foreground
    $dhuArgs = @('-c', $configFile)
    if ($DhuPort -ne 5277) {
        $dhuArgs += @('-a', $DhuPort.ToString())
    }

    Write-Host "Launching Desktop Head Unit ($($dhuArgs -join ' ')) ..." -ForegroundColor Cyan
    & $dhuPath @dhuArgs
}
finally {
    Write-Host ''
    if ($null -ne $relayProc -and -not $relayProc.HasExited) {
        Write-Host "Stopping background dhu_relay.py (PID $($relayProc.Id)) ..."
        Stop-Process -Id $relayProc.Id -Force -ErrorAction SilentlyContinue
    }

    Write-Host "Cleaning up adb reverse tcp:$Port ..."
    & $adbPath reverse --remove "tcp:$Port" 2>$null | Out-Null
    Write-Host 'Simulator stopped.' -ForegroundColor Green
}
