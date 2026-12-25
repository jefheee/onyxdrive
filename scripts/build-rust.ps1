<#
.SYNOPSIS
    Cross-compiles rust/onyx-proxy for Android arm64-v8a (aarch64-linux-android)
    and copies libonyx_proxy.so into proxy-core/src/main/jniLibs/arm64-v8a/.
#>
[CmdletBinding()]
param(
    [string]$NdkPath = ""
)

$ErrorActionPreference = "Stop"

$RepoRoot = Resolve-Path (Join-Path $PSScriptRoot "..")
$ManifestPath = Join-Path $RepoRoot "rust\onyx-proxy\Cargo.toml"
$TargetTriple = "aarch64-linux-android"
$OutputDir = Join-Path $RepoRoot "proxy-core\src\main\jniLibs\arm64-v8a"
$TargetLib = Join-Path $RepoRoot "rust\onyx-proxy\target\$TargetTriple\release\libonyx_proxy.so"
$DestLib = Join-Path $OutputDir "libonyx_proxy.so"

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

$ToolchainBin = Resolve-NdkToolchainBin -RequestedNdk $NdkPath
$ClangCmd = Join-Path $ToolchainBin "aarch64-linux-android28-clang.cmd"
$LlvmAr = Join-Path $ToolchainBin "llvm-ar.exe"

Write-Host "[onyx-proxy] Using NDK toolchain: $ToolchainBin" -ForegroundColor Cyan
Write-Host "[onyx-proxy] Linker/CC: $ClangCmd" -ForegroundColor Cyan

$env:CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER = $ClangCmd
$env:CC_aarch64_linux_android = $ClangCmd
if (Test-Path $LlvmAr) {
    $env:AR_aarch64_linux_android = $LlvmAr
}

Write-Host "[onyx-proxy] Building $ManifestPath for $TargetTriple (--release)..." -ForegroundColor Cyan
& cargo build --manifest-path $ManifestPath --target $TargetTriple --release
if ($LASTEXITCODE -ne 0) {
    throw "cargo build failed with exit code $LASTEXITCODE"
}

if (-not (Test-Path $TargetLib)) {
    throw "Expected compiled shared library not found at $TargetLib"
}

New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
Copy-Item -Path $TargetLib -Destination $DestLib -Force

$SizeKB = [math]::Round((Get-Item $DestLib).Length / 1KB, 1)
Write-Host "[onyx-proxy] SUCCESS: Copied $DestLib ($SizeKB KB)" -ForegroundColor Green
