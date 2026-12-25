<#
.SYNOPSIS
    1-command ADB setup, incremental build, install, permissions, and launcher for OnyxDrive.

.DESCRIPTION
    PowerShell 5.1 compatible end-to-end provisioning script for Samsung Galaxy (One UI)
    and Android 15-17 phones connected via USB:
      - Auto-detects adb.exe, sdkmanager.bat, desktop-head-unit.exe, and python
      - Installs Google Desktop Head Unit ("extras;google;auto") if missing
      - Performs incremental build of libonyx_proxy.so (Rust arm64-v8a) and app-debug.apk (JDK 21)
      - Verifies connected/authorized ADB device with clear Portuguese troubleshooting
      - Installs APK (-r -g), grants runtime permissions, sets appops, battery whitelist,
        NotificationListenerService, and safely appends AccessibilityService
      - Configures adb reverse, prints a colored diagnostic report, and launches Preview or DHU

.PARAMETER Profile
    MyLink 3 DHU display profile: '720p60' (default, 1280x720@60fps) or '480p' (800x480@60fps).

.PARAMETER Port
    TCP port for adb reverse and OnyxDrive DHU Test Session (default: 5000).

.PARAMETER LaunchPreview
    Launch CarHubActivity directly in Standalone 8" Landscape Preview mode on the phone.

.PARAMETER LaunchDhu
    Explicitly launch MainActivity on the phone and start scripts/run-mylink-sim.ps1 (default behavior when neither -LaunchPreview nor -NoLaunch is set).

.PARAMETER NoLaunch
    Complete build, install, permissions, and diagnostics without launching any activity or DHU.

.PARAMETER SkipBuild
    Skip Rust and Gradle incremental build checks and use the existing APK.
#>
[CmdletBinding()]
param(
    [ValidateSet('720p60', '480p')]
    [string]$Profile = '720p60',

    [ValidateRange(1024, 65535)]
    [int]$Port = 5000,

    [switch]$LaunchPreview,
    [switch]$LaunchDhu,
    [switch]$NoLaunch,
    [switch]$SkipBuild
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$PackageName = 'com.onyxdrive.app'
$MainActivityComponent = "$PackageName/.MainActivity"
$CarHubActivityComponent = "$PackageName/com.onyxdrive.carhub.CarHubActivity"
$NotificationListenerComponent = "$PackageName/com.onyxdrive.carhub.SystemMediaListenerService"
$AccessibilityComponent = "$PackageName/com.onyxdrive.proxy.AaStarterAccessibilityService"

$RepoRoot = Split-Path -Parent $PSScriptRoot
$RustBuildScript = Join-Path $RepoRoot 'scripts\build-rust.ps1'
$SimScript = Join-Path $RepoRoot 'scripts\run-mylink-sim.ps1'
$GradleWrapper = Join-Path $RepoRoot 'gradlew.bat'
$NativeSoPath = Join-Path $RepoRoot 'proxy-core\src\main\jniLibs\arm64-v8a\libonyx_proxy.so'
$ApkPath = Join-Path $RepoRoot 'app\build\outputs\apk\debug\app-debug.apk'

function Write-Step {
    param([string]$Message)
    Write-Host ''
    Write-Host "==> $Message" -ForegroundColor Cyan
}

function Write-Ok {
    param([string]$Message)
    Write-Host "  [OK] $Message" -ForegroundColor Green
}

function Write-Warn {
    param([string]$Message)
    Write-Host "  [AVISO] $Message" -ForegroundColor Yellow
}

function Write-Fail {
    param([string]$Message)
    Write-Host "  [ERRO] $Message" -ForegroundColor Red
}

function Resolve-ToolPath {
    param(
        [Parameter(Mandatory = $true)]
        [string]$CommandName,
        [Parameter(Mandatory = $false)]
        [AllowEmptyCollection()]
        [string[]]$FallbackPaths = @()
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

function Get-SdkRootCandidates {
    $roots = @()
    if (-not [string]::IsNullOrWhiteSpace($env:ANDROID_HOME)) {
        $roots += $env:ANDROID_HOME
    }
    if (-not [string]::IsNullOrWhiteSpace($env:ANDROID_SDK_ROOT)) {
        $roots += $env:ANDROID_SDK_ROOT
    }
    if (-not [string]::IsNullOrWhiteSpace($env:LOCALAPPDATA)) {
        $roots += (Join-Path $env:LOCALAPPDATA 'Android\Sdk')
    }
    return @($roots | Select-Object -Unique)
}

function Resolve-Jdk21Home {
    $candidates = @()
    if (-not [string]::IsNullOrWhiteSpace($env:JAVA_HOME)) {
        $candidates += $env:JAVA_HOME
    }

    $searchRoots = @(
        'C:\Program Files\Eclipse Adoptium',
        'C:\Program Files\Java',
        'C:\Program Files\Microsoft',
        'C:\Program Files\Android\Android Studio'
    )

    foreach ($root in $searchRoots) {
        if (Test-Path -LiteralPath $root) {
            Get-ChildItem -LiteralPath $root -Directory -ErrorAction SilentlyContinue |
                Where-Object { $_.Name -match '21|jbr' } |
                Sort-Object Name -Descending |
                ForEach-Object { $candidates += $_.FullName }
        }
    }

    foreach ($homeDir in ($candidates | Select-Object -Unique)) {
        $javaExe = Join-Path $homeDir 'bin\java.exe'
        if (Test-Path -LiteralPath $javaExe) {
            $verOut = & $javaExe -version 2>&1
            $verText = ($verOut -join ' ')
            if ($verText -match '"21\.') {
                return $homeDir
            }
        }
    }

    return $null
}

function Test-InputsNewerThanTarget {
    param(
        [Parameter(Mandatory = $true)]
        [string]$TargetFile,
        [Parameter(Mandatory = $true)]
        [string[]]$SourceDirectories,
        [Parameter(Mandatory = $true)]
        [string[]]$IncludePatterns
    )

    if (-not (Test-Path -LiteralPath $TargetFile)) {
        return $true
    }

    $targetTime = (Get-Item -LiteralPath $TargetFile).LastWriteTimeUtc

    foreach ($dir in $SourceDirectories) {
        if (-not (Test-Path -LiteralPath $dir)) {
            continue
        }
        $newer = Get-ChildItem -Path $dir -Recurse -File -Include $IncludePatterns -ErrorAction SilentlyContinue |
            Where-Object {
                $_.FullName -notmatch '\\(build|target|\.gradle|\.kotlin)\\' -and
                $_.LastWriteTimeUtc -gt $targetTime
            } |
            Select-Object -First 1
        if ($null -ne $newer) {
            return $true
        }
    }

    return $false
}

function Format-OneUiVersion {
    param([string]$RawValue)

    if ([string]::IsNullOrWhiteSpace($RawValue)) {
        return 'N/A (nao-Samsung ou indisponivel)'
    }

    $trimmed = $RawValue.Trim()
    $numeric = 0
    if ([int]::TryParse($trimmed, [ref]$numeric) -and $numeric -ge 10000) {
        $major = [math]::Floor($numeric / 10000)
        $minor = [math]::Floor(($numeric % 10000) / 100)
        $patch = $numeric % 100
        if ($patch -gt 0) {
            return "$major.$minor.$patch ($trimmed)"
        }
        return "$major.$minor ($trimmed)"
    }

    return $trimmed
}

function Invoke-AdbQuiet {
    param(
        [Parameter(Mandatory = $true)]
        [string]$AdbExe,
        [Parameter(Mandatory = $true)]
        [string[]]$Arguments
    )

    $prevPref = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $output = & $AdbExe @Arguments 2>&1
        $exitCode = $LASTEXITCODE
    }
    finally {
        $ErrorActionPreference = $prevPref
    }

    return [pscustomobject]@{
        ExitCode = $exitCode
        Output   = @($output | ForEach-Object { $_.ToString() })
    }
}

Write-Host ''
Write-Host '============================================================' -ForegroundColor Cyan
Write-Host '  OnyxDrive - Setup Automatico ADB (One UI / MyLink 3)      ' -ForegroundColor Cyan
Write-Host '============================================================' -ForegroundColor Cyan

# ---------------------------------------------------------------------------
# 1. Auto-detect tools (adb, sdkmanager, desktop-head-unit, python)
# ---------------------------------------------------------------------------
Write-Step 'Detectando ferramentas (adb, sdkmanager, DHU, python)'

$sdkRoots = Get-SdkRootCandidates
$adbFallbacks = @()
$sdkManagerFallbacks = @()
$dhuFallbacks = @()

foreach ($sdkRoot in $sdkRoots) {
    $adbFallbacks += (Join-Path $sdkRoot 'platform-tools\adb.exe')
    $dhuFallbacks += (Join-Path $sdkRoot 'extras\google\auto\desktop-head-unit.exe')
    $sdkManagerFallbacks += (Join-Path $sdkRoot 'cmdline-tools\latest\bin\sdkmanager.bat')
    $cmdlineDir = Join-Path $sdkRoot 'cmdline-tools'
    if (Test-Path -LiteralPath $cmdlineDir) {
        Get-ChildItem -LiteralPath $cmdlineDir -Directory -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending |
            ForEach-Object {
                $sdkManagerFallbacks += (Join-Path $_.FullName 'bin\sdkmanager.bat')
            }
    }
    $sdkManagerFallbacks += (Join-Path $sdkRoot 'tools\bin\sdkmanager.bat')
}

$adbPath = Resolve-ToolPath -CommandName 'adb' -FallbackPaths $adbFallbacks
if ($null -eq $adbPath) {
    Write-Fail 'adb.exe nao encontrado no PATH nem no Android SDK (platform-tools).'
    throw 'Instale Android SDK Platform-Tools ou adicione adb.exe ao PATH.'
}
Write-Ok "ADB        : $adbPath"

$sdkManagerPath = Resolve-ToolPath -CommandName 'sdkmanager' -FallbackPaths $sdkManagerFallbacks
if ($null -ne $sdkManagerPath) {
    Write-Ok "sdkmanager : $sdkManagerPath"
} else {
    Write-Warn 'sdkmanager.bat nao encontrado (necessario apenas se o DHU precisar ser instalado).'
}

$dhuPath = Resolve-ToolPath -CommandName 'desktop-head-unit' -FallbackPaths $dhuFallbacks
if ($null -eq $dhuPath -and -not $LaunchPreview -and -not $NoLaunch) {
    if ($null -ne $sdkManagerPath) {
        Write-Warn 'desktop-head-unit.exe nao encontrado. Instalando "extras;google;auto" via sdkmanager...'
        $yesStream = 1..25 | ForEach-Object { 'y' }
        $prevPref = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            $yesStream | & $sdkManagerPath --licenses | Out-Null
            $yesStream | & $sdkManagerPath 'extras;google;auto'
        }
        finally {
            $ErrorActionPreference = $prevPref
        }
        $dhuPath = Resolve-ToolPath -CommandName 'desktop-head-unit' -FallbackPaths $dhuFallbacks
    }
}

if ($null -ne $dhuPath) {
    Write-Ok "DHU        : $dhuPath"
} else {
    Write-Warn 'desktop-head-unit.exe nao encontrado (simulador PC indisponivel sem "extras;google;auto").'
}

$pythonPath = Resolve-ToolPath -CommandName 'python' -FallbackPaths @()
if ($null -ne $pythonPath) {
    Write-Ok "Python     : $pythonPath"
} else {
    Write-Warn 'python.exe nao encontrado no PATH (necessario apenas para o simulador DHU).'
}

# ---------------------------------------------------------------------------
# 2. Incremental build check (Rust arm64-v8a + Gradle Debug APK)
# ---------------------------------------------------------------------------
if (-not $SkipBuild) {
    Write-Step 'Verificando build incremental (Rust arm64-v8a + Debug APK)'

    $needsRustBuild = Test-InputsNewerThanTarget `
        -TargetFile $NativeSoPath `
        -SourceDirectories @(Join-Path $RepoRoot 'rust\onyx-proxy') `
        -IncludePatterns @('*.rs', 'Cargo.toml', 'Cargo.lock')

    if ($needsRustBuild) {
        Write-Host '  Compilando biblioteca nativa Rust (libonyx_proxy.so)...' -ForegroundColor Yellow
        & powershell -ExecutionPolicy Bypass -File $RustBuildScript
        if ($LASTEXITCODE -ne 0) {
            throw "Falha ao compilar Rust ($RustBuildScript, codigo $LASTEXITCODE)."
        }
        Write-Ok 'libonyx_proxy.so atualizado.'
    } else {
        Write-Ok 'libonyx_proxy.so ja esta atualizado (skip Rust build).'
    }

    $soNewerThanApk = $true
    if ((Test-Path -LiteralPath $ApkPath) -and (Test-Path -LiteralPath $NativeSoPath)) {
        $soNewerThanApk = (Get-Item -LiteralPath $NativeSoPath).LastWriteTimeUtc -gt (Get-Item -LiteralPath $ApkPath).LastWriteTimeUtc
    }

    $sourcesNewerThanApk = Test-InputsNewerThanTarget `
        -TargetFile $ApkPath `
        -SourceDirectories @(
            (Join-Path $RepoRoot 'app\src'),
            (Join-Path $RepoRoot 'proxy-core\src'),
            (Join-Path $RepoRoot 'car-hub\src'),
            (Join-Path $RepoRoot 'phone-companion\src'),
            (Join-Path $RepoRoot 'gradle')
        ) `
        -IncludePatterns @('*.kt', '*.java', '*.xml', '*.kts', '*.toml', '*.pem')

    if ($soNewerThanApk -or $sourcesNewerThanApk) {
        $jdk21Home = Resolve-Jdk21Home
        if ($null -ne $jdk21Home) {
            $env:JAVA_HOME = $jdk21Home
            $env:PATH = "$(Join-Path $jdk21Home 'bin');$env:PATH"
            Write-Ok "JDK 21     : $jdk21Home"
        } else {
            Write-Warn 'JDK 21 nao localizado automaticamente; usando JAVA_HOME/PATH atual.'
        }

        Write-Host '  Executando .\gradlew.bat assembleDebug ...' -ForegroundColor Yellow
        Push-Location $RepoRoot
        try {
            & $GradleWrapper 'assembleDebug'
            $gradleExit = $LASTEXITCODE
        }
        finally {
            Pop-Location
        }
        if ($gradleExit -ne 0) {
            throw "Falha no Gradle assembleDebug (codigo $gradleExit)."
        }
        Write-Ok "APK gerado: $ApkPath"
    } else {
        Write-Ok 'app-debug.apk ja esta atualizado (skip Gradle build).'
    }
} else {
    Write-Step 'Build ignorado (-SkipBuild)'
}

if (-not (Test-Path -LiteralPath $ApkPath)) {
    throw "APK nao encontrado em $ApkPath. Execute sem -SkipBuild para compilar."
}

# ---------------------------------------------------------------------------
# 3. Verify ADB device connection (with Portuguese guidance & optional wait)
# ---------------------------------------------------------------------------
Write-Step 'Verificando dispositivo Android conectado via USB (adb devices -l)'

$deviceReady = $false
$maxWaitSeconds = 20
$elapsed = 0

while (-not $deviceReady) {
    $devResult = Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('devices', '-l')
    if ($devResult.ExitCode -ne 0) {
        throw "Falha ao executar 'adb devices -l': $($devResult.Output -join ' ')"
    }

    $deviceLines = @($devResult.Output | Where-Object { $_ -match '^\S+\s+(device|unauthorized|offline)\b' })
    $authorizedLines = @($deviceLines | Where-Object { $_ -match '^\S+\s+device\b' })
    $unauthorizedLines = @($deviceLines | Where-Object { $_ -match '^\S+\s+unauthorized\b' })

    if ($authorizedLines.Count -gt 0) {
        $deviceReady = $true
        Write-Ok "Dispositivo autorizado detectado: $($authorizedLines[0])"
        break
    }

    if ($elapsed -eq 0) {
        if ($unauthorizedLines.Count -gt 0) {
            Write-Warn 'Dispositivo detectado, mas NAO AUTORIZADO (unauthorized).'
            Write-Host '  -> Desbloqueie o celular e toque em "Permitir" no aviso de Depuracao USB (RSA).' -ForegroundColor Yellow
            Write-Host '  -> Marque "Sempre permitir a partir deste computador" para nao pedir novamente.' -ForegroundColor Yellow
        } else {
            Write-Warn 'Nenhum dispositivo Android encontrado via USB.'
            Write-Host '  -> Conecte o cabo USB de dados (evite cabos apenas de carga).' -ForegroundColor Yellow
            Write-Host '  -> Ative: Configuracoes > Opcoes do desenvolvedor > Depuracao USB.' -ForegroundColor Yellow
            Write-Host '  -> Em Samsung One UI: desative Configuracoes > Seguranca e privacidade > Bloqueador automatico.' -ForegroundColor Yellow
        }
        Write-Host "  Aguardando ate ${maxWaitSeconds}s pela conexao/autorizacao..." -ForegroundColor Gray
    }

    if ($elapsed -ge $maxWaitSeconds) {
        Write-Fail 'Tempo esgotado aguardando dispositivo autorizado via ADB.'
        throw 'Conecte/autorize o dispositivo Android e execute .\scripts\setup-phone-adb.ps1 novamente.'
    }

    Start-Sleep -Seconds 2
    $elapsed += 2
}

# ---------------------------------------------------------------------------
# 4. Install APK (-r -g)
# ---------------------------------------------------------------------------
Write-Step "Instalando APK ($ApkPath)"
$installRes = Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('install', '-r', '-g', $ApkPath)
if ($installRes.ExitCode -ne 0) {
    Write-Fail "Falha ao instalar APK: $($installRes.Output -join ' ')"
    Write-Warn 'Dica Samsung One UI: desative o "Bloqueador automatico" e ative "Instalar via USB" se aplicavel.'
    throw "adb install falhou com codigo $($installRes.ExitCode)."
}
Write-Ok 'APK instalado com sucesso (-r -g).'

# ---------------------------------------------------------------------------
# 5. Grant runtime permissions (ignoring API-inapplicable gracefully)
# ---------------------------------------------------------------------------
Write-Step 'Concedendo permissoes de runtime (pm grant)'

$runtimePermissions = @(
    'android.permission.BLUETOOTH_CONNECT',
    'android.permission.BLUETOOTH_SCAN',
    'android.permission.NEARBY_WIFI_DEVICES',
    'android.permission.ACCESS_FINE_LOCATION',
    'android.permission.ACCESS_COARSE_LOCATION',
    'android.permission.RECORD_AUDIO',
    'android.permission.POST_NOTIFICATIONS'
)

foreach ($perm in $runtimePermissions) {
    $res = Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('shell', 'pm', 'grant', $PackageName, $perm)
    if ($res.ExitCode -eq 0) {
        Write-Ok $perm
    } else {
        Write-Warn "$perm (ignorado nesta versao do Android/API)"
    }
}

# ---------------------------------------------------------------------------
# 6. Configure AppOps (WRITE_SETTINGS, SYSTEM_ALERT_WINDOW, PROJECT_MEDIA)
# ---------------------------------------------------------------------------
Write-Step 'Configurando AppOps (WRITE_SETTINGS, SYSTEM_ALERT_WINDOW, PROJECT_MEDIA)'

$appOpsList = @('WRITE_SETTINGS', 'SYSTEM_ALERT_WINDOW', 'PROJECT_MEDIA')
foreach ($op in $appOpsList) {
    $res = Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('shell', 'appops', 'set', $PackageName, $op, 'allow')
    if ($res.ExitCode -eq 0) {
        Write-Ok "appops $op = allow"
    } else {
        Write-Warn "Nao foi possivel definir appops $op ($($res.Output -join ' '))"
    }
}

# ---------------------------------------------------------------------------
# 7. Battery whitelist (deviceidle)
# ---------------------------------------------------------------------------
Write-Step 'Adicionando OnyxDrive na whitelist de bateria (deviceidle)'
$idleRes = Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('shell', 'dumpsys', 'deviceidle', 'whitelist', "+$PackageName")
if ($idleRes.ExitCode -eq 0) {
    Write-Ok "Whitelist de bateria aplicada para $PackageName"
} else {
    Write-Warn "Aviso ao aplicar whitelist de bateria: $($idleRes.Output -join ' ')"
}

# ---------------------------------------------------------------------------
# 8. Enable NotificationListenerService
# ---------------------------------------------------------------------------
Write-Step 'Habilitando NotificationListenerService (SystemMediaListenerService)'
$notifRes = Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('shell', 'cmd', 'notification', 'allow_listener', $NotificationListenerComponent)
if ($notifRes.ExitCode -eq 0) {
    Write-Ok "Acesso a notificacoes ativado: $NotificationListenerComponent"
} else {
    Write-Warn "Falha ao ativar NotificationListener via ADB: $($notifRes.Output -join ' ')"
}

# ---------------------------------------------------------------------------
# 9. Enable AccessibilityService safely (preserving existing services)
# ---------------------------------------------------------------------------
Write-Step 'Habilitando AccessibilityService com preservacao dos servicos existentes'

$currentA11yRes = Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('shell', 'settings', 'get', 'secure', 'enabled_accessibility_services')
$rawExisting = ($currentA11yRes.Output -join '').Trim()

$existingServices = @()
if (-not [string]::IsNullOrWhiteSpace($rawExisting) -and $rawExisting -ne 'null') {
    $existingServices = @(
        $rawExisting.Split(':') |
            ForEach-Object { $_.Trim() } |
            Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
    )
}

$alreadyPresent = $false
foreach ($svc in $existingServices) {
    if ($svc -eq $AccessibilityComponent) {
        $alreadyPresent = $true
        break
    }
}

if ($alreadyPresent) {
    Write-Ok "Servico ja estava habilitado (preservados $($existingServices.Count) servicos)."
} else {
    $updatedServices = @($existingServices) + @($AccessibilityComponent)
    $combinedValue = $updatedServices -join ':'
    $putSvcRes = Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('shell', 'settings', 'put', 'secure', 'enabled_accessibility_services', $combinedValue)
    if ($putSvcRes.ExitCode -eq 0) {
        Write-Ok "Adicionado $AccessibilityComponent (total preservado: $($updatedServices.Count) servico(s))."
    } else {
        Write-Warn "Falha ao atualizar enabled_accessibility_services: $($putSvcRes.Output -join ' ')"
    }
}

$enableA11yRes = Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('shell', 'settings', 'put', 'secure', 'accessibility_enabled', '1')
if ($enableA11yRes.ExitCode -eq 0) {
    Write-Ok 'accessibility_enabled = 1'
} else {
    Write-Warn "Falha ao definir accessibility_enabled = 1: $($enableA11yRes.Output -join ' ')"
}

# ---------------------------------------------------------------------------
# 10. Configure adb reverse
# ---------------------------------------------------------------------------
Write-Step "Configurando adb reverse tcp:$Port tcp:$Port"
$revRes = Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('reverse', "tcp:$Port", "tcp:$Port")
if ($revRes.ExitCode -eq 0) {
    Write-Ok "Tunel reverso ativo: celular 127.0.0.1:$Port -> PC 127.0.0.1:$Port"
} else {
    Write-Warn "Falha em adb reverse tcp:$Port ($($revRes.Output -join ' '))"
}

# ---------------------------------------------------------------------------
# 11. Colored diagnostic report
# ---------------------------------------------------------------------------
Write-Step 'Relatorio de Diagnostico do Dispositivo'

$manufacturer = ((Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('shell', 'getprop', 'ro.product.manufacturer')).Output -join '').Trim()
$model = ((Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('shell', 'getprop', 'ro.product.model')).Output -join '').Trim()
$androidVer = ((Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('shell', 'getprop', 'ro.build.version.release')).Output -join '').Trim()
$sdkVer = ((Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('shell', 'getprop', 'ro.build.version.sdk')).Output -join '').Trim()
$oneUiRaw = ((Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('shell', 'getprop', 'ro.build.version.oneui')).Output -join '').Trim()
$oneUiFormatted = Format-OneUiVersion -RawValue $oneUiRaw

$dumpsysPkg = (Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('shell', 'dumpsys', 'package', $PackageName)).Output
$installerPkg = ''
$initiatingPkg = ''
foreach ($line in $dumpsysPkg) {
    if ([string]::IsNullOrWhiteSpace($installerPkg) -and $line -match 'installerPackageName=(\S+)') {
        $installerPkg = $Matches[1]
    }
    if ([string]::IsNullOrWhiteSpace($initiatingPkg) -and $line -match 'initiatingPackageName=(\S+)') {
        $initiatingPkg = $Matches[1]
    }
}
if ([string]::IsNullOrWhiteSpace($installerPkg)) { $installerPkg = 'null (ADB / sideload)' }
if ([string]::IsNullOrWhiteSpace($initiatingPkg)) { $initiatingPkg = 'null (ADB / sideload)' }

Write-Host ''
Write-Host '  +------------------------------------------------------------------+' -ForegroundColor Cyan
Write-Host '  |                 DIAGNOSTICO ONYXDRIVE (ADB)                      |' -ForegroundColor Cyan
Write-Host '  +------------------------------------------------------------------+' -ForegroundColor Cyan
Write-Host "  Modelo           : $manufacturer $model" -ForegroundColor White
Write-Host "  Android / API    : Android $androidVer (API $sdkVer)" -ForegroundColor White
Write-Host "  One UI           : $oneUiFormatted" -ForegroundColor White
Write-Host "  Installer Source : installer=$installerPkg | initiating=$initiatingPkg" -ForegroundColor White
Write-Host "  Perfil DHU/Porta : $Profile | tcp:$Port" -ForegroundColor White

if ($installerPkg -ne 'com.android.vending') {
    Write-Host ''
    Write-Host '  [LEMBRETE ANDROID AUTO]' -ForegroundColor Yellow
    Write-Host '  Origem de instalacao nao e Google Play (com.android.vending).' -ForegroundColor Yellow
    Write-Host '  1) No celular: Android Auto > Versao (toque 10x) > Configuracoes do desenvolvedor' -ForegroundColor Yellow
    Write-Host '     -> Ative "Fontes desconhecidas" e desative "Android Auto sem fio".' -ForegroundColor Yellow
    Write-Host '  2) Se o OnyxDrive nao aparecer no carro (Android 15/16/17), reinstale via' -ForegroundColor Yellow
    Write-Host '     KingInstaller (Modo Classico) para registrar origem com.android.vending.' -ForegroundColor Yellow
} else {
    Write-Host '  Origem AA        : Compativel (com.android.vending)' -ForegroundColor Green
}

Write-Host ''
Write-Host '  Comandos interativos no console do DHU:' -ForegroundColor Cyan
Write-Host '    day / night / daynight           -> Alterna sensor Dia / Noite' -ForegroundColor Gray
Write-Host '    driving_status 0 | 1 | 31        -> Parado | Sem video | Em movimento' -ForegroundColor Gray
Write-Host '    keycode search                   -> Botao de voz / Assistente no volante' -ForegroundColor Gray
Write-Host '    keycode next | prev | playpause  -> Controles de midia do volante' -ForegroundColor Gray
Write-Host '    keycode home | back              -> Navegacao da multimidia' -ForegroundColor Gray
Write-Host ''

# ---------------------------------------------------------------------------
# 12. Launch behavior
# ---------------------------------------------------------------------------
if ($LaunchPreview) {
    Write-Step 'Abrindo CarHubActivity em modo Preview 8" Landscape'
    $launchRes = Invoke-AdbQuiet -AdbExe $adbPath -Arguments @(
        'shell', 'am', 'start',
        '-n', $CarHubActivityComponent,
        '--ez', 'com.onyxdrive.carhub.EXTRA_STANDALONE_PREVIEW', 'true',
        '--ez', 'standalone_preview', 'true'
    )
    if ($launchRes.ExitCode -eq 0) {
        Write-Ok 'Preview 8" Landscape iniciado no celular.'
    } else {
        Write-Fail "Falha ao abrir Preview: $($launchRes.Output -join ' ')"
    }
} elseif ($NoLaunch) {
    Write-Step 'Setup concluido (-NoLaunch ativo)'
    Write-Ok 'Nenhuma Activity ou simulador DHU foi iniciado.'
} else {
    Write-Step 'Abrindo OnyxDrive Companion no celular e iniciando simulador MyLink 3 (DHU)'
    $mainRes = Invoke-AdbQuiet -AdbExe $adbPath -Arguments @('shell', 'am', 'start', '-n', $MainActivityComponent)
    if ($mainRes.ExitCode -eq 0) {
        Write-Ok 'MainActivity aberta no celular.'
    } else {
        Write-Warn "Nao foi possivel abrir MainActivity automaticamente: $($mainRes.Output -join ' ')"
    }

    if ($null -eq $dhuPath) {
        Write-Warn 'desktop-head-unit.exe nao esta instalado. Pulei a abertura do simulador DHU.'
        Write-Host '  Instale via Android Studio SDK Manager -> SDK Tools -> Android Auto Desktop Head Unit Emulator.' -ForegroundColor Yellow
    } elseif ($null -eq $pythonPath) {
        Write-Warn 'python.exe nao encontrado no PATH. Pulei a abertura do simulador DHU.'
    } else {
        Write-Host "  Iniciando $SimScript -Profile $Profile -Port $Port ..." -ForegroundColor Cyan
        & $SimScript -Profile $Profile -Port $Port
    }
}
