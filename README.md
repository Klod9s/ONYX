# ONYX Performance Monitor

ONYX is a free, open-source Android performance monitor with **no ads and no user tracking/analytics**. It provides real-time FPS, frame pacing, hardware telemetry, battery power, and session analysis through a configurable floating overlay, supporting privileged data access via **Shizuku** or **root**.



## Screenshots

### Monitor Dashboard
<p align="center">
  <img src="screenshots/monitor.png" width="300"/>
</p>


### Floating Overlay in Gameplay

![ONYX Floating Performance Overlay](https://raw.githubusercontent.com/Klod9s/ONYX/master/screenshots/gameplay-overlay.png)


### Session Recording & Comparison
<p align="center">
  <img src="screenshots/sessions.png" width="32%"/>
  <img src="screenshots/comparison.png" width="32%"/>
</p>

### Customization & Settings
<p align="center">
  <img src="screenshots/appearance.png" width="32%"/>
  <img src="screenshots/overlay-settings.png" width="32%"/>
  <img src="screenshots/about.png" width="32%"/>
</p>

## Features

### Live performance monitoring
- **FPS monitoring** using multiple detection methods and fallbacks, including SurfaceFlinger BLAST frame latency, display FPS, SurfaceFlinger frame counters, and TimeStats.
- **Foreground-app monitoring** with ROOT and Shizuku support for detecting the active application.
- **Frame pacing metrics** when frame presentation timestamps are available: average frame time, frame-time variation, median-based hitches, refresh-rate-based jank and big jank, recording gaps, and 1% / 0.1% frame lows.
- **CPU telemetry** including per-core utilization and frequency, plus CPU temperature when exposed by the device.
- **GPU telemetry** including utilization, frequency, and temperature when exposed by the device.
- **Memory monitoring** with RAM usage.
- **Battery and power telemetry** including battery level, current, voltage, power, and temperature.
- **Thermal diagnostics** using Android thermal status and cooling-device activity when available.

### Floating performance overlay
- Display FPS, temperature, frame-time graph, CPU load, GPU load, and RAM usage independently.
- Choose between available overlay styles, including Classic mode, and adjust size and opacity.
- Drag the overlay to position it on screen.
- Customize overlay accent, text, and background colors.
- Start and stop session recording directly from the overlay.
- Keep overlay monitoring active while using other apps, with sampling coordinated between the app and overlay service.

### Session recording and analysis
- Record performance sessions from the app or floating overlay.
- Save sessions as CSV files, with device and Android information where available.
- Browse, import, export, compare, and delete saved sessions.
- View a frame-pacing summary with average frame time, frame-time variation, hitches, jank, big jank, recording gaps, FPS stability, and 1% frame lows and worst 1% lows across 1,000-frame windows when the required frame data is available.
- Read metric definitions and data-availability guidance from the Frame Pacing Summary information dialog.
- Explore session charts for FPS, RAM, CPU core load and frequency, GPU load and frequency, CPU/GPU temperatures, and battery metrics.
- Toggle thermal-throttling indicators directly on the FPS analysis chart.
- Review battery drain intervals and recorded thermal-throttling periods.
- Export a complete session analysis as a PNG image.
- Compare two sessions in synchronized panes: stacked in portrait and side-by-side, with linked scrolling.

### Customization and data controls
- Choose an app accent preset: **ONYX**, **Emerald**, **Violet**, or **Crimson**, or use a custom color.
- Configure which metrics are collected and saved to session files.
- Control thermal data collection separately from thermal-throttling visibility in analysis and comparison.
- Enable or disable app animations.

### Efficient sampling
ONYX avoids unnecessary continuous sampling while idle. Monitoring runs when a session is being recorded or the floating overlay needs live readings. Sampling ownership is coordinated between the foreground app and overlay service to avoid competing sampling loops. ROOT metrics collection reuses a persistent helper where possible, and GPU hardware discovery is throttled when no supported GPU node is found.

## Requirements

- **Android 8.0 (API 26) or higher.**
- **Android 14 or higher recommended.**
- [Shizuku](https://shizuku.rikka.app/) installed, running, and authorized for ONYX, **or** a rooted device with root access granted.

### Frame-pacing metric definitions

- **Average frame time:** arithmetic mean of valid individual presentation intervals.
- **Frame-time variation:** population standard deviation of those intervals.
- **Hitch:** a frame interval greater than 1.5× the median valid frame interval for the session.
- **Jank:** a frame interval greater than 1.5× the refresh period captured with its SurfaceFlinger batch.
- **Big jank:** a frame interval greater than 3× that batch's refresh period.
- **FPS stability:** percentage of sampled FPS readings within 5% of the median sampled FPS.
- **1% frame low:** arithmetic mean FPS of the slowest 1% of individual frames. At least 1,000 valid intervals are required, ensuring at least 10 frames contribute to the low.
- **Worst 1% / 1,000 frames:** the lowest 1% frame low found in overlapping 1,000-frame windows. The window is frame-count-based, not a fixed duration; its elapsed time depends on the observed frame rate. Windows do not cross recording gaps.
- **Recording gap:** an interval longer than 10 seconds. Gaps are preserved and counted separately, but excluded from frame-time averages, variation, hitches, jank, big jank, and frame-percentile lows.

- **Hitch:** a frame interval greater than 1.5× the session median frame interval. This highlights irregular frame delivery rather than a consistently low frame rate.
- **Jank:** a frame interval greater than 1.5× the refresh period reported with the SurfaceFlinger latency batch that captured it.
- **Big jank:** a frame interval greater than 3× that batch's refresh period.
- **Recording gap:** a discontinuity longer than 10 seconds. Gaps are preserved and counted separately, but excluded from frame-time averages, variation, hitches, jank, big jank, and frame-percentile lows.

Refresh periods are stored per captured batch so analysis can account for display refresh-rate changes during a session. If a frame source does not provide a valid refresh period, FPS and hitch metrics can still be available, while jank and big-jank counts remain unavailable. A stable low frame rate can therefore register jank without registering hitches (for example, steady 20 FPS on a 60 Hz display).

> **Device compatibility:** Available metrics depend on the device, Android version, kernel, vendor implementation, and access permissions. Some devices may not expose particular CPU/GPU temperatures, frequencies, utilization values, thermal diagnostics, or frame-level timestamps. When a frame-timestamp source is unavailable, ONYX may fall back to a panel / composition-rate FPS source. This is a device-wide display reading and may not represent the foreground app; frame-pacing statistics that require individual frame intervals remain unavailable.

## Tested Devices

ONYX has been tested on the following devices and environments:

- **Redmi Turbo 4 Pro** — Android 16 / Android 17
- **Honor 400 Pro** — Android 16 / Android 17
- **Lenovo Legion Y70 (2026)** — Android 16 / Android 17
- **iQOO Z9x** — Android 14

## Installation

ONYX supports two methods for privileged access.

### Method 1: Shizuku

1. Install and set up [Shizuku](https://shizuku.rikka.app/).
2. Start the Shizuku service.
3. Install and open ONYX.
4. Tap **Connect Shizuku**.
5. Grant ONYX permission when prompted.

### Method 2: Root

1. Install and open ONYX.
2. Grant root access when prompted by your root manager (for example, Magisk).

## Building from Source

1. Clone the repository:

   ```bash
   git clone https://github.com/Klod9s/ONYX.git
   cd ONYX
   ```

2. Build the debug APK.

   **Windows:**
   ```powershell
   .\gradlew.bat assembleDebug
   ```

   **Linux / macOS:**
   ```bash
   ./gradlew assembleDebug
   ```

3. Find the APK at:

   ```
   app/build/outputs/apk/debug/app-debug.apk
   ```

To run the unit tests:

**Windows:**
```powershell
.\gradlew.bat testDebugUnitTest
```

**Linux / macOS:**
```bash
./gradlew testDebugUnitTest
```

## Release signing and build verification

Debug builds use the standard Android debug key. Release signing is optional for local
development and is configured only through environment variables; never commit a
keystore or signing passwords.

Set these variables before running `assembleRelease`:

- `ONYX_KEYSTORE_PATH` — path to your private release keystore
- `ONYX_KEYSTORE_PASSWORD` — keystore password
- `ONYX_KEY_ALIAS` — release key alias
- `ONYX_KEY_PASSWORD` — key password

When all four are present, Gradle signs the release APK with that key. Without them,
the release build remains unsigned. Keep the keystore and passwords backed up securely
outside the repository.

**Maintainer note:** The key-generation command below is an example for developers creating their own local signing key. Official GitHub releases must use the maintainer's established release signing key and must match the published SHA-256 fingerprint in the Official Release Signing Certificate section.

Generate a release key once (do not repeat this for subsequent releases):

```bash
keytool -genkeypair -v -keystore onyx-release.jks -alias onyx \\
  -keyalg RSA -keysize 4096 -validity 10000
```

Publish the signing certificate fingerprint, not the keystore or its passwords:

```bash
keytool -list -v -keystore onyx-release.jks -alias onyx
```

For a comparable source build, use JDK 17, the checked-in Gradle wrapper
(Gradle 9.6.0, distribution SHA-256 pinned in
`gradle/wrapper/gradle-wrapper.properties`), Android SDK Platform 37, and the
dependency versions declared in `gradle/libs.versions.toml` and
`app/build.gradle.kts`. Dependency locking is enabled; generate and commit the
lock state and artifact checksums when intentionally updating dependencies:

```bash
./gradlew :app:dependencies --configuration releaseRuntimeClasspath --write-locks
./gradlew :app:dependencies --configuration debugRuntimeClasspath --write-locks
./gradlew :app:dependencies --configuration debugAndroidTestRuntimeClasspath --write-locks
./gradlew --write-verification-metadata sha256 :app:dependencies
```

Generate license inventories for the shipped release runtime and the test-only runtime separately:

```powershell
.\gradlew.bat :app:generateLicenseReport -PlicenseAuditConfiguration=releaseRuntimeClasspath --no-configuration-cache --no-parallel --no-build-cache --rerun-tasks
.\gradlew.bat :app:generateLicenseReport -PlicenseAuditConfiguration=debugAndroidTestRuntimeClasspath --no-configuration-cache --no-parallel --no-build-cache --rerun-tasks
```

Reports are written under `app/build/reports/dependency-license/`, in separate
subfolders named for each configuration. Review every dependency marked **Unknown**
or **No License Found** against its upstream license before creating or publishing
third-party notices; do not infer a license from a group or artifact name. The
release-runtime report is the starting point for notices accompanying the APK;
the Android-test report is kept separate because those dependencies are not part
of the shipped release runtime.

The license-report plugin supports Gradle 9, but its current release does not
support Gradle's configuration cache correctly and recommends disabling parallel
execution on Gradle 9. These flags are therefore intentional. This task only
generates an inventory; it does not automatically certify license compatibility.

The plain dependency trees can still be inspected with:

```powershell
.\gradlew.bat :app:dependencies --configuration releaseRuntimeClasspath
.\gradlew.bat :app:dependencies --configuration debugAndroidTestRuntimeClasspath
```

Build with:

```bash
./gradlew --no-daemon clean assembleRelease
```

On Windows, use `.\gradlew.bat --no-daemon clean assembleRelease`.
Compare unsigned/signed artifacts only after accounting for the signing step;
the release signature itself necessarily depends on the private key.

## License

Copyright © 2026 Klod9s.

ONYX is licensed under the **GNU General Public License v3.0 or later (GPL-3.0-or-later)**.

See [LICENSE](LICENSE) for the complete license text.

## Official Release Signing Certificate

Official ONYX APK releases distributed through GitHub are signed using the ONYX release signing key.

**Certificate SHA-256 fingerprint:**

```text
2F:09:7A:5F:F9:00:F3:9D:9F:3A:2F:04:76:C8:3E:98:02:DF:68:36:49:7D:69:0F:25:18:41:AA:A3:05:83:6B
```

Users can verify an APK's signing certificate using Android SDK Build Tools:

```powershell
apksigner verify --print-certs app-release.apk
```

Compare the reported signer certificate SHA-256 digest against the fingerprint above.

**Note:** F-Droid-distributed APKs may use a separate signing certificate. Verify those against F-Droid's published signing information rather than assuming this fingerprint applies.
