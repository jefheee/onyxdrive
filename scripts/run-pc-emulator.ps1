<#
.SYNOPSIS
    Prepara e inicia o emulador Android no PC configurado como MyLink 3 8" (1280x720 landscape)
    para testar o OnyxDrive.

.DESCRIPTION
    Auto-detecta sdkmanager.bat, avdmanager.bat, emulator.exe, adb.exe e system-images sob
    $env:LOCALAPPDATA\Android\Sdk (com suporte a ANDROID_HOME / ANDROID_SDK_ROOT).
    Se o emulador ou uma system-image Google APIs (x86_64/arm64) estiverem ausentes,
    instala automaticamente quando -InstallMissing for informado ou exibe o comando exato
    do sdkmanager e encerra com codigo 1.
    Cria o AVD com perfil MyLink 3 8" landscape caso ainda nao exista, inicia o emulador,
    aguarda o boot completo (sys.boot_completed == 1), instala o APK debug (salvo -SkipInstall)
    e abre a CarHubActivity em modo standalone_preview (ou MainActivity com -LaunchMain).

.PARAMETER AvdName
    Nome do Android Virtual Device (padrao: OnyxDrive_MyLink8).

.PARAMETER InstallMissing
    Aceita licencas e instala automaticamente "emulator" e
    "system-images;android-35;google_apis;x86_64" via sdkmanager.bat caso estejam ausentes.

.PARAMETER LaunchMain
    Inicia com.onyxdrive.app/.MainActivity em vez da CarHubActivity em modo standalone_preview.

.PARAMETER SkipInstall
    Pula a instalacao do APK debug (app\build\outputs\apk\debug\app-debug.apk).

.PARAMETER WipeData
    Inicia o emulador com -wipe-data para limpar o estado do AVD.

.EXAMPLE
    .\scripts\run-pc-emulator.ps1 -InstallMissing

.EXAMPLE
    .\scripts\run-pc-emulator.ps1 -SkipInstall -LaunchMain
#>
[CmdletBinding()]
param(
    [string]$AvdName = 'OnyxDrive_MyLink8',

    [switch]$InstallMissing,

    [switch]$LaunchMain,

    [switch]$SkipInstall,

    [switch]$WipeData
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$DefaultSystemImagePackage = 'system-images;android-35;google_apis;x86_64'

function Resolve-SdkRoot {
    $candidates = @()
    $defaultSdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk'
    $candidates += $defaultSdk

    if (-not [string]::IsNullOrWhiteSpace($env:ANDROID_HOME)) {
        $candidates += $env:ANDROID_HOME
    }
    if (-not [string]::IsNullOrWhiteSpace($env:ANDROID_SDK_ROOT)) {
        $candidates += $env:ANDROID_SDK_ROOT
    }

    foreach ($candidate in $candidates) {
        if (-not [string]::IsNullOrWhiteSpace($candidate) -and (Test-Path -LiteralPath $candidate)) {
            return (Resolve-Path -LiteralPath $candidate).Path
        }
    }

    return $defaultSdk
}

function Find-CmdlineTool {
    param(
        [Parameter(Mandatory = $true)]
        [string]$SdkRoot,
        [Parameter(Mandatory = $true)]
        [string]$ToolFileName
    )

    $directCandidates = @(
        (Join-Path $SdkRoot "cmdline-tools\latest\bin\$ToolFileName"),
        (Join-Path $SdkRoot "tools\bin\$ToolFileName")
    )

    foreach ($path in $directCandidates) {
        if (Test-Path -LiteralPath $path) {
            return $path
        }
    }

    $cmdlineRoot = Join-Path $SdkRoot 'cmdline-tools'
    if (Test-Path -LiteralPath $cmdlineRoot) {
        $found = Get-ChildItem -LiteralPath $cmdlineRoot -Directory -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending |
            ForEach-Object { Join-Path $_.FullName "bin\$ToolFileName" } |
            Where-Object { Test-Path -LiteralPath $_ } |
            Select-Object -First 1

        if ($null -ne $found) {
            return $found
        }
    }

    $cmd = Get-Command -Name $ToolFileName -ErrorAction SilentlyContinue
    if ($null -ne $cmd -and -not [string]::IsNullOrWhiteSpace($cmd.Source)) {
        return $cmd.Source
    }

    return $null
}

function Find-SystemImagePackage {
    param(
        [Parameter(Mandatory = $true)]
        [string]$SdkRoot
    )

    $imagesRoot = Join-Path $SdkRoot 'system-images'
    if (-not (Test-Path -LiteralPath $imagesRoot)) {
        return $null
    }

    $candidates = @()
    $apiDirs = Get-ChildItem -LiteralPath $imagesRoot -Directory -ErrorAction SilentlyContinue
    foreach ($apiDir in $apiDirs) {
        $apiScore = 0
        if ($apiDir.Name -match '^android-(\d+)') {
            $apiScore = [int]$Matches[1]
        }

        $tagDirs = Get-ChildItem -LiteralPath $apiDir.FullName -Directory -ErrorAction SilentlyContinue
        foreach ($tagDir in $tagDirs) {
            if ($tagDir.Name -notin @('google_apis', 'google_apis_playstore')) {
                continue
            }

            $tagScore = if ($tagDir.Name -eq 'google_apis') { 2 } else { 1 }
            $abiDirs = Get-ChildItem -LiteralPath $tagDir.FullName -Directory -ErrorAction SilentlyContinue
            foreach ($abiDir in $abiDirs) {
                if ($abiDir.Name -notin @('x86_64', 'arm64-v8a', 'arm64')) {
                    continue
                }

                $hasSystemImg = Test-Path -LiteralPath (Join-Path $abiDir.FullName 'system.img')
                $hasSourceProps = Test-Path -LiteralPath (Join-Path $abiDir.FullName 'source.properties')
                if (-not ($hasSystemImg -or $hasSourceProps)) {
                    continue
                }

                $abiScore = if ($abiDir.Name -eq 'x86_64') { 2 } else { 1 }
                $candidates += [PSCustomObject]@{
                    Package  = "system-images;$($apiDir.Name);$($tagDir.Name);$($abiDir.Name)"
                    AbiScore = $abiScore
                    TagScore = $tagScore
                    ApiScore = $apiScore
                }
            }
        }
    }

    if ($candidates.Count -eq 0) {
        return $null
    }

    $best = $candidates |
        Sort-Object -Property AbiScore, ApiScore, TagScore -Descending |
        Select-Object -First 1

    return $best.Package
}

function Add-JavaHomeToPath {
    if ([string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
        return
    }

    $javaBin = Join-Path $env:JAVA_HOME 'bin'
    if (-not (Test-Path -LiteralPath $javaBin)) {
        return
    }

    $currentEntries = $env:PATH -split ';'
    if ($currentEntries.Count -eq 0 -or $currentEntries[0].TrimEnd('\') -ine $javaBin.TrimEnd('\')) {
        $env:PATH = "$javaBin;$env:PATH"
    }
}

function Invoke-NativeAllowStderr {
    param(
        [Parameter(Mandatory = $true)]
        [scriptblock]$Action
    )

    $prevPreference = $ErrorActionPreference
    try {
        $ErrorActionPreference = 'Continue'
        & $Action
    }
    finally {
        $ErrorActionPreference = $prevPreference
    }
}

function Set-AvdConfigOverrides {
    param(
        [Parameter(Mandatory = $true)]
        [string]$ConfigIniPath,
        [Parameter(Mandatory = $true)]
        [System.Collections.Specialized.OrderedDictionary]$Overrides
    )

    $lines = New-Object System.Collections.Generic.List[string]
    if (Test-Path -LiteralPath $ConfigIniPath) {
        foreach ($line in (Get-Content -LiteralPath $ConfigIniPath)) {
            $lines.Add($line)
        }
    }

    foreach ($key in $Overrides.Keys) {
        $value = $Overrides[$key]
        $pattern = '^\s*' + [regex]::Escape($key) + '\s*='
        $updated = $false

        for ($i = 0; $i -lt $lines.Count; $i++) {
            if ($lines[$i] -match $pattern) {
                $lines[$i] = "$key=$value"
                $updated = $true
                break
            }
        }

        if (-not $updated) {
            $lines.Add("$key=$value")
        }
    }

    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllLines($ConfigIniPath, $lines.ToArray(), $utf8NoBom)
}

function Get-EmulatorSerials {
    param(
        [Parameter(Mandatory = $true)]
        [string]$AdbPath
    )

    $output = Invoke-NativeAllowStderr { & $AdbPath devices 2>&1 }
    $serials = @()
    foreach ($line in $output) {
        if ($line -match '^(emulator-\d+)\s+(device|offline|unauthorized)$') {
            $serials += $Matches[1]
        }
    }
    return $serials
}

function Find-RunningAvdSerial {
    param(
        [Parameter(Mandatory = $true)]
        [string]$AdbPath,
        [Parameter(Mandatory = $true)]
        [string]$TargetAvdName
    )

    $serials = @(Get-EmulatorSerials -AdbPath $AdbPath)
    foreach ($serial in $serials) {
        $avdOut = Invoke-NativeAllowStderr { & $AdbPath -s $serial emu avd name 2>$null }
        if ($LASTEXITCODE -eq 0 -and $null -ne $avdOut) {
            $firstLine = ($avdOut | Select-Object -First 1)
            if ($null -ne $firstLine -and $firstLine.ToString().Trim() -eq $TargetAvdName) {
                return $serial
            }
        }
    }

    return $null
}

$repoRoot = Split-Path -Parent $PSScriptRoot
$sdkRoot = Resolve-SdkRoot
$env:ANDROID_SDK_ROOT = $sdkRoot
$env:ANDROID_HOME = $sdkRoot

$sdkManagerPath = Find-CmdlineTool -SdkRoot $sdkRoot -ToolFileName 'sdkmanager.bat'
$avdManagerPath = Find-CmdlineTool -SdkRoot $sdkRoot -ToolFileName 'avdmanager.bat'

$emulatorCandidate = Join-Path $sdkRoot 'emulator\emulator.exe'
$emulatorPath = if (Test-Path -LiteralPath $emulatorCandidate) { $emulatorCandidate } else { $null }

$adbCandidate = Join-Path $sdkRoot 'platform-tools\adb.exe'
$adbPath = if (Test-Path -LiteralPath $adbCandidate) { $adbCandidate } else { $null }
if ($null -eq $adbPath) {
    $adbCmd = Get-Command -Name 'adb.exe' -ErrorAction SilentlyContinue
    if ($null -ne $adbCmd -and -not [string]::IsNullOrWhiteSpace($adbCmd.Source)) {
        $adbPath = $adbCmd.Source
    }
}

$systemImagePkg = Find-SystemImagePackage -SdkRoot $sdkRoot

Write-Host ''
Write-Host '=== OnyxDrive PC Android Emulator (MyLink 3 8") ===' -ForegroundColor Cyan
Write-Host "SDK Root     : $sdkRoot"
Write-Host "AVD          : $AvdName"
Write-Host "sdkmanager   : $(if ($sdkManagerPath) { $sdkManagerPath } else { '[AUSENTE]' })"
Write-Host "avdmanager   : $(if ($avdManagerPath) { $avdManagerPath } else { '[AUSENTE]' })"
Write-Host "emulator.exe : $(if ($emulatorPath) { $emulatorPath } else { '[AUSENTE]' })"
Write-Host "adb.exe      : $(if ($adbPath) { $adbPath } else { '[AUSENTE]' })"
Write-Host "System Image : $(if ($systemImagePkg) { $systemImagePkg } else { '[AUSENTE]' })"
Write-Host ''

if ($null -eq $adbPath) {
    Write-Host 'ERRO: adb.exe nao encontrado em platform-tools ou no PATH.' -ForegroundColor Red
    Write-Host "Instale platform-tools no Android SDK ($sdkRoot) antes de continuar." -ForegroundColor Yellow
    exit 1
}

# 1. Verificar emulator.exe e system-image Google APIs (x86_64/arm64)
$missingComponents = @()
if ($null -eq $emulatorPath) {
    $missingComponents += 'emulator.exe'
}
if ($null -eq $systemImagePkg) {
    $missingComponents += 'system-images (Google APIs x86_64 ou arm64)'
}

if ($missingComponents.Count -gt 0) {
    if ($InstallMissing) {
        if ($null -eq $sdkManagerPath) {
            Write-Host 'ERRO: sdkmanager.bat nao encontrado no Android SDK. Nao e possivel instalar os componentes ausentes.' -ForegroundColor Red
            exit 1
        }

        Add-JavaHomeToPath
        Write-Host "Componentes ausentes detectados: $($missingComponents -join ', ')." -ForegroundColor Yellow
        Write-Host 'Aceitando licencas do Android SDK via sdkmanager.bat ...' -ForegroundColor Cyan

        Invoke-NativeAllowStderr {
            1..40 | ForEach-Object { 'y' } | & $sdkManagerPath "--sdk_root=$sdkRoot" --licenses
        } | Out-Null

        Write-Host "Instalando 'emulator' e '$DefaultSystemImagePackage' ..." -ForegroundColor Cyan
        Invoke-NativeAllowStderr {
            & $sdkManagerPath "--sdk_root=$sdkRoot" 'emulator' $DefaultSystemImagePackage
        }
        if ($LASTEXITCODE -ne 0) {
            Write-Host "ERRO: sdkmanager.bat falhou com codigo $LASTEXITCODE." -ForegroundColor Red
            exit 1
        }

        $emulatorPath = if (Test-Path -LiteralPath $emulatorCandidate) { $emulatorCandidate } else { $null }
        $systemImagePkg = Find-SystemImagePackage -SdkRoot $sdkRoot

        if ($null -eq $emulatorPath -or $null -eq $systemImagePkg) {
            Write-Host 'ERRO: A instalacao terminou, mas emulator.exe ou a system-image ainda nao foram encontrados.' -ForegroundColor Red
            exit 1
        }

        Write-Host "Instalacao concluida: $systemImagePkg" -ForegroundColor Green
    }
    else {
        $sdkMgrDisplay = if ($sdkManagerPath) { $sdkManagerPath } else { Join-Path $sdkRoot 'cmdline-tools\latest\bin\sdkmanager.bat' }
        Write-Host "ERRO: Componentes obrigatorios ausentes no Android SDK: $($missingComponents -join ', ')." -ForegroundColor Red
        Write-Host ''
        Write-Host 'Para instalar manualmente, execute:' -ForegroundColor Yellow
        if (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
            Write-Host "  `$env:PATH = `"`$env:JAVA_HOME\bin;`$env:PATH`""
        }
        Write-Host "  & `"$sdkMgrDisplay`" `"emulator`" `"$DefaultSystemImagePackage`""
        Write-Host ''
        Write-Host 'Ou execute este script com a flag -InstallMissing para aceitar licencas e instalar automaticamente:' -ForegroundColor Yellow
        Write-Host "  .\scripts\run-pc-emulator.ps1 -InstallMissing"
        Write-Host ''
        exit 1
    }
}

# 2. Criar AVD caso nao exista e aplicar overrides MyLink 3 8" landscape
$avdHome = if (-not [string]::IsNullOrWhiteSpace($env:ANDROID_AVD_HOME)) {
    $env:ANDROID_AVD_HOME
} else {
    Join-Path $env:USERPROFILE '.android\avd'
}

$avdDir = Join-Path $avdHome "$AvdName.avd"
$avdIni = Join-Path $avdHome "$AvdName.ini"

if (-not ((Test-Path -LiteralPath $avdDir) -and (Test-Path -LiteralPath $avdIni))) {
    if ($null -eq $avdManagerPath) {
        Write-Host 'ERRO: avdmanager.bat nao encontrado no Android SDK para criar o AVD.' -ForegroundColor Red
        exit 1
    }

    Add-JavaHomeToPath
    Write-Host "Criando AVD '$AvdName' com '$systemImagePkg' ..." -ForegroundColor Cyan
    Invoke-NativeAllowStderr {
        'no' | & $avdManagerPath create avd -n $AvdName -k $systemImagePkg --force
    }
    if ($LASTEXITCODE -ne 0) {
        Write-Host "ERRO: avdmanager.bat falhou ao criar o AVD '$AvdName' (codigo $LASTEXITCODE)." -ForegroundColor Red
        exit 1
    }

    $configIniPath = Join-Path $avdDir 'config.ini'
    $myLinkOverrides = [ordered]@{
        'hw.lcd.width'          = '1280'
        'hw.lcd.height'         = '720'
        'hw.lcd.density'        = '145'
        'hw.initialOrientation' = 'landscape'
        'hw.keyboard'           = 'yes'
        'hw.gpu.enabled'        = 'yes'
        'hw.gpu.mode'           = 'auto'
        'hw.ramSize'            = '4096'
    }

    Write-Host "Aplicando perfil MyLink 3 8`" landscape em $configIniPath ..." -ForegroundColor Cyan
    Set-AvdConfigOverrides -ConfigIniPath $configIniPath -Overrides $myLinkOverrides
    Write-Host "AVD '$AvdName' criado e configurado." -ForegroundColor Green
}
else {
    Write-Host "AVD '$AvdName' ja existe em $avdDir." -ForegroundColor Green
}

# 3. Iniciar emulador e aguardar boot completo
$targetSerial = Find-RunningAvdSerial -AdbPath $adbPath -TargetAvdName $AvdName

if ($null -ne $targetSerial -and $WipeData) {
    Write-Host "AVD '$AvdName' ja esta em execucao ($targetSerial). Encerrando para reiniciar com -wipe-data ..." -ForegroundColor Yellow
    Invoke-NativeAllowStderr { & $adbPath -s $targetSerial emu kill 2>$null } | Out-Null
    $killDeadline = (Get-Date).AddSeconds(30)
    while ((Get-Date) -lt $killDeadline) {
        Start-Sleep -Seconds 1
        if ($null -eq (Find-RunningAvdSerial -AdbPath $adbPath -TargetAvdName $AvdName)) {
            break
        }
    }
    $targetSerial = $null
}

$emulatorProc = $null
if ($null -eq $targetSerial) {
    $existingSerials = @(Get-EmulatorSerials -AdbPath $adbPath)
    $emuArgs = @('-avd', $AvdName, '-gpu', 'auto', '-no-boot-anim')
    if ($WipeData) {
        $emuArgs += '-wipe-data'
    }

    Write-Host "Iniciando emulador: $emulatorPath $($emuArgs -join ' ')" -ForegroundColor Cyan
    $emulatorProc = Start-Process -FilePath $emulatorPath -ArgumentList $emuArgs -PassThru

    Write-Host 'Aguardando ADB detectar o emulador (adb wait-for-device) ...' -ForegroundColor Cyan
    $detectDeadline = (Get-Date).AddSeconds(120)
    while ((Get-Date) -lt $detectDeadline) {
        if ($emulatorProc.HasExited) {
            Write-Host "ERRO: emulator.exe encerrou prematuramente com codigo $($emulatorProc.ExitCode)." -ForegroundColor Red
            exit 1
        }

        $matchedSerial = Find-RunningAvdSerial -AdbPath $adbPath -TargetAvdName $AvdName
        if ($null -ne $matchedSerial) {
            $targetSerial = $matchedSerial
            break
        }

        $currentSerials = @(Get-EmulatorSerials -AdbPath $adbPath)
        $newSerial = $currentSerials | Where-Object { $existingSerials -notcontains $_ } | Select-Object -First 1
        if ($null -ne $newSerial) {
            $targetSerial = $newSerial
            break
        }

        Start-Sleep -Seconds 2
    }

    if ($null -eq $targetSerial) {
        Invoke-NativeAllowStderr { & $adbPath -e wait-for-device }
        $targetSerial = Find-RunningAvdSerial -AdbPath $adbPath -TargetAvdName $AvdName
        if ($null -eq $targetSerial) {
            $targetSerial = Get-EmulatorSerials -AdbPath $adbPath | Select-Object -First 1
        }
    }
    else {
        Invoke-NativeAllowStderr { & $adbPath -s $targetSerial wait-for-device }
    }

    if ($null -eq $targetSerial) {
        Write-Host 'ERRO: Nao foi possivel identificar o serial ADB do emulador iniciado.' -ForegroundColor Red
        exit 1
    }

    Write-Host "Emulador conectado em $targetSerial. Aguardando sys.boot_completed == 1 ..." -ForegroundColor Cyan
    $bootDeadline = (Get-Date).AddSeconds(180)
    $bootCompleted = $false
    while ((Get-Date) -lt $bootDeadline) {
        if ($null -ne $emulatorProc -and $emulatorProc.HasExited) {
            Write-Host "ERRO: emulator.exe encerrou durante o boot com codigo $($emulatorProc.ExitCode)." -ForegroundColor Red
            exit 1
        }

        $bootProp = Invoke-NativeAllowStderr { & $adbPath -s $targetSerial shell getprop sys.boot_completed 2>$null }
        if ($null -ne $bootProp -and $bootProp.ToString().Trim() -eq '1') {
            $bootCompleted = $true
            break
        }

        Start-Sleep -Seconds 2
    }

    if (-not $bootCompleted) {
        Write-Host "ERRO: Tempo esgotado aguardando boot completo do emulador ($targetSerial)." -ForegroundColor Red
        exit 1
    }

    Write-Host "Boot do emulador concluido ($targetSerial)." -ForegroundColor Green
}
else {
    Write-Host "AVD '$AvdName' ja esta ativo em $targetSerial." -ForegroundColor Green
    Invoke-NativeAllowStderr { & $adbPath -s $targetSerial wait-for-device }
}

# 4. Instalar APK debug (salvo -SkipInstall)
if (-not $SkipInstall) {
    $apkPath = Join-Path $repoRoot 'app\build\outputs\apk\debug\app-debug.apk'
    if (-not (Test-Path -LiteralPath $apkPath)) {
        Write-Host "ERRO: APK debug nao encontrado em: $apkPath" -ForegroundColor Red
        Write-Host 'Compile o APK antes com: .\gradlew.bat :app:assembleDebug (ou use -SkipInstall).' -ForegroundColor Yellow
        exit 1
    }

    Write-Host "Instalando $apkPath em $targetSerial ..." -ForegroundColor Cyan
    Invoke-NativeAllowStderr { & $adbPath -s $targetSerial install -r -g $apkPath }
    if ($LASTEXITCODE -ne 0) {
        Write-Host "ERRO: adb install falhou com codigo $LASTEXITCODE." -ForegroundColor Red
        exit 1
    }
    Write-Host 'APK instalado com sucesso.' -ForegroundColor Green
}
else {
    Write-Host 'Instalacao do APK ignorada (-SkipInstall).' -ForegroundColor Yellow
}

# 5. Abrir Activity no emulador
if ($LaunchMain) {
    Write-Host "Iniciando MainActivity em $targetSerial ..." -ForegroundColor Cyan
    Invoke-NativeAllowStderr {
        & $adbPath -s $targetSerial shell am start -n 'com.onyxdrive.app/.MainActivity'
    }
}
else {
    Write-Host "Iniciando CarHubActivity (standalone_preview=true) em $targetSerial ..." -ForegroundColor Cyan
    Invoke-NativeAllowStderr {
        & $adbPath -s $targetSerial shell am start -n 'com.onyxdrive.app/com.onyxdrive.carhub.CarHubActivity' --ez standalone_preview true
    }
}

if ($LASTEXITCODE -ne 0) {
    Write-Host "ERRO: Falha ao iniciar a Activity via adb shell am start (codigo $LASTEXITCODE)." -ForegroundColor Red
    exit 1
}

Write-Host ''
Write-Host "Pronto! OnyxDrive iniciado no emulador '$AvdName' ($targetSerial)." -ForegroundColor Green
