# ONYX Performance Monitor

ONYX is a lightweight, free, and open-source performance monitoring, profiling, and benchmarking tool for Android, with **no ads, no paywalls, and no user tracking**.

Monitor real-time FPS, frame pacing, hardware telemetry, thermal behavior, and battery power. Design and share your own floating performance overlays with custom elements, fonts, icons, and image backgrounds, automatically switch overlay profiles between apps, and record, analyze, and compare performance sessions. Back up your settings and recordings, and generate hardware diagnostic reports to help troubleshoot unsupported or incorrect sensor readings.

Supports privileged monitoring through **Shizuku** or **ROOT**.

**[Download ONYX — latest stable release](https://github.com/Klod9s/ONYX/releases/latest)**

> [!TIP]
> Want to try the latest features early? Check out the **[beta pre-releases](https://github.com/Klod9s/ONYX/releases)** (tagged as *Pre-release* on the Releases page). The feature list below describes the current source; availability may vary with your installed version.

## Screenshots

### Monitor Dashboard
<p align="center">
  <img src="screenshots/monitor.jpg" width="300"/>
</p>


### Floating Overlay in Gameplay

**Classic Mode**

![ONYX Classic Overlay](screenshots/gameplay-overlay.jpeg)

**Strip Mode**

![ONYX Strip Overlay](screenshots/gameplay-strip-overlay.jpg)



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
- **FPS monitoring** with multiple detection methods and fallbacks, including SurfaceFlinger BLAST frame latency, SurfaceFlinger layer latency, SurfaceFlinger frame counters, and TimeStats.
- **Foreground-app detection** with ROOT and Shizuku.
- **Frame pacing** based on individual frame presentation timestamps when available, including frametime, frame-time variation, and hitch detection.
- **CPU telemetry** with per-core utilization and frequency for up to 10 CPU cores, plus CPU temperature when exposed by the device.
- **GPU telemetry** with utilization, frequency, and temperature when supported.
- **Memory monitoring** with RAM usage.
- **Battery and power telemetry** including battery level, current, voltage, power, and temperature.
- **Thermal diagnostics** using Android thermal status and CPU/GPU cooling-device activity when available.

### Floating performance overlay
- Choose between **Classic**, **Strip**, and your own custom layouts.
- Independently show or hide FPS, frame-time graph, battery temperature, CPU load, CPU frequency, GPU load, GPU frequency, and RAM usage in the built-in styles.
- Adjust overlay size and screen position. Classic and Strip also have adjustable opacity, accent, text, and background colors.
- Choose a built-in or imported custom overlay font for Classic, Strip, and custom layouts.
- View thermal status through the automatic battery/flame indicator.
- Toggle the floating overlay directly from Android Quick Settings using the **ONYX Overlay** tile.
- **Overlay lock (touch-through):** prevent accidental dragging and recording taps while allowing gameplay inputs to pass through the overlay. Unlock to restore normal drag-and-tap behavior. The lock state is retained across overlay restarts and works with Classic, Strip, and custom layouts.
- **Notification controls:** lock/unlock the overlay and start/stop session recording independently, without opening ONYX or unlocking the overlay. The ongoing notification reflects the current lock and recording state and uses the selected app accent where supported by Android.
- Monitor performance while using other apps or playing games.
- **Per-app overlay profiles:** automatically switch overlay style, font, scale, applicable metric and appearance settings, and visibility for individual apps and games. Configure profiles in a compact editor with independent visibility, lock, metric, and appearance controls.
- **Remember overlay status & position:** each profile remembers its last locked/unlocked state and separate portrait and landscape positions. New profiles start unlocked, including custom layouts. Position and lock controls remain available regardless of overlay style.
- **Adaptive positioning:** restore saved positions relative to the available screen space, accounting for overlay size changes. Apps without a profile use the remembered global position and lock state.
- **Consistent profile switching:** retain the last confirmed app profile during notification shade transitions or temporarily unavailable foreground detection, keeping appearance, visibility, interaction settings, and metric collection consistent.
- **Auto-hide:** hide the overlay on selected apps and avoid collecting metrics needed only by the hidden overlay. Active session recording continues according to its collection settings.

Per-app profiles and auto-hide require ROOT or Shizuku for foreground-app detection.

### Overlay Builder
Design a floating overlay from scratch or duplicate Classic, Strip, or a saved custom layout as an editable starting point.

- Create, name, edit, duplicate, and delete up to **five custom layouts**. Only created layouts appear in the style selector.
- Browse layouts in a visual preview gallery.
- Independently place and proportionally scale FPS, battery level and temperature, frame time, frame-time graph, CPU/GPU usage and frequency, and RAM usage.
- Add custom text labels, editable metric prefixes, built-in icons, imported icons, and an automatic thermal-status icon.
- Find elements and icons through searchable, categorized Add Element, Add Icon, and Select Element dialogs with illustrated rows, descriptions, and example readings, including a line-graph preview for frame time.
- Add decorative dots and horizontal or vertical separator lines, with adjustable line length and thickness.
- Customize individual element colors, bold/italic text styling, and icon tint; imported icons can retain their original colors. Choose color sources using visual swatches and hex values, or use the custom color picker.
- Choose a solid-color or custom image background, including the bundled high-resolution ONYX background, adjust opacity and corner radius, or remove the background for a transparent overlay.
- Import a background image and choose **Crop to fill**, **Fit inside**, **Stretch**, or **Free resize**. The interactive crop editor opens after importing an image and supports direct dragging, proportional corner resizing in preset modes, and independent width and height adjustment with eight handles in Free resize mode. The visible overlay area and dimmed cropped-out portions are shown while editing.
- Replace an image or reset its crop; image settings are retained when saving and duplicating layouts.
- Adjust canvas dimensions, drag elements, use directional nudges, and enable grid guides or 5 dp snapping.
- Zoom the preview up to **400%**, pan around the canvas, or reset the preview to fit without changing the actual overlay size.
- Undo and redo up to 50 editing steps, including element changes, canvas resizing, and image crop adjustments.
- Save layouts with independent appearance settings and use them in global or per-app overlay profiles.

Open **Settings → Floating Overlay → Open Overlay Builder** to create or edit a layout. To use an image background, select the Background element, choose Image as the background type, and use **Crop & resize** to adjust the picture. Custom layouts control their own elements and appearance; Classic/Strip metric, color, and opacity controls are disabled while a custom layout is selected. Overlay scale remains adjustable.

### Custom overlay fonts
- Choose from built-in Default (Sans serif), Serif, Monospace, and Condensed fonts, with live typeface previews in the font selector.
- Import custom **TTF or OTF** fonts from local files into a persistent font library.
- Reuse imported fonts in global settings and individual per-app profiles without importing the same file again.
- Manage and delete unused imported fonts; fonts referenced by active settings or saved profiles are protected from deletion.

Use **Overlay Font** alongside Overlay Style in Floating Overlay settings or in the per-app profile editor.

### Portable overlay layouts
- Export and share custom layouts as **`.onyx`** files, preserving the canvas, element configuration, colors, icons, and background images.
- Optionally embed a custom font in the exported layout.
- Preview imported layouts before saving them to a free custom layout slot; existing layouts are not overwritten.
- Included custom fonts are imported into the font library. Select the desired font separately in Overlay Font.

Use **Import layout** in the Overlay Builder gallery, or open a saved layout's preview and choose **Export layout**.

### Session recording and recovery
- Record performance sessions from the Monitor dashboard, floating overlay, or ongoing overlay notification, including while the overlay is locked.
- Save sessions as CSV files with device information, hardware readings, and individual frame intervals when available.
- Browse, import, export, and delete saved recordings.
- Export individual CSV files or multiple sessions in a ZIP archive.
- Recover available data from interrupted or unsuccessfully saved overlay recordings.
- Identify recoverable recordings through an amber indicator on the Sessions tab.
- Preserve compatibility with older ONYX session CSV formats.

### Session analysis and comparison
- **Frame-pacing summary** with average frame time, frame-time variation, hitches, jank, big jank, recording gaps, FPS stability, 1% frame lows, and worst 1% lows across 1,000-frame windows when sufficient data is available.
- **Interactive chart inspection:** tap to select a point or drag horizontally across a chart to inspect its timestamp and corresponding metric values.
- **Frequency residency:** explore expandable breakdowns of sampled CPU cluster and GPU clock speeds. CPU cluster distributions use a representative core; percentages reflect recorded samples rather than exact hardware time-in-state.
- Explore charts for FPS, RAM, per-core CPU load and frequency, GPU load and frequency, CPU/GPU temperatures, and battery metrics.
- Toggle thermal-throttling indicators on the FPS chart and review recorded thermal periods and battery drain intervals.
- Identify frame capture gaps and source limitations through analysis warnings, including panel-rate warnings for older imported recordings.
- **Charts Mode:** compare two recordings in stacked chart panes with optional linked scrolling.
- **Stats Mode:** compare Session B against Session A using summary statistics and color-coded percentage differences for frame pacing, CPU/GPU, thermal, and battery metrics, including hitches per minute and battery drain per hour.
- Adjust analysis and comparison content scaling from 75% to 125%, with the preference saved.
- Export a complete session analysis as a PNG image.
- Read metric definitions in the Frame Pacing Summary information dialog and the illustrated **Metric Calculation Guide** on the About page, with individual explanation cards for frame lows, hitches, jank, FPS stability, capture gaps, frequency residency, and measurement limitations.

### Backup & restore
- Export selected preferences and data to a portable **`.onyxbackup`** file.
- Include appearance preferences, custom overlay layouts, imported fonts, per-app profiles, data collection and analysis preferences, and optionally recorded sessions.
- Automatically include layout and font dependencies when exporting appearance or profiles.
- Preview backup contents and validate the archive before restoring.
- Merge imported fonts and recordings, preserving existing session files. Content-based SHA-256 matching skips byte-identical recordings even when filenames differ; different recordings with colliding names are saved separately.
- Restore selected preference, layout, and profile categories without transferring device-specific hardware path profiles or access permissions.

Open **Settings → Backup & Restore** and choose **Export Backup** or **Import Backup**. Stop recording and turn off the overlay first. Included preference, layout, and profile categories replace their current contents, while fonts and sessions are merged. Existing profiles that reference replaced layout slots may change. Keep a backup of your current configuration before restoring another one.

### App updates
- Check for new GitHub APK releases in the **About** tab, which displays the installed version and any available update.
- Preview release notes and open the corresponding GitHub release using **View release**. Choose **Later** to collapse the changelog without hiding the available version; use **What's new** to expand it again. Dismissal is remembered per release.
- Automatic checks can be disabled. When enabled, checks run when About is opened or resumed, with a six-hour cache after a successful check. Manual checks are always available for recognized installed versions.
- Stable builds check for newer stable releases; pre-release builds also check for newer pre-releases. Draft releases and releases without uploaded APKs are ignored.
- Cached update information remains available if a check fails. Updates are downloaded and installed manually through GitHub, not automatically by ONYX.

### Hardware Path Scan
- Discover and validate hardware sensor paths exposed by your device.
- Create separate hardware profiles for ROOT and Shizuku.
- Prune unsupported or unusable sensor paths to reduce unnecessary polling and CPU overhead.
- View scan results and supported metrics; unavailable metric options are disabled according to the active profile.
- Run, cancel, or reset the scan from **Settings → Advanced → Hardware Path Scan**.

The scan is optional. ONYX can use its existing hardware discovery methods without a saved profile.

### Hardware Diagnostics
- Generate an on-demand, read-only hardware report for the current access method.
- Inspect CPU topology and frequency policies, GPU and devfreq paths, and thermal zones, including unfamiliar candidate sensor nodes.
- View raw sensor values, read status, validation results, and applicable parser output and frequency conversions.
- Include device model, hardware/SoC information when available, Android and kernel versions, ONYX version, and access mode.
- View the report in a terminal-style panel, copy it to the clipboard, or save it as a **TXT file**.
- Cancel the scan and retain a partial report when available.

Open **Settings → Advanced → Hardware Diagnostics → Generate Diagnostic Report**. If a metric is missing or looks incorrect, generate a report (preferably while the relevant hardware is active), review it, and attach it to a GitHub issue. ROOT and Shizuku may expose different paths. Discovery is bounded and does not exhaust every possible kernel interface; an absent reading does not necessarily mean the hardware cannot expose it. Diagnostics do not modify hardware profiles or automatically upload reports.

### Customization and data controls
- Choose an app accent preset: **ONYX**, **Emerald**, **Violet**, or **Crimson**, or use a custom color.
- Configure which overlay metrics are displayed and which metrics are collected in session files.
- Control thermal data collection separately from thermal-throttling visibility in analysis and comparison.
- Enable or disable app animations.

### Update checks and privacy

The optional update checker uses Android's Internet permission to retrieve public release metadata from the ONYX GitHub repository over HTTPS. It does not transmit monitoring data, installed version information, or account credentials, and does not download APKs automatically. Disable automatic checks in the About tab for manual-only operation. There is no background update service or scheduled polling. Diagnostic reports, backup archives, and exported layouts are created locally and shared only when you choose to share them.

### Efficient sampling
- Collect only the metrics required by active monitoring and recording settings.
- Coordinate dashboard and overlay sampling to avoid competing sampling loops.
- Reuse a persistent ROOT metrics helper where available.
- Adapt FPS polling frequency to rendering activity.
- Cache battery readings, thermal data, and static sensor metadata to reduce repeated I/O.
- Minimize redundant UI updates and use buffered overlay recording writes.
- Avoid unnecessary continuous monitoring while idle.
- Update overlay lock flags and notification controls only when relevant state changes, without introducing additional sensor polling or continuous sampling loops.
- Reuse foreground-app detection and Android layout-change events for per-app position and lock restoration. Save dragged positions on release rather than continuously during movement.
- Sample only the metrics required by the active custom layout, recording, or dashboard; decorative elements and image backgrounds do not trigger extra hardware polling.
- Downsample user-imported background images to a maximum of 768 pixels on the longest side, compress them for storage, and cache decoded bitmaps and crop geometry. The bundled ONYX background uses its original asset rather than the user-import downsampling pipeline.
- Cache resolved overlay typefaces and perform font import, layout sharing, backup restoration, and hardware diagnostics only on demand; these features do not introduce additional continuous sensor polling.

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
- **FPS stability:** percentage of positive, valid FPS samples within 5% of the median FPS; zero and invalid readings are excluded.
- **1% frame low:** arithmetic mean FPS of the slowest 1% of individual frames. At least 1,000 valid intervals are required, ensuring at least 10 frames contribute to the low.
- **Worst 1% / 1,000 frames:** the lowest 1% frame low found in overlapping 1,000-frame windows, evaluated with a 500-frame step and a final window aligned to the end of each eligible segment. Windows do not cross recording or frame capture gaps.
- **Recording gap:** an interval longer than 10 seconds. Gaps are preserved and counted separately, but excluded from frame-time averages, variation, hitches, jank, big jank, and frame-percentile lows.

- **Frame capture gap:** a detected discontinuity where frame intervals were missed during capture, such as when a SurfaceFlinger history buffer overwrites unread timestamps. Reported separately from recording gaps.

Refresh periods are stored per captured batch so analysis can account for display refresh-rate changes during a session. If a frame source does not provide a valid refresh period, FPS and hitch metrics can still be available, while jank and big-jank counts remain unavailable. A stable low frame rate can therefore register jank without registering hitches (for example, steady 20 FPS on a 60 Hz display).

> **Device compatibility:** Available metrics depend on the device, Android version, kernel, vendor implementation, and access permissions. Some devices may not expose particular CPU/GPU temperatures, frequencies, utilization values, thermal diagnostics, or frame-level timestamps. When a frame-timestamp source is unavailable, ONYX can attempt SurfaceFlinger frame counters or TimeStats. Frame-pacing statistics that require individual frame intervals remain unavailable. If no FPS detection method provides a valid reading, FPS is unavailable rather than substituted with display refresh rate. Older recordings containing panel / composition-rate FPS may still show a warning because those readings may not represent foreground-app FPS.

## Tested Devices

ONYX has been tested on the following devices and environments:

- **Redmi Turbo 4 Pro** — Android 16 / Android 17
- **Honor 400 Pro** — Android 16 / Android 17
- **Honor 200** — Android 16
- **Lenovo Legion Y70 (2026)** — Android 16 / Android 17
- **iQOO Neo 10r** — Android 16 / Android 17 
- **iQOO Z9x** — Android 14
- **Motorola Moto G75** 

## Installation

ONYX supports two methods for privileged access.

### Method 1: Shizuku

> [!IMPORTANT]
> **Shizuku 13.5.4 is recommended.** On some devices running Android 16, certain performance metrics may not appear when using Shizuku 13.6.0. If you encounter missing stats, try switching to Shizuku 13.5.4, restarting the Shizuku service, and reconnecting ONYX.

1. Install and set up [Shizuku](https://shizuku.rikka.app/).
2. Start the Shizuku service.
3. Install and open ONYX.
4. Tap **Connect Shizuku**.
5. Grant ONYX permission when prompted.

### Using the floating overlay

After granting privileged access, enable the floating overlay and allow Android's display-over-other-apps permission when prompted. To use the Quick Settings tile, edit your Quick Settings tiles and add **ONYX Overlay**.

### Per-app overlay profiles

1. Open **Settings → Per-app Overlay Profiles** and add the desired app or game.
2. Choose Show or Hide overlay, select its overlay style, font, and applicable settings, then save the profile. New profiles start unlocked. Custom layouts manage their own visible metrics, colors, and background opacity in Overlay Builder.
3. Open the app, drag the overlay to the desired position, and use the notification to lock or unlock it. ONYX automatically remembers these changes for that profile.
4. Repeat in portrait and landscape if you want different positions in each orientation.

The **Remember Overlay Status & Position** section lets you view or change the saved lock state and reset both orientation positions. Saving a position reset restores the global position for that profile. Use **Reset default overlay position** in Floating Overlay settings to reset the global positions. Switching to an unprofiled app restores the global interaction settings.

### Touch-through overlay and notification recording

1. Enable the floating overlay and allow ONYX notifications when prompted.
2. Open the notification shade and tap **Lock** on the ONYX notification.
3. Tap **Start recording** in the same notification, then return to your game. The overlay remains visible, but touches pass through to the game.
4. Tap **Stop recording** in the notification to save the session. Tap **Unlock** whenever you want to reposition the overlay or restore tap-to-record controls.

Locking and recording are independent; changing the lock state does not stop an active recording. If notifications are disabled or unavailable, use **Settings → Floating Overlay → Lock default overlay (touch-through)** (or edit the individual app profile) to change the lock state, and use the Monitor dashboard for recording controls.

> **Android compatibility:** Android 12 and later limit the opacity of non-touchable application overlay windows. ONYX applies the system's maximum permitted window opacity while locked (normally 80%), compensates background opacity where possible, and restores full window opacity when unlocked, without changing your saved background opacity. Fully opaque content may still appear dimmer because of Android's touch-through restrictions. Notification appearance and action visibility depend on Android and the device's notification shade; expand the notification if necessary.

On devices with aggressive background process management, consider setting ONYX's battery usage to **Unrestricted** for more reliable background monitoring.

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
