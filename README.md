# OnyxDrive

OnyxDrive is an Android Auto wireless proxy, 8-inch landscape Car Hub, and minimalist 3-tab phone companion tailored for **Chevrolet Onix Plus LTZ (MyLink 3)** head units and **Samsung Galaxy** phones (One UI / Android 15–17).

## Architecture

OnyxDrive is organized into **4 Gradle modules** plus **1 Rust native crate**:

| Component | Path | Responsibility |
| --- | --- | --- |
| **Rust Native Proxy** | `rust/onyx-proxy/` | Core Android Auto Protocol (AAP) dual-TLS 1.2 MITM proxy, H.264/video-in-motion & tap-restriction patching, DPI/resolution negotiation, Solar Night Mode fallback (J2000), 16 KB ELF page alignment, and JNI bridge (`libonyx_proxy.so` for `arm64-v8a` & `x86_64`). |
| **`:proxy-core`** | `proxy-core/` | Android foreground proxy service (`ProxyServiceController`), TLS cert extraction, Bluetooth/Wi-Fi wireless bootstrap (`myChevrolet`), `AaStarterAccessibilityService` (HUS Auto-Start + TouchInjector), `DataSaverPolicy` (4G/5G caps), `RotationLock`, `ScreenDimmer`, `SystemMediaListenerService`, and `ProxyPreferencesRepository`. |
| **`:car-hub`** | `car-hub/` | 8-inch landscape Chevrolet Onix Plus LTZ OEM Car Hub (`CarHubActivity`), Black Piano / Brushed Silver Day & Night theme, YouTube Hub with Voice Search & shared session cookies (`WebViewThemeSync` + `YouTubeLoginWebView`), Real BR/SC TV & Pluto TV (`TvWebHubScreen` + `IptvRepository`), Zero-Copy 60fps Phone Mirroring (`ScreenMirrorForegroundService` + `MirrorScreen`), WebView bookmarks (`BookmarkRepository`), and Standalone 8" Preview mode. |
| **`:phone-companion`** | `phone-companion/` | Minimalist 3-tab Jetpack Compose Material 3 companion (`Início`, `Mídia & TV`, `Ajustes`), Chevrolet Onix Plus LTZ OEM palette, compact health pill (`Tudo pronto para o Onix`), 1-tap YouTube login sync, 1-tap BR/SC TV catalog sync, 4G/5G Data Saver & Battery controls, collapsible Advanced accordion (DPI, Solar Night Mode, DHU, Samsung/KingInstaller diagnostics). |
| **`:app`** | `app/` | Application entry point (`OnyxDriveApp`, `MainActivity` with OEM Black Piano / Silver edge-to-edge bars), 16 KB page-size compliant APK packaging (`useLegacyPackaging = false`), Android Auto manifest metadata (`automotive_app_desc.xml`, `android:appCategory="game"`), runtime/FGS permissions, and network security config. |

Supporting tools & scripts:
- `scripts/run-pc-emulator.ps1` — Launches a local **Android Emulator configured as MyLink 3 8" landscape (`1280x720`, `145 dpi`)**, auto-installs missing SDK emulator/system images (`-InstallMissing`), installs `app-debug.apk`, and boots straight into the 8" Car Hub Preview (or Phone Companion via `-LaunchMain`).
- `scripts/setup-phone-adb.ps1` — 1-command Windows PowerShell 5.1 setup for physical phones: builds Rust + Debug APK incrementally, installs APK, grants permissions/AppOps/whitelist/NotificationListener/Accessibility safely, prints device diagnostics, and launches Preview or DHU.
- `scripts/run-mylink-sim.ps1` — End-to-end Windows launcher for the Google Desktop Head Unit (DHU) MyLink 3 simulator.
- `scripts/build-rust.ps1` — Cross-compiles `rust/onyx-proxy` to `arm64-v8a` and `x86_64` with 16 KB ELF alignment and copies `libonyx_proxy.so` into `proxy-core/src/main/jniLibs/`.
- `tools/dhu_relay.py` — Local TCP relay splicing phone `adb reverse` (`127.0.0.1:5000`) to Google Desktop Head Unit (`127.0.0.1:5277`).
- `tools/dhu_configs/` — Chevrolet MyLink 3 8" DHU profiles (`mylink3_8inch_720p60.ini` and `mylink3_8inch_480p.ini`).

---

## Phase 3 Highlights

- **16 KB Page Size Compliance (Android 15/16/17):** Native `libonyx_proxy.so` binaries are linked with 16 KB ELF page alignment (`max-page-size=16384`), packaged uncompressed (`jniLibs.useLegacyPackaging = false`), and built for both `arm64-v8a` (Galaxy S25 / A54) and `x86_64` (PC Android Emulator).
- **Chevrolet Onix Plus LTZ OEM UI:** Cohesive automotive aesthetic across both the 8" Car Hub and the minimalist 3-tab Phone Companion (`Início`, `Mídia & TV`, `Ajustes`) using Black Piano (`#07080A` / `#101318` / `#171B22`) in Night Mode, Brushed Silver (`#EEF1F5` / `#FFFFFF`) in Daylight Mode, Ice Blue (`#2196F3` / `#0284C7`) highlights, and subtle Chevy Gold (`#D4A017`) header accents.
- **Real BR / SC TV, Pluto TV & 1-Tap YouTube Login:** Curated Brazilian & Santa Catarina open TV lineup (NSC TV, NDTV, SCC SBT, TVBV, Record News SC, TV UFSC/Brasil, TV Cultura, CNN Brasil, Jovem Pan News, SBT News, CazéTV) plus 1-tap public BR catalog sync (`IptvRepository.syncPublicBrCatalog()`), Pluto TV, and 1-tap phone YouTube sign-in (`YouTubeLoginWebView`) sharing persistent `CookieManager` cookies and Day/Night WebView theme sync (`WebViewThemeSync`) with the car screen.
- **Battery & 4G/5G Mobile Data Saver:** Cellular-aware `DataSaverPolicy` caps streaming resolution/bitrate on 4G/5G (`Desligado / 720p / 480p`), disables video tracks in Audio-Only mode (`audioOnlyDisablesVideo`), and dims the phone's OLED screen during projection (`dimPhoneScreen`) to prevent overheating and burn-in.
- **Zero-Copy 60fps Phone Mirroring + TouchInjector + DRM Fallback:** `ScreenMirrorForegroundService` binds `MediaProjection` + `VirtualDisplay` directly to a hardware-accelerated `SurfaceView` with bidirectional touch forwarding (`AaStarterAccessibilityService`), automatic landscape lock (`RotationLock`), and a `FLAG_SECURE` DRM fallback banner with 1-tap Browser launch.
- **Solar Night Mode (Fallback):** Car headlight/auto-sensor night mode remains the default; when enabled in *Ajustes → Avançado* (`Modo Noite Solar (Fallback)`), the Rust proxy computes J2000 sunrise/sunset from GPS `LocationData`.

---

## Building from Source (Windows)

### Prerequisites
- **JDK 21** (`$env:JAVA_HOME` set and `$env:JAVA_HOME\bin` prepended to `PATH`)
- **Android SDK** (`platforms;android-35`, `build-tools;35.0.0`, `platform-tools`, `ndk;27.2.12479018`, `extras;google;auto`)
- **Rust** stable toolchain with Android targets:
  ```powershell
  rustup target add aarch64-linux-android x86_64-linux-android
  ```
- **Python 3.10+** (only required for the DHU PC simulator)

### Build & Test Commands (PowerShell 5.1)

```powershell
# 1. Ensure JDK 21 is first on PATH (if system default is older)
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"

# 2. Build the Rust native proxy library (arm64-v8a + x86_64, 16 KB aligned)
.\scripts\build-rust.ps1

# 3. Assemble the Debug APK
.\gradlew.bat assembleDebug

# 4. Run all unit tests
.\gradlew.bat testDebugUnitTest
```

The generated APK is located at `app\build\outputs\apk\debug\app-debug.apk`.

---

## Testing Without a Car (PC Emulator, DHU & Preview)

### Option 1: PC Android Emulator (MyLink 3 8" 1280×720 Landscape — No Phone Needed)

Test both the 8" Car Hub and the 3-tab Phone Companion directly on Windows using `scripts/run-pc-emulator.ps1`:

```powershell
# First run: auto-installs missing emulator/system-image (Android 15 Google APIs x86_64),
# creates AVD "OnyxDrive_MyLink8" (1280x720, 145 dpi, landscape), installs APK & opens 8" Car Hub Preview
.\scripts\run-pc-emulator.ps1 -InstallMissing

# Open the 3-tab Phone Companion (MainActivity) instead of Car Hub Preview
.\scripts\run-pc-emulator.ps1 -LaunchMain

# Reuse already-installed APK or start from a clean AVD state
.\scripts\run-pc-emulator.ps1 -SkipInstall
.\scripts\run-pc-emulator.ps1 -WipeData
```

### Option 2: Chevrolet MyLink 3 PC Simulator (Google DHU with USB Phone)

Connect your Android phone to the PC via USB (with **USB Debugging** enabled), then run:

```powershell
# Default 8" MyLink 3 profile (1280x720 @ 60fps, 145 dpi)
.\scripts\run-mylink-sim.ps1

# Optional: fallback 480p profile (800x480 @ 60fps, 120 dpi) or custom port
.\scripts\run-mylink-sim.ps1 -Profile 480p -Port 5000
```

Once the DHU window opens:
1. Open **OnyxDrive** on your phone.
2. On the **Início** tab, tap **"Teste DHU (PC • 127.0.0.1:5000)"**.

Useful interactive commands in the DHU console:
- **Day / Night mode:** `day`, `night`, `daynight`
- **Driving status:** `driving_status 0` (parked / unrestricted), `driving_status 1` (no video), `driving_status 31` (moving / restricted)
- **Voice button:** `keycode search` (activates PC microphone / Google Assistant)
- **Steering wheel media keys:** `keycode next`, `keycode prev`, `keycode playpause`
- **Navigation keys:** `keycode home`, `keycode back`

### Option 3: Standalone 8" Landscape Preview on Phone

1. Open **OnyxDrive** on your phone.
2. On the **Início** tab, tap **"Abrir Preview 8\" no celular"** (`CarHubActivity.createPreviewIntent`).

---

## 1-Command Phone Setup (ADB Automation)

Connect your Android phone via USB with **USB Debugging** enabled and run from PowerShell 5.1:

```powershell
# Full flow: incremental Rust + Gradle build, install APK, grant permissions/AppOps/services, and launch DHU simulator
.\scripts\setup-phone-adb.ps1

# Launch Standalone 8" Landscape Preview directly on the phone (no DHU required)
.\scripts\setup-phone-adb.ps1 -LaunchPreview

# Provision phone only (skip launching DHU or Preview; skip rebuild if APK is already up to date)
.\scripts\setup-phone-adb.ps1 -NoLaunch -SkipBuild
```

---

## Installing & Configuring on Samsung Galaxy S25 / A54 5G (One UI Android 15/16/17)

### 1. Disable Samsung Auto Blocker (for Sideloading)
1. Open **Settings → Security and privacy → Auto Blocker**.
2. Toggle **Auto Blocker** **OFF** before installing the APK.

### 2. Install OnyxDrive (and `KingInstaller` Classic Mode if Hidden in Android Auto)
```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```
On Android 15/16/17, Android Auto may hide apps whose installer package is not `com.android.vending` (Google Play).
- Check **Ajustes → Avançado → Diagnóstico Samsung / KingInstaller** inside OnyxDrive.
- If OnyxDrive does not appear in the Android Auto launcher, install the APK using **KingInstaller** in **Classic Mode** so Android records `com.android.vending` as the installer package.

### 3. Configure Android Auto Developer Settings
1. Open **Settings → Connected devices → Android Auto** on the phone.
2. Tap **Version** **10 times** to enable Developer Mode.
3. Open **⋮ → Developer settings**, enable **Unknown sources**, and **disable "Wireless Android Auto"** so Android Auto routes through OnyxDrive's wireless proxy.

### 4. Finish Setup in the 3-Tab Companion
1. **Início:** Resolve any pending item until the green **"Tudo pronto para o Onix"** status pill appears.
2. **Mídia & TV:** Tap **"Conectar conta do YouTube"** once to share your login with the car, and **"Sincronizar Lista BR"** to refresh live Brazilian/SC TV streams.
3. **Ajustes:** Tune *Experiência no Carro* (`myChevrolet`, VIM, Auto-Start HUS, Mirror Landscape) and *Bateria & Dados Móveis* (`Desligado / 720p / 480p`, Audio-Only video disable, OLED screen dimming).
