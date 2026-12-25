<#
.SYNOPSIS
    Cross-compiles rust/onyx-proxy for Android ABIs (arm64-v8a mandatory, x86_64 optional),
    copies libonyx_proxy.so into proxy-core/src/main/jniLibs/<abi>/, and strictly verifies
    16 KB (0x4000) ELF LOAD segment alignment using NDK llvm-readelf.
#>
[CmdletBinding()]
param(
    [string]$NdkPath = "",
    [switch]$SkipX86_64
)

$ErrorActionPreference = "Stop"

$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..")
$RustCrateDir = Join-Path $RepoRoot "rust\onyx-proxy"
$ManifestPath = Join-Path $RustCrateDir "Cargo.toml"

function Resolve-NdkToolchainBin {
    param([string]$RequestedNdk)

    $candidates = @()
    if (-not [string]::IsNullOrWhiteSpace($RequestedNdk)) {
        $candidates += $RequestedNdk
    }
    if (-not [string]::IsNullOrWhiteSpace($env:ANDROID_NDK_HOME)) {
        $candidates += $env:ANDROID_NDK_HOME
    }
    $preferredNdk = Join-Path $env:LOCALAPPDATA "Android\Sdk\ndk\27.2.12479018"
    $candidates += $preferredNdk

    $ndkRootDir = Join-Path $env:LOCALAPPDATA "Android\Sdk\ndk"
    if (Test-Path $ndkRootDir) {
        Get-ChildItem -Path $ndkRootDir -Directory | Sort-Object Name -Descending | ForEach-Object {
            $candidates += $_.FullName
        }
    }

    foreach ($ndk in ($candidates | Select-Object -Unique)) {
        if ([string]::IsNullOrWhiteSpace($ndk)) { continue }
        $bin = Join-Path $ndk "toolchains\llvm\prebuilt\windows-x86_64\bin"
        $clang = Join-Path $bin "aarch64-linux-android28-clang.cmd"
        if (Test-Path $clang) {
            return $bin
        }
    }

    throw "Android NDK with aarch64-linux-android28-clang.cmd not found. Pass -NdkPath or install NDK 27.2.12479018."
}

function Assert-Elf16KbAligned {
    param(
        [string]$ReadElfExe,
        [string]$SoPath
    )

    if (-not (Test-Path $ReadElfExe)) {
        throw "llvm-readelf.exe not found at $ReadElfExe"
    }
    if (-not (Test-Path $SoPath)) {
        throw "Shared library not found for alignment check: $SoPath"
    }

    $output = & $ReadElfExe -l $SoPath 2>&1
    if ($LASTEXITCODE -ne 0) {
        throw "llvm-readelf -l failed for $SoPath (exit $LASTEXITCODE):`n$($output -join "`n")"
    }

    $loadLines = @($output | Where-Object { $_ -match '^\s*LOAD\s+' })
    if ($loadLines.Count -eq 0) {
        throw "No LOAD program headers found in $SoPath"
    }

    $badLoads = @()
    foreach ($line in $loadLines) {
        if ($line -match '(0x[0-9a-fA-F]+)\s*$') {
            $alignHex = $Matches[1].ToLowerInvariant()
            $alignVal = [Convert]::ToInt64($alignHex, 16)
            if ($alignVal -ne 0x4000) {
                $badLoads += "  $line (Align=$alignHex, expected 0x4000)"
            }
        } else {
            $badLoads += "  $line (could not parse Align)"
        }
    }

    if ($badLoads.Count -gt 0) {
        throw "16 KB alignment check FAILED for $SoPath! Non-0x4000 LOAD segments:`n$($badLoads -join "`n")"
    }

    Write-Host "[onyx-proxy] 16 KB alignment VERIFIED ($($loadLines.Count) LOAD segments @ 0x4000): $SoPath" -ForegroundColor Green
}

$ToolchainBin = Resolve-NdkToolchainBin -RequestedNdk $NdkPath
$LlvmAr = Join-Path $ToolchainBin "llvm-ar.exe"
$LlvmReadElf = Join-Path $ToolchainBin "llvm-readelf.exe"

Write-Host "[onyx-proxy] Using NDK toolchain: $ToolchainBin" -ForegroundColor Cyan

$InstalledTargets = @(& rustup target list --installed)
if ($LASTEXITCODE -ne 0) {
    throw "rustup target list --installed failed with exit code $LASTEXITCODE"
}

$BuildMatrix = @(
    @{
        Triple   = "aarch64-linux-android"
        Abi      = "arm64-v8a"
        Clang    = Join-Path $ToolchainBin "aarch64-linux-android28-clang.cmd"
        EnvKey   = "AARCH64_LINUX_ANDROID"
        CcKey    = "aarch64_linux_android"
        Required = $true
    }
)

if (-not $SkipX86_64) {
    if ($InstalledTargets -contains "x86_64-linux-android") {
        $BuildMatrix += @{
            Triple   = "x86_64-linux-android"
            Abi      = "x86_64"
            Clang    = Join-Path $ToolchainBin "x86_64-linux-android28-clang.cmd"
            EnvKey   = "X86_64_LINUX_ANDROID"
            CcKey    = "x86_64_linux_android"
            Required = $false
        }
    } else {
        Write-Host "[onyx-proxy] Skipping x86_64-linux-android (target not installed in rustup; run 'rustup target add x86_64-linux-android')." -ForegroundColor Yellow
    }
} else {
    Write-Host "[onyx-proxy] Skipping x86_64-linux-android (-SkipX86_64 set)." -ForegroundColor Yellow
}

Push-Location $RustCrateDir
try {
    foreach ($entry in $BuildMatrix) {
        $triple = $entry.Triple
        $abi = $entry.Abi
        $clangCmd = $entry.Clang

        if (-not (Test-Path $clangCmd)) {
            throw "Expected NDK clang wrapper not found at $clangCmd"
        }

        Write-Host "[onyx-proxy] Linker/CC ($triple): $clangCmd" -ForegroundColor Cyan

        Set-Item -Path "Env:CARGO_TARGET_$($entry.EnvKey)_LINKER" -Value $clangCmd
        Set-Item -Path "Env:CC_$($entry.CcKey)" -Value $clangCmd
        if (Test-Path $LlvmAr) {
            Set-Item -Path "Env:AR_$($entry.CcKey)" -Value $LlvmAr
        }

        Write-Host "[onyx-proxy] Building $ManifestPath for $triple (--release)..." -ForegroundColor Cyan
        & cargo build --manifest-path $ManifestPath --target $triple --release
        if ($LASTEXITCODE -ne 0) {
            throw "cargo build failed for $triple with exit code $LASTEXITCODE"
        }

        $targetLib = Join-Path $RustCrateDir "target\$triple\release\libonyx_proxy.so"
        if (-not (Test-Path $targetLib)) {
            throw "Expected compiled shared library not found at $targetLib"
        }

        Assert-Elf16KbAligned -ReadElfExe $LlvmReadElf -SoPath $targetLib

        $outputDir = Join-Path $RepoRoot "proxy-core\src\main\jniLibs\$abi"
        $destLib = Join-Path $outputDir "libonyx_proxy.so"
        New-Item -ItemType Directory -Path $outputDir -Force | Out-Null
        Copy-Item -Path $targetLib -Destination $destLib -Force

        Assert-Elf16KbAligned -ReadElfExe $LlvmReadElf -SoPath $destLib

        $sizeKB = [math]::Round((Get-Item $destLib).Length / 1KB, 1)
        Write-Host "[onyx-proxy] SUCCESS: Copied $destLib ($sizeKB KB)" -ForegroundColor Green
    }
}
finally {
    Pop-Location
}
