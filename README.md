# OnyxDrive

OnyxDrive is an Android Auto wireless proxy, 8-inch landscape Car Hub, and phone companion tailored for **Chevrolet MyLink 3** head units and **Samsung Galaxy** phones (One UI / Android 15–17).

## Architecture

OnyxDrive is organized into **4 Gradle modules** plus **1 Rust native crate**:

| Component | Path | Responsibility |
| --- | --- | --- |
| **Rust Native Proxy** | `rust/onyx-proxy/` | Core Android Auto Protocol (AAP) dual-TLS 1.2 MITM proxy, H.264/video-in-motion & tap-restriction patching, DPI/resolution negotiation, Solar Night Mode fallback (J2000), and JNI bridge (`libonyx_proxy.so` for `arm64-v8a`). |
| **`:proxy-core`** | `proxy-core/` | Android foreground proxy service (`ProxyServiceController`), TLS cert extraction, Bluetooth/Wi-Fi wireless bootstrap (`myChevrolet`), `AaStarterAccessibilityService` (HUS Auto-Start + TouchInjector), `RotationLock`, `ScreenDimmer`, `SystemMediaListenerService`, and `ProxyPreferencesRepository`. |
| **`:car-hub`** | `car-hub/` | 8-inch landscape Car Hub UI (`CarHubActivity`), Liquid Glass / Night Theme, Zero-Copy 60fps Phone Mirroring (`ScreenMirrorForegroundService` + `MirrorScreen`), WebView bookmarks (`BookmarkRepository`), M3U/IPTV player (`IptvRepository`), media controls, and Standalone 8" Preview mode. |
| **`:phone-companion`** | `phone-companion/` | Jetpack Compose Material 3 companion UI (`CompanionScreen`), live Setup Checklist (`SetupChecklist`), Samsung One UI installer diagnostics (`InstallerDiagnostics`), Solar Night Mode & Mirror Rotation toggles, `WRITE_SETTINGS` status, bookmarks/IPTV editors, and 1-tap DHU & Preview launchers. |
| **`:app`** | `app/` | Application entry point (`OnyxDriveApp`, `MainActivity`), Android Auto manifest metadata (`automotive_app_desc.xml`, `android:appCategory="game"`), runtime/FGS permissions (`FOREGROUND_SERVICE_MEDIA_PROJECTION`, `WRITE_SETTINGS`, `SYSTEM_ALERT_WINDOW`, `NEARBY_WIFI_DEVICES`), and network security config. |

Supporting tools & scripts:
- `scripts/setup-phone-adb.ps1` — 1-command Windows PowerShell 5.1 setup: auto-detects SDK/DHU tools, incrementally builds Rust + Debug APK, installs APK, grants permissions/AppOps/whitelist/NotificationListener/Accessibility safely, prints device diagnostics, and launches Preview or DHU.
- `tools/dhu_relay.py` — Local TCP relay splicing phone `adb reverse` (`127.0.0.1:5000`) to Google Desktop Head Unit (`127.0.0.1:5277`).
- `tools/dhu_configs/` — Chevrolet MyLink 3 8" DHU profiles (`mylink3_8inch_720p60.ini` and `mylink3_8inch_480p.ini`).
- `scripts/build-rust.ps1` — Cross-compiles `rust/onyx-proxy` to `aarch64-linux-android` and copies `libonyx_proxy.so` into `proxy-core/src/main/jniLibs/arm64-v8a/`.
- `scripts/run-mylink-sim.ps1` — End-to-end Windows launcher for the MyLink 3 PC simulator.

### Key Highlights
- **Zero-Copy 60fps Phone Mirroring + TouchInjector + DRM Fallback:** `ScreenMirrorForegroundService` binds `MediaProjection` + `VirtualDisplay` directly to a hardware-accelerated `SurfaceView` (zero CPU bitmap copies) with bidirectional subpixel touch forwarding via `AaStarterAccessibilityService`, automatic landscape lock (`RotationLock`), OLED screen dimming (`ScreenDimmer`), and a smart `FLAG_SECURE` DRM fallback banner with 1-tap launch into CarHub Browser for Netflix, Prime Video, Disney+, and Globoplay.
- **Solar Night Mode (Fallback):** Car headlight/auto-sensor night mode remains the default; when enabled in the Companion app (`Modo Noite Solar (Fallback)`), the Rust proxy computes J2000 sunrise/sunset from GPS `LocationData` to keep Day/Night UI accurate even when the vehicle sensor is unavailable.

---

## Building from Source (Windows)

### Prerequisites
- **JDK 21** (`$env:JAVA_HOME` set and `$env:JAVA_HOME\bin` prepended to `PATH`)
- **Android SDK** (`platforms;android-35`, `build-tools;35.0.0`, `platform-tools`, `ndk;27.2.12479018`, `extras;google;auto`)
- **Rust** stable toolchain with Android ARM64 target:
  ```powershell
  rustup target add aarch64-linux-android
  ```
- **Python 3.10+** (only required for the DHU PC simulator)

### Build & Test Commands (PowerShell 5.1)

```powershell
# 1. Ensure JDK 21 is first on PATH (if system default is older)
$env:PATH = "$env:JAVA_HOME\bin;$env:PATH"

# 2. Build the Rust native proxy library (arm64-v8a)
.\scripts\build-rust.ps1

# 3. Assemble the Debug APK
.\gradlew.bat assembleDebug

# 4. Run all unit tests
.\gradlew.bat testDebugUnitTest
```

The generated APK is located at `app\build\outputs\apk\debug\app-debug.apk`.

---

## 1-Command Phone Setup & Testing (ADB Automation)

Connect your Android phone via USB with **USB Debugging** enabled and run a single command from PowerShell 5.1:

```powershell
# Full flow: incremental Rust + Gradle build, install APK, grant permissions/AppOps/services, and launch DHU simulator
.\scripts\setup-phone-adb.ps1

# Launch Standalone 8" Landscape Preview directly on the phone (no DHU required)
.\scripts\setup-phone-adb.ps1 -LaunchPreview

# Provision phone only (skip launching DHU or Preview; skip rebuild if APK is already up to date)
.\scripts\setup-phone-adb.ps1 -NoLaunch -SkipBuild

# Custom DHU profile (480p) or reverse TCP port
.\scripts\setup-phone-adb.ps1 -Profile 480p -Port 5000 -LaunchDhu
```

`setup-phone-adb.ps1` automatically:
1. Detects `adb.exe`, `sdkmanager.bat`, `desktop-head-unit.exe` (installing `extras;google;auto` if missing), and `python`.
2. Rebuilds `libonyx_proxy.so` and `app-debug.apk` only when source files changed (unless `-SkipBuild`).
3. Installs the APK (`adb install -r -g`), grants runtime permissions, sets `appops` (`WRITE_SETTINGS`, `SYSTEM_ALERT_WINDOW`, `PROJECT_MEDIA`), whitelists battery optimization (`deviceidle`), enables `SystemMediaListenerService`, and **safely appends** `AaStarterAccessibilityService` without overwriting existing accessibility services.
4. Configures `adb reverse`, prints a device/One UI/installer diagnostic report, and launches either Preview or the MyLink 3 DHU simulator.

---

## Testing Without a Car

### Option 1: Chevrolet MyLink 3 PC Simulator (Google DHU)

Connect your Android phone to the PC via USB (with **USB Debugging** enabled), then run:

```powershell
# Default 8" MyLink 3 profile (1280x720 @ 60fps, 145 dpi)
.\scripts\run-mylink-sim.ps1

# Optional: fallback 480p profile (800x480 @ 60fps, 120 dpi) or custom port
.\scripts\run-mylink-sim.ps1 -Profile 480p -Port 5000
```

What `run-mylink-sim.ps1` does automatically:
1. Detects `adb.exe`, `desktop-head-unit.exe`, and your connected Android device.
2. Configures `adb reverse tcp:5000 tcp:5000` (and clears any conflicting `adb forward` on port `5277`).
3. Starts `python tools/dhu_relay.py` in the background (and terminates it cleanly on exit).
4. Launches `desktop-head-unit.exe -c tools/dhu_configs/mylink3_8inch_720p60.ini`.

Once the DHU window opens:
1. Open **OnyxDrive** on your phone.
2. Tap **"Iniciar Sessão de Teste DHU (127.0.0.1:5000)"**.

Useful interactive commands in the DHU console:
- **Day / Night mode:** `day`, `night`, `daynight`
- **Driving status:** `driving_status 0` (parked / unrestricted), `driving_status 1` (no video), `driving_status 31` (moving / restricted)
- **Voice button:** `keycode search` (activates PC microphone / Google Assistant)
- **Steering wheel media keys:** `keycode next`, `keycode prev`, `keycode playpause`
- **Navigation keys:** `keycode home`, `keycode back`
- **Touchscreen:** click and drag directly inside the DHU window

### Option 2: Standalone 8" Landscape Preview (No PC or Car Needed)

To inspect the Car Hub layout directly on the phone without DHU or a head unit:
1. Open **OnyxDrive** on your phone.
2. Tap **"Preview Hub 8\" Landscape"** (`CarHubActivity.createPreviewIntent`).

---

## Installing & Configuring on Samsung Galaxy S25 / A54 5G (One UI Android 15/16/17)

### 1. Disable Samsung Auto Blocker (for Sideloading)
One UI blocks sideloaded APKs and USB ADB installs when Auto Blocker is active:
1. Open **Settings → Security and privacy → Auto Blocker**.
2. Toggle **Auto Blocker** **OFF** before installing the APK (you can also check **Maximum restrictions** is off).

### 2. Install OnyxDrive (and `KingInstaller` Classic Mode if Hidden in Android Auto)
Install via ADB:
```powershell
adb install -r app\build\outputs\apk\debug\app-debug.apk
```
On Android 15/16/17, Android Auto may hide apps whose installer package is not `com.android.vending` (Google Play).
- Check the **Samsung Installer Diagnostics** card inside OnyxDrive.
- If OnyxDrive does not appear in the Android Auto launcher, install the APK using **KingInstaller** in **Classic Mode** so Android records `com.android.vending` as the installer package.

### 3. Configure Android Auto Developer Settings
1. Open **Settings → Connected devices → Android Auto** on the phone.
2. Scroll to **Version** and tap it **10 times** to enable Developer Mode.
3. Tap the **⋮** menu → **Developer settings**:
   - Enable **Unknown sources**.
   - **Disable "Wireless Android Auto"** so Android Auto connects locally through OnyxDrive's wireless proxy instead of bypassing it.
4. From the **⋮** menu, you can start **Start head unit server** manually, or let OnyxDrive's Accessibility Auto-Start trigger it automatically.

### 4. Complete the OnyxDrive Setup Checklist
Open OnyxDrive and complete each item in the **Setup Checklist** card:
1. **Runtime Permissions:** Grant Bluetooth (Nearby devices), Location, Notifications, and Microphone.
2. **Accessibility Auto-Start (`AaStarterAccessibilityService`):** Enable in **Settings → Accessibility → Installed apps → OnyxDrive** so the Android Auto Head Unit Server starts automatically when the car connects. *(If One UI greys out the toggle under "Restricted setting", open App Info → **⋮** → **Allow restricted settings** first.)*
3. **Notification Access (`SystemMediaListenerService`):** Enable in **Settings → Notifications → Advanced settings → Notification access** for live media controls and metadata in Car Hub.
4. **Car Control Panel:** Confirm the Bluetooth device name matches **`myChevrolet`** (or your vehicle's BT name), choose your preferred resolution (`1280x720 60fps` or `800x480 60fps`) and DPI (`145` recommended for 8" MyLink 3).

### 5. Connect Wirelessly to Chevrolet MyLink 3
1. Pair your Samsung phone with **`myChevrolet`** over Bluetooth and leave **Wi-Fi** turned ON.
2. When you start the vehicle, OnyxDrive detects the Bluetooth connection, starts the Android Auto Head Unit Server, and bridges the wireless session to MyLink 3.
3. On the first connection, accept the Android Auto prompt on the MyLink 3 8" display.
