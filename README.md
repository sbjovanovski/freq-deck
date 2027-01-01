# FreqDeck

**FreqDeck** is a root-powered Android hardware performance controller, live telemetry HUD, and battery thermal guard built with Jetpack Compose and Material 3. It discovers your device's CPU clusters, GPU frequency tables, display refresh rates, and charging interfaces directly from Linux `sysfs`, allowing you to create, switch, and benchmark custom performance profiles on the fly—without leaving your game or app.

## Screenshots

| Dashboard & Thermal Guard | Profile Manager | Overlay & HUD | Quick Profile Picker |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/dashboard.png" alt="FreqDeck Dashboard and Thermal Guard" width="200" /> | <img src="docs/screenshots/profiles.png" alt="FreqDeck Profile Manager" width="200" /> | <img src="docs/screenshots/overlay-hud.png" alt="FreqDeck Overlay and HUD Settings" width="200" /> | <img src="docs/screenshots/quick-picker.png" alt="FreqDeck Quick Profile Picker Overlay" width="200" /> |

---

## What FreqDeck Does

### 1. Hardware Topology Discovery & Custom Profiles
- **Automatic SoC Discovery**: Probes CPU `cpufreq` policies (`/sys/devices/system/cpu/cpufreq/policy*`, including `scaling_boost_frequencies`), Qualcomm Adreno KGSL GPU frequencies and power levels (`/sys/class/kgsl/kgsl-3d0/*`), thermal zones, and supported display refresh rates via `SurfaceFlinger` / `dumpsys display`.
- **Auto-Calibrated Presets**: Generates five ready-to-use profiles scaled to your device's actual frequency tables:
  - **Ultra Low** (~35% clock cap, 30 FPS)
  - **Low Power** (~50% clock cap, 60 FPS)
  - **Balanced** (~65% clock cap, 90 FPS)
  - **Performance** (~85% clock cap, 120 FPS)
  - **Stock (Default)** (100% factory clocks & max supported display refresh rate)
- **Full Custom Profile Editor**: Configure per-cluster CPU min/max clocks, GPU max frequency, FPS/refresh-rate caps (with smart integer-multiple refresh pacing and `cmd game set --fps`), accent color, icon, and optional **`chmod 444` sysfs node locking** to prevent OEM thermal/power daemons from overriding your caps.

### 2. Floating Profile Switcher & Live Telemetry HUD
- **Floating Switcher Bubble**: A draggable system overlay (`FloatingOverlayService`) with customizable size (40–76 dp), opacity, edge snapping, haptic feedback, and configurable tap actions—either open a translucent profile picker or 1-tap cycle through your favorite profiles. Can optionally be shown only inside selected managed apps.
- **Real-Time Telemetry HUD**: An always-on-top performance monitor supporting **vertical** and **horizontal** layouts, adjustable opacity, and **touch-through** mode. Displays:
  - Per-cluster CPU frequencies & overall CPU utilization
  - GPU frequency & busy percentage
  - Live FPS (DRM `measured_fps` / SurfaceFlinger)
  - RAM usage
  - Battery percentage, real-time power draw (Watts), and CPU / GPU / SoC / Battery temperatures

### 3. Quick Settings Tile & Translucent Picker
- **Quick Settings Tile** (`ClockForgeTileService`): Shows the active profile in Android's Quick Settings shade and launches a translucent `ProfilePickerActivity` directly over running apps or games.

### 4. Battery Thermal Guard & Bypass Charging
- **Stepped Battery Thermal Guard**: A hysteresis-based thermal governor (`ThermalGuardGovernor`) layered on top of your active profile. Configure a target battery temperature ceiling (`32°C–48°C`, default `40°C`):
  - Begins early gentle clock braking `1.5°C` below the ceiling to counteract battery thermal lag.
  - Smoothly steps CPU/GPU clocks down first before reducing FPS tiers.
  - Uses cooldown timers and recovery deadbands to avoid oscillation and frame-rate hitches.
- **Hardware Bypass Charging**: Automatically probes and toggles supported charging-control interfaces (`battery_charging_enabled`, `charging_enabled`, `charge_disable`, `qcom-battery/restrict_chg`, `charge_control_limit`, `input_suspend`, and Lenovo ZUI global bypass setting) to power the device from the charger without heating the battery.

### 5. Per-App Auto-Switching & Apply-on-Boot
- **Per-App Profiles**: Monitors the active foreground app via `UsageStatsManager` (`ForegroundAppMonitor`) to apply app-specific profiles automatically and restore a default profile when leaving.
- **Boot Automation** (`BootCompletedReceiver`): Optionally applies a chosen startup profile on boot (with retry logic and notification feedback) and auto-starts the floating overlay or thermal guard.

### 6. Built-In Stress Benchmarks
- Compare profiles objectively using four built-in benchmark modes:
  - **CPU + GPU** (combined)
  - **GPU Stress** (OpenGL ES 2.0 procedural fragment shader via `GpuBenchmarkSurface`)
  - **All-Core CPU** (multi-threaded compute via `CpuBenchmarkRunner`)
  - **1-Core Boost** (high-priority single thread to validate prime-cluster boost clocks)
- Tracks **CPU MOPS**, **average FPS**, **frame time (ms)**, **average power (W)**, **peak temperature (°C)**, **peak CPU clock**, and **FPS/Watt** efficiency across runs.

### 7. Command Log, Script Export, Mock Mode & In-App Updates
- **Command Audit Log**: Inspect every executed shell command, exit code, stdout/stderr, and execution duration, and export profiles as a Termux one-liner (`su -c '...'`) or standalone `/system/bin/sh` script.
- **Mock Backend (No Root Needed)**: Switch between **Root** and **Mock** backends to test UI, overlays, profiles, and topologies on emulators or non-rooted devices.
- **GitHub Release Updater**: Checks [`sbjovanovski/freq-deck` releases](https://github.com/sbjovanovski/freq-deck/releases) and supports in-app APK download and installation via `FileProvider`.

---

## Tools & Tech Stack

| Category | Tools / Libraries |
| :--- | :--- |
| **Language & Coroutines** | Kotlin `2.2.10`, `kotlinx-coroutines` (`1.11.0`) |
| **UI Framework** | Jetpack Compose (BOM `2026.05.01`), Material 3, Material Icons Extended, Edge-to-Edge `activity-compose` |
| **Architecture & State** | MVVM (`ViewModel`, `StateFlow`, `collectAsStateWithLifecycle`), process-wide `FreqDeckController` |
| **Root & Kernel Interface** | [`libsu`](https://github.com/topjohnwu/libsu) (`com.github.topjohnwu.libsu:core:5.2.2`), Linux `sysfs` (`cpufreq`, Adreno `kgsl`, `thermal`, `drm`, `power_supply` / `qcom-battery`), `SurfaceFlinger`, `cmd game` |
| **Android System Services** | `TileService` (Quick Settings), `WindowManager` (`SYSTEM_ALERT_WINDOW` foreground service), `UsageStatsManager`, `BroadcastReceiver` (`BOOT_COMPLETED`), `FileProvider` |
| **GPU Benchmarking** | OpenGL ES 2.0 (`GLSurfaceView` / `GLES20`) |
| **Networking & Serialization** | OkHttp `5.3.2`, `kotlinx-serialization-json` `1.11.0`, `SharedPreferences` |
| **Build & CI/CD** | Gradle `9.6.0`, Android Gradle Plugin `9.5.3` (with R8 optimization), GitHub Actions (`softprops/action-gh-release`) |
| **Testing** | JUnit 4, `kotlinx-coroutines-test`, AndroidX Test & Espresso |

---

## Prerequisites

### For Running the App on a Device
1. **Android 10 (API 29) or higher** (`minSdk = 29`, `targetSdk = 37`).
2. **Root Access (Required for Root Backend)**:
   - A rooted device managed by **KernelSU** or **Magisk**.
   - Grant superuser permission to **FreqDeck** in your root manager.
   - *(Optional)* You can still explore the app without root using the built-in **Mock** backend.
3. **Hardware Compatibility Notes**:
   - **CPU frequency control** works on standard Linux/Android `cpufreq` policies (`/sys/devices/system/cpu/cpufreq/policy*`).
   - **GPU clock control, `msm_performance` handling, DRM `measured_fps`, and `qcom-battery` bypass charging** are tailored for **Qualcomm Snapdragon / Adreno (KGSL)** devices. Non-Qualcomm devices may not expose all GPU or bypass-charging nodes.
4. **Optional Android Permissions** (guided in-app under **Overlay / Settings**):
   - **Display over other apps** (`SYSTEM_ALERT_WINDOW`) — required for the floating bubble and telemetry HUD.
   - **Usage access** (`PACKAGE_USAGE_STATS`) — required for per-app auto profile switching and managed-app-only bubble visibility.
   - **Notifications** (`POST_NOTIFICATIONS`, Android 13+) — required for the foreground overlay notification and boot-apply status alerts.
   - **Install unknown apps** (`REQUEST_INSTALL_PACKAGES`) — required only if using the in-app GitHub release updater.

### For Building & Releasing from Source
1. **Android Studio** supporting **Android Gradle Plugin 9.5.3** and **Gradle 9.6.0**.
2. **Android SDK Platform 37** (`compileSdk = 37`).
3. **JDK 21+** (GitHub Actions uses Temurin JDK 21; Gradle Daemon JVM toolchain is configured in [`gradle/gradle-daemon-jvm.properties`](gradle/gradle-daemon-jvm.properties), compiling to Java 11 bytecode).
4. *(Optional)* **Signing Keystore** (`keystore.properties` or `SIGNING_*` environment variables) for persistent release/debug builds.
5. *(Optional)* **GitHub CLI (`gh`)** if you want `./scripts/release.sh` to publish GitHub Releases directly from your machine.

## Safety Note

FreqDeck writes directly to kernel `sysfs` frequency, permission, and charging nodes using root privileges. Settings applied to `sysfs` are volatile and reset automatically after a reboot unless **Apply on Boot** is enabled. Use caution when locking `sysfs` nodes or adjusting charging controls on untested kernels.

## License

This project is licensed under the **MIT License** — see the [LICENSE](LICENSE) file for details.
