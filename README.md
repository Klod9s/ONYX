<div align="center">

# ONYX Performance Monitor

**Monitor. Customize. Record. Compare.**

A free, open-source performance monitor and benchmarking tool for Android, built with accuracy, efficiency and customization in mind.

[![Latest release](https://img.shields.io/github/v/release/Klod9s/ONYX?label=Latest%20release&style=for-the-badge&color=536dfe)](https://github.com/Klod9s/ONYX/releases/latest)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](#getting-started)
[![License](https://img.shields.io/badge/License-GPL--3.0--or--later-8b5cf6?style=for-the-badge)](LICENSE)

[![Shizuku](https://img.shields.io/badge/Shizuku-Supported-475569?style=flat-square)](https://shizuku.rikka.app/)
![ROOT](https://img.shields.io/badge/ROOT-Supported-475569?style=flat-square)
![WADB](https://img.shields.io/badge/Offline%20WADB-Supported-475569?style=flat-square)
![DeX](https://img.shields.io/badge/Samsung%20DeX-Shizuku%20verified-475569?style=flat-square)
[![AI-Assisted](https://img.shields.io/badge/Development-AI--Assisted-536dfe?style=flat-square)](#development--ai-transparency)
[![Downloads](https://img.shields.io/github/downloads/Klod9s/ONYX/total?style=flat-square&label=Downloads)](https://github.com/Klod9s/ONYX/releases)

**No ads · No subscriptions · No paywalls · No user tracking**

[**Download APK**](https://github.com/Klod9s/ONYX/releases/latest) · [All releases](https://github.com/Klod9s/ONYX/releases) · [Report an issue](https://github.com/Klod9s/ONYX/issues)

[First-time setup](#getting-started) · [Troubleshooting](#troubleshooting) · [Overlay Builder](#overlay-builder) · [Screenshots](#screenshots) · [Wireless ADB](#offline-wireless-adb) · [Analysis](#more-than-just-fps) · [Samsung DeX](#multi-display-support) · [Performance](#performance-by-design) · [Documentation](#documentation)

</div>

---

**Current source · v1.9.4 (build 28)** · [What changed](RELEASE_NOTES.md#onyx-performance-monitor-v194)

## Highlights

| Feature | What you can do |
| :-- | :-- |
| ⚡ **Live monitoring** | See FPS, frame times, CPU/GPU usage, temperatures, RAM and battery power in real time. |
| 🔌 **Offline Wireless ADB** | Monitor without root, Shizuku or a continuous Wi-Fi connection. Root and Shizuku are also supported. |
| 🖥️ **Samsung DeX** | Monitor supported external displays with Root, Shizuku or experimental Wireless ADB. Verified on the Galaxy S25 Ultra with Shizuku. |
| 🚀 **Lightweight native engine** | Rust/JNI-assisted sensor reads, FPS parsing and session analysis, with Java fallbacks. |
| 🕹️ **Windows emulator compatibility** | Discover custom rendering surfaces automatically; Winlator and GameNative FPS tested on Honor 400 Pro with WADB. |
| 🎨 **Overlay Builder** | Customize metrics, fonts, images and layouts. Add display and game surface resolution independently. |
| 📊 **Detailed analysis** | Understand FPS stability, jank, hitches, frame pacing, frequency residency and power efficiency. |
| ⏺️ **Recording & comparison** | Time benchmark runs, organize recordings into groups, pin two sessions to compare and export results. |
| 🔄 **Adaptive layouts** | Rotate the main app, Overlay Builder and session screens; compare charts side by side in sufficiently wide landscape windows. |
| 🎮 **Per-app profiles** | Automatically change overlay layouts, position and visibility for different apps. |
| 🐉 **Optional HYDRA companion** | Share foreground detection and let Hydra Advisor compare kernel settings at the start and end of ONYX recordings. |
| ✨ **Three UI styles** | Choose Original ONYX, Material 3 or Minimal with Light and Dark modes. |
| 🛠️ **Hardware diagnostics** | Find supported sensors, troubleshoot missing readings and reduce unnecessary sensor reads. |
| 📦 **Backup & sharing** | Back up your settings and recordings or share custom overlay layouts. |

Available readings depend on your device and access method. See the [documentation](#documentation) for details.


## Screenshots

New installations start in Minimal Light mode. Choose Original ONYX, Material 3 or Minimal in **Settings → Appearance**. All three styles offer the same monitoring features, and your floating overlay can look completely different from the app.

### Custom overlay in gameplay

A custom overlay showing live performance during gameplay.

[![Custom ONYX overlay displaying 120 FPS during Mobile Legends gameplay](screenshots/gameplay-custom-overlay.jpg)](screenshots/gameplay-custom-overlay.jpg)

<details>
<summary><b>View Classic & Strip gameplay overlays</b></summary>

**Classic** — a compact performance panel.

![Classic overlay in gameplay](screenshots/gameplay-overlay.jpeg)

**Strip** — a horizontal telemetry display.

![Strip overlay in gameplay](screenshots/gameplay-strip-overlay.jpg)

</details>

### Minimal — Dark & Light

A clean, monochrome interface with Light and Dark modes.

<div align="center">
<table>
<tr>
<td align="center" valign="top" width="33%"><b>Dark monitor</b><br><a href="screenshots/minimal-dark-monitor.jpg"><img src="screenshots/minimal-dark-monitor.jpg" alt="Dark monitor" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Light monitor</b><br><a href="screenshots/minimal-light-monitor.jpg"><img src="screenshots/minimal-light-monitor.jpg" alt="Light monitor" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Session history</b><br><a href="screenshots/minimal-sessions.jpg"><img src="screenshots/minimal-sessions.jpg" alt="Session history" width="250"></a></td>
</tr>
<tr>
<td align="center" valign="top" width="33%"><b>Dark settings</b><br><a href="screenshots/minimal-dark-settings.jpg"><img src="screenshots/minimal-dark-settings.jpg" alt="Dark settings" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Light settings</b><br><a href="screenshots/minimal-light-settings.jpg"><img src="screenshots/minimal-light-settings.jpg" alt="Light settings" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>About</b><br><a href="screenshots/minimal-about.jpg"><img src="screenshots/minimal-about.jpg" alt="About" width="250"></a></td>
</tr>
</table>
</div>

<details>
<summary><b>View Minimal analysis & overlay customization</b></summary>

<div align="center">
<table>
<tr>
<td align="center" valign="top" width="33%"><b>Session analysis</b><br><a href="screenshots/minimal-analysis.jpg"><img src="screenshots/minimal-analysis.jpg" alt="Session analysis" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Session comparison</b><br><a href="screenshots/minimal-comparison.jpg"><img src="screenshots/minimal-comparison.jpg" alt="Session comparison" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Overlay Builder</b><br><a href="screenshots/minimal-overlay-builder.jpg"><img src="screenshots/minimal-overlay-builder.jpg" alt="Overlay Builder" width="250"></a></td>
</tr>
<tr>
<td align="center" valign="top" width="33%"><b>Overlay layout gallery</b><br><a href="screenshots/minimal-overlay-gallery.jpg"><img src="screenshots/minimal-overlay-gallery.jpg" alt="Overlay layout gallery" width="250"></a></td>
</tr>
</table>
</div>

</details>

### Offline WADB

Keep monitoring even with Wi-Fi off. See the [Wireless ADB guide](#offline-wireless-adb) below.

<div align="center"><a href="screenshots/wadb-offline.jpg"><img src="screenshots/wadb-offline.jpg" alt="ONYX offline WADB monitoring" width="250"></a></div>

<details>
<summary><b>View Material 3 screenshots</b></summary>

### Material 3 — Dashboard, sessions & appearance

<div align="center">
<table>
<tr>
<td align="center" valign="top" width="33%"><b>Live monitor</b><br><a href="screenshots/material-monitor.jpg"><img src="screenshots/material-monitor.jpg" alt="Material 3 live performance dashboard" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Session history</b><br><a href="screenshots/material-sessions.jpg"><img src="screenshots/material-sessions.jpg" alt="Material 3 session history" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Appearance</b><br><a href="screenshots/material-appearance.jpg"><img src="screenshots/material-appearance.jpg" alt="UI style, accent and appearance settings" width="250"></a></td>
</tr>
</table>
</div>

### Session analysis & efficiency

<div align="center">
<table>
<tr>
<td align="center" valign="top" width="33%"><b>Session analysis</b><br><a href="screenshots/material-analysis.jpg"><img src="screenshots/material-analysis.jpg" alt="Material 3 recorded session analysis" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Session comparison</b><br><a href="screenshots/material-comparison.jpg"><img src="screenshots/material-comparison.jpg" alt="Material 3 comparison of recorded sessions" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Performance efficiency</b><br><a href="screenshots/session-efficiency.jpg"><img src="screenshots/session-efficiency.jpg" alt="Estimated session energy and performance efficiency" width="250"></a></td>
</tr>
</table>
</div>

### Customization & settings

<div align="center">
<table>
<tr>
<td align="center" valign="top" width="33%"><b>Overlay gallery</b><br><a href="screenshots/material-overlay-gallery.jpg"><img src="screenshots/material-overlay-gallery.jpg" alt="Material 3 overlay layout gallery" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Sync elements</b><br><a href="screenshots/material-sync-elements.jpg"><img src="screenshots/material-sync-elements.jpg" alt="Multi-element selection and synchronized transforms" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Per-app profiles</b><br><a href="screenshots/material-profiles.jpg"><img src="screenshots/material-profiles.jpg" alt="Material 3 per-app overlay profiles" width="250"></a></td>
</tr>
</table>
</div>

<div align="center">
<table>
<tr>
<td align="center" valign="top" width="50%"><b>Overlay settings</b><br><a href="screenshots/material-overlay-settings.jpg"><img src="screenshots/material-overlay-settings.jpg" alt="Grouped floating overlay settings" width="250"></a></td>
<td align="center" valign="top" width="50%"><b>About</b><br><a href="screenshots/material-about.jpg"><img src="screenshots/material-about.jpg" alt="Material 3 About and release information" width="250"></a></td>
</tr>
</table>
</div>

</details>

### Original ONYX interface & additional tools

<details>
<summary><b>View original ONYX screenshots and additional features</b></summary>

#### Monitor & session analysis

<div align="center">
<table>
<tr>
<td align="center" valign="top" width="33%"><b>Live monitor</b><br><a href="screenshots/monitor.jpg"><img src="screenshots/monitor.jpg" alt="Real-time hardware telemetry dashboard" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Session analysis</b><br><a href="screenshots/sessions.png"><img src="screenshots/sessions.png" alt="Recorded session analysis" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Stats comparison</b><br><a href="screenshots/stats-comparison.jpg"><img src="screenshots/stats-comparison.jpg" alt="Side-by-side statistics and percentage differences" width="250"></a></td>
</tr>
</table>
</div>

**More analysis screenshots**

<div align="center">
<table>
<tr>
<td align="center" valign="top" width="33%"><b>Charts mode</b><br><a href="screenshots/comparison.png"><img src="screenshots/comparison.png" alt="Charts mode" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Frame pacing</b><br><a href="screenshots/frame-pacing.jpg"><img src="screenshots/frame-pacing.jpg" alt="Frame pacing summary with 1% lows, hitches and jank" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Frequency residency</b><br><a href="screenshots/frequency-residency.jpg"><img src="screenshots/frequency-residency.jpg" alt="CPU cluster frequency residency comparison" width="250"></a></td>
</tr>
</table>
</div>


#### Design your own overlay

<div align="center">
<table>
<tr>
<td align="center" valign="top" width="33%"><b>Overlay Builder</b><br><a href="screenshots/overlay-builder.jpg"><img src="screenshots/overlay-builder.jpg" alt="Custom layout editor with neon frame and image background" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Layout gallery</b><br><a href="screenshots/overlay-gallery.jpg"><img src="screenshots/overlay-gallery.jpg" alt="Built-in and saved custom overlay layouts" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Polygonal lasso</b><br><a href="screenshots/background-lasso.jpg"><img src="screenshots/background-lasso.jpg" alt="Non-destructive background cutout editing" width="250"></a></td>
</tr>
</table>
</div>

**Per-app profiles, appearance & fonts**

<div align="center">
<table>
<tr>
<td align="center" valign="top" width="33%"><b>Per-app profiles</b><br><a href="screenshots/per-app-profiles.jpg"><img src="screenshots/per-app-profiles.jpg" alt="Per-app profiles" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Profile editor</b><br><a href="screenshots/profile-editor.jpg"><img src="screenshots/profile-editor.jpg" alt="Per-app visibility and interaction controls" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Overlay settings</b><br><a href="screenshots/overlay-settings.jpg"><img src="screenshots/overlay-settings.jpg" alt="Full opacity mode and custom layout settings" width="250"></a></td>
</tr>
</table>
</div>

<div align="center">
<table>
<tr>
<td align="center" valign="top" width="50%"><b>Custom fonts</b><br><a href="screenshots/overlay-fonts.jpg"><img src="screenshots/overlay-fonts.jpg" alt="Custom fonts" width="250"></a></td>
<td align="center" valign="top" width="50%"><b>Appearance</b><br><a href="screenshots/appearance.png"><img src="screenshots/appearance.png" alt="Appearance" width="250"></a></td>
</tr>
</table>
</div>


**Backup, diagnostics & updates**

<div align="center">
<table>
<tr>
<td align="center" valign="top" width="33%"><b>Backup & restore</b><br><a href="screenshots/backup-restore.jpg"><img src="screenshots/backup-restore.jpg" alt="Backup & restore" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>Hardware diagnostics</b><br><a href="screenshots/hardware-diagnostics.jpg"><img src="screenshots/hardware-diagnostics.jpg" alt="Hardware diagnostics" width="250"></a></td>
<td align="center" valign="top" width="33%"><b>About & updates</b><br><a href="screenshots/about.jpg"><img src="screenshots/about.jpg" alt="About & updates" width="250"></a></td>
</tr>
</table>
</div>


</details>

<sub>Click any gallery screenshot to view it at full size. Screenshots may show development builds and illustrative session data.</sub>

## Getting started

**Requirements:** Android 8.0+ (Android 14+ recommended), a supported access method, and permission to display over other apps. Built-in Wireless ADB requires Android 11+. Allow notifications for pairing, overlay controls and recording controls.

> [!TIP]
> **Recommended first-time setup:** Install → connect an access method → Device Check → Test & Prune Sensor Paths → Device Check again → customize your overlay → record a test session.

### 1. Install and connect

Download the official APK from [GitHub Releases](https://github.com/Klod9s/ONYX/releases/latest). Open ONYX and choose an access method on the **Monitor** tab. Allow the requested permissions, including **Display over other apps** when enabling the floating overlay.

| Access method | How to start | When to choose it |
| :-- | :-- | :-- |
| **Root** | Select Root and approve the request in your root manager. | Already rooted; often the widest hardware access. |
| **Shizuku** | Install and start [Shizuku](https://shizuku.rikka.app/), select Shizuku in ONYX, then authorize ONYX. | Non-root monitoring with an existing Shizuku setup. |
| **WADB** | Select Wireless ADB, pair and start the helper using the [guide below](#offline-wireless-adb). | Non-root monitoring without installing Shizuku; Android 11+. |

Wait until the selected access method is connected. Root, Shizuku and WADB may expose different metrics on the same phone. Root is not required, and rooting a phone just for ONYX is unnecessary.

### 2. Check device compatibility and prune sensor paths

Open **Settings → Advanced**. Follow these steps in order, using the same access method throughout:

| Step | Action | Why |
| :-- | :-- | :-- |
| **1 · Check** | Under **Device Check**, tap **Check This Device**. Note or screenshot the results. | Establish which readings work before pruning. |
| **2 · Prune** | Under **Hardware Path Scan**, tap **Test & Prune Sensor Paths** and wait for completion. | Save validated sensor paths and avoid repeatedly reading dead or unusable paths. |
| **3 · Recheck** | Tap **Check This Device** again. Compare with your first result. | Verify previously supported metrics are still available. |

- ✓ **Supported:** ONYX obtained a valid reading.
- ● **Not tested:** The check could not confirm this metric in the current situation. Frame pacing needs an actively rendering game and a test recording.
- – **Not available:** The reading could not be obtained with the current device, ROM, kernel, access mode or workload.

> [!IMPORTANT]
> Pruning is optional and read-only: ONYX saves a local list of working paths; it never deletes or modifies kernel sensor files. A sensor that is asleep or temporarily unreadable can be missed during a scan. If a previously working metric disappears after pruning, tap **Reset Default Paths**, check again and retry the scan when the relevant hardware is active. Resetting paths does not delete your recordings or other settings.

Check GPU readings during normal use and in a game, since some GPU drivers expose usable values only while active. If WADB is reconnecting, wait until it is ready before checking. Repeat the check/prune/recheck process separately for each access method you use, and after a ROM or kernel change if readings change.

### 3. Keep the overlay running

If the overlay disappears when leaving ONYX, opening a game or switching apps, go to **Settings → Advanced → Background Activity → Open Battery Settings**. This opens Android's app information screen.

1. Open the battery or app battery usage section and choose **Unrestricted** (or your ROM's equivalent, such as **No restrictions** or **Allow background activity**).
2. On ROMs with additional background controls, allow background operation or auto-start for ONYX if needed. If you use Shizuku, check its background settings too.
3. Allow ONYX to display over other apps and keep its notifications enabled for easy recording and lock controls.
4. Return to ONYX, enable the overlay on the Monitor tab and test it in another app.

Android and OEM settings vary. Some apps block overlays for security; battery exemptions cannot override that restriction. Unrestricted battery usage does not make ONYX poll continuously when no monitoring is needed.

### 4. Build your own overlay

Classic and Strip are ready-made layouts. They intentionally show only a selection of metrics. **If a stat you want is missing from the normal overlay switches, add it in Overlay Builder instead.**

1. Open **Settings → Floating Overlay → Layout & size → Open Overlay Builder**.
2. Create a new custom layout, or duplicate Classic/Strip as a starting point.
3. Tap **+ Element → Metrics**. Choose the stat you want. Use search to find a particular element.
4. Drag and resize elements on the canvas; select an element to change its styling. Use **Sync move / scale** for multiple elements.
5. Save the layout and select it in **Overlay Style**. Turn on the floating overlay to see live readings.

| Want to display… | Add in the builder |
| :-- | :-- |
| FPS, smoothness | FPS, frametime, frametime graph |
| CPU details | Individual CPU core usage and frequency (choose cores in the combined picker) |
| GPU details | GPU usage and frequency, GPU temperature where available |
| Battery | Power (W), signed current (mA), battery level and temperature |
| Other readings | RAM, screen refresh rate (Hz), internet latency, display and surface resolution (experimental) |
| Appearance | Custom text, icons, separators, recording indicator, backgrounds and frames |

Custom layouts have their own metric selection, colors and element styling. Classic/Strip switches do not add or remove elements from custom layouts. A stat can be added to a layout even if it cannot produce a reading on your device; unavailable metrics show a placeholder rather than invented data. See the [Overlay Builder feature guide](#overlay-builder) for more controls.

### 5. Use ONYX in games

- Enable the overlay on the **Monitor** tab. Drag it somewhere convenient while unlocked.
- Lock it using the ONYX notification to make gameplay touches pass through. You can start and stop recording from the same notification while locked.
- To toggle the overlay without opening ONYX, edit your Android Quick Settings tiles and add **ONYX Overlay**.
- For game-specific layouts, open **Settings → Per-app Overlay Profiles**, add an app, select its style or hide the overlay for it. Positions and lock states are remembered separately for each profile.
- **Auto-start overlay** starts the overlay when the selected app comes to the foreground. The app that starts the overlay determines **Keep running** for that run. Switching between auto-start apps keeps the same overlay. When you leave them, it stays on only if the starting app had **Keep running** enabled. **Hide overlay** still hides the window for that app. Manually hiding the overlay suppresses auto-start until ONYX detects another foreground app. Automatic starts do not start a benchmark.
- Auto-start needs Android 12 or newer, overlay permission, and task events through Root, Shizuku or Wireless ADB. Leave structured foreground lookup, task change listener and eager foreground refresh enabled. Standby requires at least one profile with both **Show overlay** and **Auto-start overlay** enabled. ONYX shows a notification while waiting. Use the notification to pause until ONYX opens again. After a reboot, ONYX resumes watching after unlock if an eligible profile is enabled. The selected backend must be available. Android or vendor startup restrictions may delay recovery. After Force stop, reopen ONYX. Waiting rechecks focus on the existing six-second listener renewal, suspends on screen-off and uses no FPS or sensor sampling. No Usage Access or Accessibility permission is required.
- The smooth frame-time graph plots the longest new measured interval per update. The line stops at the graph ceiling (Classic 50 ms, Strip 20 ms, custom 20 or 50 ms). The label shows the full peak while the graph is visible and the recent average when hidden.
- In **Settings → Floating overlay → Polling**, choose a **Polling rate** of 250 ms, 500 ms, 1 s or 2 s. Under **Apply to**, check the live metrics to change. Unchecked metrics keep their usual timing. **Default** restores normal timing for all metrics and remembers your selections. Sensor availability and timing vary by device. With FPS polling selected and the graph visible, ONYX reports the frame rate across the measured intervals in each update and plots the longest one. A single spike can leave rounded FPS unchanged. The graph and frame capture still read timestamps at intervals of up to 500 ms to avoid losing spikes. Recording rows retain their base schedule.

### 6. Record, analyze and compare

1. Under **Settings → Data and Analysis → Data Collection**, select the metrics you want saved. Overlay visibility and recording data collection are independent.
2. Start recording from the overlay notification or Monitor. For a timed run, open the arrow next to **Overlay** in Monitor and choose **Benchmark**. You can start the timer manually after loading the game.
3. Stop recording and open the **Sessions** tab. Select a recording to inspect charts, frame pacing and available hardware/power data.
4. Hold or swipe left on the first recording, tap a second, then choose **Compare**. Use **Charts Mode** for trends or **Stats Mode** for numerical differences. Rename sessions for easy identification and export CSV files or PNG analysis images as needed.

After repeated misses from SurfaceFlinger, ONYX can estimate Android UI FPS using `gfxinfo` on a single display. Monitor shows **GFXINFO EST.** with Root, Shizuku or Wireless ADB. This can help when scrolling in apps on phones such as iQOO. Games and video can render separately from the UI. ONYX excludes these estimates from session statistics and returns to SurfaceFlinger when available.

For fair comparisons, use the same game scene, graphics settings, duration and collection options. Match the access method when possible and pay attention to temperature, FPS source and data coverage. Screen refresh rate is not game FPS.

### 7. Keep your setup and check for updates

Use **Settings → Backup & Restore** to export a configuration backup (.onyxbackup), optionally including recordings. Stop recording and turn off the overlay before restoring. Use the builder's **Export layout** to share just one custom layout (.onyx). Backups do not transfer access permissions or device-specific hardware path profiles.

The **About** tab shows your installed version and available GitHub updates. Download and install official updates using the same signing key; don't uninstall first unless necessary, as uninstalling removes local app data.

<details>
<summary><b>Device compatibility and background restrictions</b></summary>

**MediaTek / Shizuku compatibility:** On affected MediaTek (MTK) devices running Android 16, Shizuku 13.6.0 may fail to expose certain hardware metrics. This is a Shizuku/device compatibility issue rather than an ONYX-specific monitoring issue. If affected, try Shizuku 13.5.4, restart the Shizuku service, and reconnect ONYX. Alternatively, try ONYX's built-in Wireless ADB access.

See [Keep the overlay running](#3-keep-the-overlay-running) for the recommended background settings.

</details>

### Offline Wireless ADB

Pair once, start the helper, then turn off Wi-Fi and Wireless debugging if you want. **USB debugging must stay enabled. No cable or computer is required.**

1. Enable Developer options and Wireless debugging while connected to Wi-Fi.
2. Select WADB on the Monitor tab and tap **Pair**.
3. Open Android's **Pair device with pairing code** screen. Keep the dialog open, pull down notifications and enter the six-digit code in ONYX's pairing notification. On supported devices the prompt appears automatically when the pairing service is found.
4. Enable USB debugging manually or approve ONYX's request.
5. Tap **Start** and wait until the helper is ready before turning off Wi-Fi or Wireless debugging.
6. Tap **Stop** to end the helper, or disable USB debugging. Pairing is saved for next time.

Optional auto-start can turn on Wireless debugging when needed. It requires your permission and does not automatically re-enable USB debugging. Pairing uses a temporary foreground notification service, not an always-running pairing service. If Do Not Disturb suppresses the popup, expand the notification shade or check the Wireless ADB pairing notification channel in Android settings.

<details>
<summary><b>Advanced WADB setup, permissions and recovery</b></summary>

**Optional automatic startup:** Enable auto-start in the advanced (⋯) menu to let ONYX turn on Wireless debugging when starting or recovering active WADB monitoring. This requires explicit consent and the optional broad Android `WRITE_SECURE_SETTINGS` development permission, granted via the paired connection. USB debugging must already be enabled. ONYX never automatically re-enables USB debugging. Disable auto-start from the same menu or use manual startup if Android blocks the setting.

Wireless ADB uses Android's local encrypted ADB connection for setup, then closes the transport after verifying the local shell-UID Binder helper. The helper can remain idle between monitoring sessions and access-mode changes and, on compatible devices, reattach when ONYX or the overlay is restarted. It stops on explicit shutdown or detected USB debugging revocation; reboot, force-stop, process restrictions or OEM background policies may require a fresh connection. If persistent reattachment is unsupported, ONYX falls back to an owner-bound helper. Pairing credentials are stored locally; use **Reset pairing** after stopping the helper to remove ONYX's saved identity and connection information. Grant local-network access if Android requests it. If discovery fails, check Wi-Fi and Wireless debugging, then retry pairing.

> Keep USB debugging enabled during use. To revoke access, stop the helper or disable USB debugging in Android settings. Authenticated USB debugging disable callbacks provide prompt shutdown where available; a read-only watchdog remains the fallback. OEM suspension can delay detection. Persistence and offline behavior may vary by device.
>
> Wireless ADB is optional. Live external-display monitoring is implemented experimentally; actual Samsung DeX testing with WADB is still pending. Shizuku is the hardware-verified DeX option. Available metrics depend on the device and shell permissions.

</details>

<details>
<summary><b>Overlay interaction and recording controls</b></summary>

### Choose how your overlay interacts

| Mode | Behavior |
| :-- | :-- |
| **Unlocked** | Drag to reposition and tap to control recording. Custom layouts can define an independent interaction area. |
| **Locked (touch-through)** | Prevent accidental overlay interaction and let gameplay touches pass through. |
| **Full opacity** | Entire overlay receives touches at full window opacity; locking and independent touch areas are unavailable. |

You can start or stop recording independently of the lock state using the ongoing notification. Android may limit the opacity of non-touchable overlay windows.

</details>


## Troubleshooting

Having trouble with ONYX? Find your problem below and try the suggested fix.

| Problem | What to do |
| :-- | :-- |
| **Overlay keeps disappearing** | Go to **Settings → Advanced → Open Battery Settings** and set ONYX's battery usage to **Unrestricted**. Make sure overlay permission is allowed and your selected access method is still running. Also check that the app isn't set to Hide in your per-app profiles. |
| **Can't move the overlay** | Open the notification shade and tap **Unlock** on the ONYX notification. |
| **Can't find a stat in overlay settings** | Open **Overlay Builder → + Element → Metrics** and add it to a custom layout. See [how to build an overlay](#4-build-your-own-overlay). |
| **GPU usage or frequency shows --** | Open a game, then try **Device Check → Test & Prune Sensor Paths → Device Check**. If it still doesn't work, try another access method if available. Some phones don't expose GPU readings without root. |
| **A stat stopped working after pruning** | Tap **Reset Default Paths** in Hardware Path Scan. Run Device Check again, then try pruning while the affected hardware is active. |
| **FPS is missing or incorrect** | Make sure Root, Shizuku or WADB is connected. Open a game and check again. If it still looks wrong, use FPS Diagnostics. Game FPS and screen refresh rate (Hz) are different. |
| **Frame pacing says Not tested** | Start a short recording while playing a game, stop it and check the session. Some devices cannot provide individual frame times. |
| **WADB pairing popup doesn't appear** | Enable ONYX notifications, Wi-Fi and Wireless debugging. Open Android's pairing-code dialog and pull down the notification shade to enter the code. If needed, allow popups for the pairing notification in Android settings or retry pairing. |
| **WADB stops working when Wi-Fi is off** | Keep **USB debugging** enabled. Before turning off Wi-Fi, wait until WADB is ready. If it disconnects, turn Wi-Fi and Wireless debugging back on and use Start or Retry connection. |
| **Battery power is too high or too low** | Follow the [battery reading fix](#battery-current-calibration) below. |
| **A stat is missing from a recorded session** | Go to **Settings → Data and Analysis → Data Collection** and enable the stat before recording. Use Device Check to make sure it is supported. |
| **Overlay is on the wrong screen** | Go to **Settings → Floating Overlay → Overlay display** and choose Automatic or the correct display. For Samsung DeX, Shizuku is verified; Root is supported and WADB is experimental. |

> **Still seeing -- instead of a number?** It means ONYX couldn't read that stat, not that its value is zero. Some stats are unavailable on certain phones or access methods. Some apps also block overlays.

### Battery current calibration

If the battery power (W) looks unusually high or low:

1. Go to **Settings → Advanced → Battery Current Units**.
2. Set both **BatteryManager** and **Sysfs** to **Automatic**.
3. Tap **Reset Automatic Calibration**.
4. Keep ONYX open for a while. Let it learn without repeatedly plugging and unplugging the charger. Detection can take longer than 10 seconds.
5. Check your battery readings again.

If the readings still look wrong and you know the correct current unit for your phone, choose **Microamps (µA)** or **Milliamps (mA)** manually for the affected source. Otherwise, leave it on Automatic and report the issue.

**Note:** Negative current means the battery is discharging; positive current means it is charging. Battery power is for the whole phone, not just the CPU or GPU. "Not confirmed yet" doesn't necessarily mean your readings are wrong.

### Still having a problem?

Open **Settings → Advanced** and use the relevant tool:

| Issue | Diagnostic tool |
| :-- | :-- |
| Missing or incorrect hardware readings | **Hardware Diagnostics → Generate Diagnostic Report** |
| Missing or incorrect FPS | **Diagnostics → FPS Diagnostics** |
| Overlay or external display problems | **Diagnostics → Display Diagnostics** |

[Report the issue on GitHub](https://github.com/Klod9s/ONYX/issues). Include your phone model, Android/ROM version, ONYX version, access method (Root, Shizuku or WADB), and a description of the problem. If it happened after pruning, include the before/after Device Check results. Review diagnostic reports before sharing them.

## Overlay Builder

### Display and surface resolution (experimental)

In **+ Element → Metrics**, add either reading to a custom layout. Both start disabled. Each has its own prefix, position, size, alignment, font styling and color. Assign the layout to a game through Overlay Profiles as usual.

| Reading | Example | What it measures |
| --- | --- | --- |
| Display Resolution | DISP 1920 × 1080 | Android pixel dimensions of the display hosting the overlay. Follows rotation and display changes in every access mode. |
| Surface Resolution | RES 1280 × 720 | Dimensions of a visible game SurfaceView buffer submitted to Android. Requires a compatible Root, Shizuku or Wireless ADB helper. |

**RES describes the submitted buffer.** Games can render at a lower internal resolution and upscale before submission. Matching DISP and RES cannot prove native internal rendering. A smaller buffer can also be normal in a window or split screen. For example, in a phone test, Genshin Impact submitted the same 2119 × 979 buffer at both Lowest and Highest on a 2772 × 1280 display. Mobile Legends showed a change in RES when its resolution setting changed. Results vary by game and device.

For DeX, select the external display for the overlay and focus the game there. ONYX checks the display’s layer stack and uses the current FPS layer ID when available. Without an ID it requires a unique matching visible SurfaceView. Unsupported formats, missing permissions, ambiguous layers and unverified displays show **N/A**. Android-only monitoring can still show DISP.

RES requests a bounded layer snapshot on a target change and rechecks a stable target about every five seconds during sampling. A change can take another sample to appear. Failed reads back off. The readings are overlay-only and do not change recordings. Open **Settings → Advanced → Diagnostics → FPS Diagnostics** for a one-time check of the selected display. [Testing status and benchmark procedure](experiments/resolution/README.md) · [Issue #11](https://github.com/Klod9s/ONYX/issues/11)

### Custom layouts

Add **Session duration** from the Overlay Builder metric picker to display the active recording's elapsed time (MM:SS, automatically expanding to HH:MM:SS after one hour). It is optional, supports normal text styling, and resets to zero when idle.

Build an overlay that looks and works the way you want, from a simple FPS counter to a complete hardware monitoring panel.

- Freely position, resize and style individual metrics.
- Add custom fonts, images, frames, icons, labels and separators.
- Crop and resize images, or erase parts of a background.
- Show individual CPU core readings, a frame-time graph, battery current, screen refresh rate and internet latency.
- Move and scale multiple elements together, with grid guides, snapping, zoom, undo and redo.
- Save up to five custom layouts, share them as `.onyx` files and assign different layouts to different apps.

Open **Settings → Floating Overlay → Layout & size → Open Overlay Builder** to get started. Tap **+ Element → Metrics** to add readings not included in the built-in overlays. [Step-by-step setup](#4-build-your-own-overlay).

<details>
<summary><b>Advanced Overlay Builder controls</b></summary>

| Element & canvas controls | Image & appearance tools |
| :-- | :-- |
| FPS, frametime graph, battery power/current and hardware metrics | Solid, transparent or image backgrounds |
| Individual CPU core usage, frequency and labels | Optional internet latency element |
| Custom labels, separators, icons and fonts | Importable frames and borders |
| Independent interaction area | Automatic background fitting to frame silhouettes |
| Adjustable recording and idle indicators | Non-destructive shape eraser and polygonal lasso |
| Grid guides, 5 dp snapping, up to 400% zoom | Precision magnifier, image resizing and hue adjustment |
| Drag, resize, duplicate, undo and redo | Independent colors, opacity and text styles |
| Select elements from a list or directly on the preview | Reuse element colors for a consistent palette |

**Create → Customize → Save → Share**

Export layouts as `.onyx` files, optionally including your custom font. Import them on another device or assign different layouts to different games.

Open **Settings → Floating Overlay → Open Overlay Builder** to get started.

**Screen refresh rate:** Add Screen refresh rate under **Add element → Metrics** to show the refresh rate Android reports for the overlay's target display, rounded to whole Hz. It follows display changes without extra hardware polling. This is not game FPS or a direct measurement of physical panel scanout.

**Battery current:** Add the independent Battery current element under **Add element → Metrics**. It displays signed current in mA (negative when discharging, positive when charging), supports custom styling, and reuses existing calibrated battery readings without an extra polling loop. Unavailable readings display `-- mA`.

</details>


## More than just FPS

Record a gaming session and see how your device performed, where it struggled and how much power it used.

| Category | Available information |
| :-- | :-- |
| **FPS & smoothness** | Average FPS, 1% frame lows, worst 1% lows, FPS stability, average frame time, frame-time variation, hitches, jank, big jank and capture gaps. |
| **Hardware** | Individual CPU core usage and clock speeds, GPU usage and clock speeds, CPU/GPU/SoC temperatures and RAM usage. |
| **Power & efficiency** | Battery level, current, voltage, power, temperature, estimated energy use, FPS per watt and energy per frame. |
| **Advanced analysis** | CPU/GPU frequency residency, thermal-throttling indicators, recording metadata and FPS source information. |

- Inspect individual readings using interactive charts.
- Compare two sessions in **Charts Mode** or **Stats Mode**.
- Export recordings as CSV and session analysis as PNG.

Under **Data and analysis**, enable **Frame pacing & individual frame times** to save individual intervals in recordings and timed benchmarks. **Show frametime graph** controls chart visibility independently. Compatible older CSVs work too. AVG, MIN and MAX use all valid recorded intervals. Hold or drag to inspect the slowest frame in a column. The elapsed-time axis estimates frame positions from each batch timestamp and its recorded intervals. Older CSVs with coarse timestamps have less precise alignment. Amber marks a break in capture.

Frame-pacing statistics require individual frame timestamps. Some hardware readings may not be available on every device. Power efficiency estimates describe whole-device battery discharge, not CPU or GPU power alone.

See [Session recording, analysis & metric definitions](#documentation) for the exact calculations and measurement limitations.


## Multi-display support

ONYX can monitor games on external displays, including Samsung DeX.

- Select a display automatically or manually.
- Move the overlay between displays and keep separate overlay positions.
- Record performance while switching displays.

| Access method | External-display support |
| :-- | :-- |
| **Shizuku** | Verified on Galaxy S25 Ultra (Android 17, Samsung DeX). |
| **Root** | Implemented; virtual-display regression tested, actual Samsung DeX hardware verification pending. |
| **Wireless ADB** | Experimental; display-scoped foreground and FPS monitoring implemented. Normal phone monitoring tested; actual Samsung DeX hardware verification pending. |

WADB uses display-scoped foreground queries with task-event refresh where supported, plus periodic verification and scoped fallback polling. Actual external-display switching, recovery and recording still require Samsung DeX hardware validation.

Open **Settings → Floating Overlay → Overlay display** to choose a display.

<details>
<summary><b>DeX test details and troubleshooting</b></summary>

Development-device regression testing passed with ROOT and Shizuku, including scrcpy virtual displays. Samsung DeX FPS monitoring is confirmed on a **Galaxy S25 Ultra (Android 17, Shizuku)** with a 1920 × 1080, 60 Hz external display. Both direct Binder and legacy latency queries returned valid, advancing presentation timestamps from the game's verified external-display BLAST layer; the scoped frame counter also advanced. This confirms frame-level data retrieval, not every recording, migration or device scenario. Wired and wireless DeX behavior may vary by device and Android/One UI version.

If FPS is unavailable or incorrect, use **Settings → Advanced → Diagnostics → FPS Diagnostics** to generate a display-specific report while the affected game is focused. Review the report before attaching it to a [GitHub issue](https://github.com/Klod9s/ONYX/issues), together with your device model, Android/One UI version, access method and wired/wireless DeX setup.

</details>


## Emulator compatibility

ONYX measures frames presented by Android rendering surfaces, including custom descendants of an app's SurfaceView. Winlator and GameNative FPS detection were tested using WADB on an Honor 400 Pro. Compatibility can vary by emulator, renderer, device and game. Reported FPS represents presented Android frames, which may differ from the Windows game's internal render rate. If FPS is unavailable, generate an FPS diagnostic report while the game is running.

## HYDRA companion integration

[HYDRA](https://github.com/Klod9s/HYDRA) is an independent, root-only kernel manager. ONYX works normally without HYDRA, and does not require root when used with Shizuku or WADB.

Install compatible signed builds under the same Android user to enable these features.

- **Kernel snapshots:** When you start or stop recording from the dashboard or overlay, ONYX sends Hydra a recording ID and timestamp. Hydra can wake on demand to read the current kernel settings. Grant root to Hydra once. Automatic profiles are optional.
- **Review a recording:** Open the original ONYX session in **Hydra → Advisor → Kernel configuration**. Compare the start, end and current settings. A missed snapshot leaves the recording intact. Matching start and end settings cannot rule out changes during the session.
- **Shared session history:** Advisor reads recordings on demand through a protected, read-only provider. ONYX keeps the recordings. Hydra keeps the kernel snapshots private. Exported CSVs contain the recording ID, and importing a CSV does not restore snapshots.
- **Shared foreground detection:** When HYDRA automatic profiles and eligible ONYX monitoring are active, ONYX can reuse authenticated HYDRA foreground observations and suspend redundant local foreground queries. FPS measurement, overlay configuration, telemetry and recording remain independent.
- **Safe fallback:** ONYX restores independent detection if HYDRA stops, the Binder connection dies, observations become stale or the display is unsupported. A bounded 150 ms ownership grace applies only to explicitly classified fullscreen transition races, not to screen locks or general invalid observations.
- **No required companion:** ONYX never starts HYDRA simply to share foreground information, and the integration does not add another persistent detector or grant additional hardware access.

Root + Root integration passed development-device tests for rapid switching, profile delay/restoration, force-stop fallback and reconnection; screen lock/unlock and session recording were also verified by the tester. Shizuku and WADB companion sharing, redundant listener release, fallback and reconnection also passed development-device testing. DeX and other external-display monitoring retain independent detection. Companion sharing requires matching or explicitly trusted signing certificates and platform-supported permissions. Official ONYX and HYDRA builds retain their own signing keys; separate-key sharing requires Android 12 or newer.

See the [v1.9.2 release notes](RELEASE_NOTES.md#onyx-performance-monitor-v192) and [companion signing guide](COMPANION_SIGNING.md).

## Performance by design

A performance monitor should have as little impact as possible on the performance it measures.

ONYX collects only the readings it needs, avoids repeated sensor reads, reduces unnecessary screen updates and pauses sampling when the screen is off. It uses several FPS detection methods to improve compatibility and reports unavailable readings instead of substituting the screen's refresh rate for game FPS.

### Native performance improvements (v1.8.4)

ONYX now uses a hybrid Java and Rust/JNI engine on supported ARM devices. Native code accelerates selected hot paths while Java fallbacks preserve compatibility where native acceleration is unavailable.

- **Lower monitoring overhead:** cached sensor file handles, batched CPU and selected hardware reads, and fewer redundant metric and foreground requests.
- **Faster FPS parsing:** streaming SurfaceFlinger processing avoids unnecessary full-dump allocations.
- **Faster session analysis:** primitive frame data, optimized CSV summaries and percentile calculations reduce loading work and memory allocations.
- **Smoother UI:** reduced redundant overlay refreshes and more efficient loading of large recordings.
- **Broader FPS compatibility:** on-demand rendering-child discovery can locate custom game surfaces that omit the foreground package name, without changing the normal successful FPS path.

Early development comparisons against v1.8.3 showed lower combined app/helper CPU usage and memory use in tested configurations, and noticeably faster large-session loading. Results vary with enabled metrics, access mode, sensor pruning and workload. **Controlled CPU, RAM and battery comparisons for newer builds remain pending; no fixed percentage reduction is claimed.**

### Optional shared foreground detection (v1.9.0)

When both ONYX and HYDRA are active in an eligible configuration, ONYX can reuse HYDRA's existing foreground detector rather than maintain duplicate foreground lookups. The shared source is event-driven and uses the existing helper lifecycle, with authenticated observations and automatic independent fallback. Root-mode development logs showed zero counted local queries during valid shared leases; this is functional evidence, not a controlled CPU or battery comparison.

### Responsiveness and stability improvements (v1.9.1)

- Shared FPS scheduling across Root, Shizuku and Wireless ADB: faster pending-counter follow-ups, active foreground verification and immediate worker wake-up on confirmed app changes.
- Event-driven overlay refresh with a 250 ms minimum render interval and a one-second visible safety refresh; idle monitoring and hidden-overlay recovery retain their slower cadences.
- Further native-assisted session summaries, CSV handling, recording recovery and metric caching improvements.
- Validated battery temperature sysfs readings with automatic fallback on unsupported devices.

The faster scheduling can increase some active polling and rendering work. Controlled power measurements for v1.9.1 remain pending; the historical battery results below are not current-version measurements.

See the [v1.9.1 release notes](RELEASE_NOTES.md#onyx-performance-monitor-v191).

### Historical battery overhead (v1.8.1)

**Previous development build: 16–24 mA of additional average current draw during idle monitoring with session recording enabled.**

These measurements predate the native optimization overhaul and are retained for historical reference, not presented as results for newer versions.

Measured on the development test device using DevCheck's battery charge counter. Each run lasted 30 minutes with the phone idle. The baseline had no active ONYX monitoring. All three active runs included session recording.

| Access method | Start → end (mAh) | Charge used | Average current | Additional current vs. baseline |
| :-- | --: | --: | --: | --: |
| No monitoring | 6,712 → 6,621 | 91 mAh | 182 mA | — |
| ROOT + recording | 6,503 → 6,404 | 99 mAh | 198 mA | **+16 mA** |
| Shizuku + recording | 6,282 → 6,179 | 103 mAh | 206 mA | **+24 mA** |
| Wireless ADB + recording | 6,615 → 6,516 | 99 mAh | 198 mA | **+16 mA** |

For a 5,000 mAh battery, this measured extra current corresponds to roughly **0.32% (ROOT/WADB) to 0.48% (Shizuku) of battery capacity per hour**, assuming the same idle overhead.

**ROOT collected more data at the same or lower measured overhead.** On this test device, ROOT could read GPU usage and GPU frequency, while Shizuku and Wireless ADB could not access those two readings. ROOT matched WADB's additional current draw and used less than Shizuku despite collecting the additional GPU metrics. This makes ROOT particularly efficient for the available telemetry on this device. GPU metric availability varies by device and access permissions, and the three modes did not have identical sensor coverage.

<sub>Tested on a development build of ONYX v1.8.1 using DevCheck's battery charge counter, with one 30-minute idle run per mode. Actual battery consumption may vary depending on the device, workload and enabled metrics.</sub>

<details>
<summary><b>Technical optimizations</b></summary>

| Layer | Optimization |
| :-- | :-- |
| **FPS & foreground detection** | Verified direct Binder transports, structured queries, adaptive polling, event-driven refresh where supported, native streaming parsing, bounded custom rendering-child discovery and periodic display-composition revalidation. |
| **Hardware sampling** | Collect only demanded metrics at independent acquisition intervals; reuse battery and thermal-status events and sensor reads within an acquisition; cache native sensor handles and batch supported reads; optionally prune unsupported hardware paths. |
| **Rendering** | Event-driven overlay refresh and window recovery, with bounded safety checks. Reuse render snapshots, formatted text, primitive graph history, graph paths, decoded images and frame masks. Skip unchanged metric publications and mirror dashboard samples on publication. |
| **Recording** | Reuse sample and CSV buffers and collection masks, serialize frame intervals directly, batch writes and recover complete records after interrupted saves. |
| **Session analysis** | Native-assisted CSV summaries and frame-pacing statistics, primitive frame data and efficient percentile selection, with Java fallback. |
| **Lifecycle** | Persistent privileged helpers, bounded retries, idle-aware FPS waits, lazy preview loading and screen-off sampling suspension. Offline WADB metric lanes isolate hardware reads from FPS and foreground requests. Network-aware latency probing, access/profile events and device-check completion callbacks avoid redundant polling. |

<sub>Available optimizations depend on Android version, privileges and device compatibility. Numerical power and CPU overhead comparisons require controlled, reproducible tests.</sub>

</details>


## Tested devices

ONYX has been tested on the following devices and environments:

- **Redmi Turbo 4 Pro** — Android 16 / Android 17
- **Samsung Galaxy S25 Ultra** — Android 17
- **Honor 400 Pro** — Android 16 / Android 17
- **Honor 200** — Android 16
- **Lenovo Legion Y70 (2026)** — Android 16 / Android 17
- **iQOO Neo 10r** — Android 16 / Android 17 
- **iQOO Z9x** — Android 14
- **Motorola Moto G75**

## Documentation

Expand any section for full feature descriptions, metric formulas, compatibility information and technical details.

<details>
<summary><b>📡 Live metrics, overlay controls & per-app profiles</b></summary>

### Live performance monitoring
- **FPS monitoring** with multiple detection methods and fallbacks, including SurfaceFlinger BLAST frame latency, SurfaceFlinger layer latency, SurfaceFlinger frame counters, and TimeStats.
- **Foreground-app detection** with ROOT, Shizuku and Wireless ADB, including direct Binder lookup, structured foreground queries and event-driven refresh where supported.
- Direct Binder FPS transports use verification and compatibility fallbacks to reduce repeated command execution.
- **Frame pacing** based on individual frame presentation timestamps when available, including frametime, frame-time variation, and hitch detection.
- **CPU telemetry** with per-core utilization and frequency for up to 10 CPU cores, plus CPU temperature when exposed by the device.
- **GPU telemetry** with utilization, frequency, and temperature when supported. Expanded frequency discovery and parsing for MediaTek, Mali, Xclipse, PowerVR, Tegra and OMAP interfaces.
- **SoC temperature** from a dedicated sensor where available, with a clearly labeled estimated CPU/GPU hotspot fallback. Recorded values retain their source; measured and estimated readings are distinguished in analysis, comparison and CSV exports.
- **Memory monitoring** with RAM usage, including a percentage or GB display option for the floating overlay.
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
- **Auto-hide:** hide the overlay on selected apps and avoid collecting metrics needed only by the hidden overlay. Active session recording continues according to its collection settings while the screen is on.
- **Full opacity mode:** use the whole overlay as the touch area at full window opacity. Touch-through locking and independent interaction areas are unavailable in this mode; the saved lock preference is retained for use when leaving this mode. Each app profile can inherit the global setting or select its own interaction mode.

Per-app profiles and auto-hide require a supported privileged access method for foreground-app detection. Wireless ADB is tested on the default phone display; external-display behavior is experimental.



### Per-app overlay profiles

1. Open **Settings → Per-app Overlay Profiles** and add the desired app or game.
2. Choose Show or Hide overlay, select its overlay style, font, and applicable settings, then save the profile. Choose whether interaction mode inherits the global setting or uses a profile override. New profiles start unlocked. Custom layouts manage their own visible metrics, colors, and background opacity in Overlay Builder.
3. Open the app, drag the overlay to the desired position, and use the notification to lock or unlock it. ONYX automatically remembers these changes for that profile.
4. Repeat in portrait and landscape if you want different positions in each orientation.

The **Remember Overlay Status & Position** section lets you view or change the saved lock state and reset both orientation positions. Saving a position reset restores the global position for that profile. Use **Reset default overlay position** in Floating Overlay settings to reset the global positions. Switching to an unprofiled app restores the global interaction settings.

### Touch-through overlay and notification recording

1. Enable the floating overlay and allow ONYX notifications when prompted.
2. Open the notification shade and tap **Lock** on the ONYX notification.
3. Tap **Start recording** in the same notification, then return to your game. The overlay remains visible, but touches pass through to the game.
4. Tap **Stop recording** in the notification to save the session. Tap **Unlock** whenever you want to reposition the overlay or restore tap-to-record controls.

Locking and recording are independent; changing the lock state does not stop an active recording. If notifications are disabled or unavailable, use **Settings → Floating Overlay → Lock default overlay (touch-through)** (or edit the individual app profile) to change the lock state, and use the Monitor dashboard for recording controls.

> **Android compatibility:** Android 12 and later restrict the opacity of non-touchable application overlay windows. Touch-through locking and separate interaction areas are subject to the permitted obscuring opacity (normally 80%). ONYX compensates background opacity where possible without changing your saved appearance settings. Enable **Full opacity mode** to use a single fully touchable overlay window instead; touch-through locking and custom interaction areas are unavailable in that mode. Notification appearance varies by device; expand the notification if necessary.

On devices with aggressive background process management, consider setting ONYX's battery usage to **Unrestricted** for more reliable background monitoring.

</details>

<details>
<summary><b>🎨 Custom layouts, fonts & layout sharing</b></summary>

### Overlay Builder
Design a floating overlay from scratch or duplicate Classic, Strip, or a saved custom layout as an editable starting point.

- Create, name, edit, duplicate, and delete up to **five custom layouts**. Only created layouts appear in the style selector.
- Browse layouts in a visual preview gallery.
- Independently place and proportionally scale FPS, battery level and temperature, frame time, frame-time graph, CPU/GPU usage and frequency, RAM usage, battery power (W), and signed battery current (mA).
- Add individual CPU core utilization and frequency readings for up to 10 supported cores using the combined core picker. Select usage and frequency independently, or select an entire column. Newly added paired readings share a core label, and each label and reading can be moved, styled or scaled independently.
- Add an optional **Internet latency** element showing public-server round-trip latency, not the active game server ping. Direct ICMP is preferred on Android 10+, with system ICMP and TCP compatibility fallbacks.
- Add custom text labels, editable metric prefixes, built-in icons, imported icons, and an automatic thermal-status icon.
- Find elements and icons through searchable, categorized Add Element, Add Icon, and Select Element dialogs with illustrated rows, descriptions, and example readings, including a line-graph preview for frame time.
- Add decorative dots and horizontal or vertical separator lines, with adjustable line length and thickness.
- Customize individual element colors, opacity, bold/italic text styling, and icon tint; imported icons can retain their original colors. Choose color sources using visual swatches and hex values, reuse existing element colors, or use the custom color picker.
- Choose a solid-color or custom image background, including the bundled high-resolution ONYX background, adjust opacity and corner radius, or remove the background for a transparent overlay.
- Import a background image and choose **Crop to fill**, **Fit inside**, **Stretch**, or **Free resize**. The interactive crop editor opens after importing an image and supports direct dragging, proportional corner resizing in preset modes, and independent width and height adjustment with eight handles in Free resize mode. The visible overlay area and dimmed cropped-out portions are shown while editing.
- Replace an image or reset its crop; image settings are retained when saving and duplicating layouts.
- Import a transparent custom frame, independently move and resize it, and optionally fit the background to its enclosed silhouette. Closed transparent borders work best.
- Define an independent interaction area, allowing decorative elements to extend beyond the draggable and tappable region. Preview the interaction area using an editor-only guide.
- Adjust hue for background images, frames and recording/idle icons without modifying the source images.
- Erase background regions non-destructively using square, circle, diamond or polygonal lasso cutouts. Use the optional precision magnifier, undo changes, or restore erased areas.
- Add a recording status indicator with separate idle and recording icons, optional colorization and a hide-when-idle option. Toggle the default outline and recording status border separately.
- Adjust canvas dimensions, drag elements, use directional nudges, and enable grid guides or 5 dp snapping. Select **Sync move / scale** to move or proportionally scale a group of elements together, including their relative spacing. Use the list or **Select from screen** to tap elements directly in the preview. Zoom and Pan remain available, and switching selection modes preserves the pending selection.
- Zoom the preview up to **400%**, pan around the canvas, or reset the preview to fit without changing the actual overlay size.
- Undo and redo up to 50 editing steps, including element changes, canvas resizing, and image crop adjustments.
- Save layouts with independent appearance settings and use them in global or per-app overlay profiles.

Open **Settings → Floating Overlay → Open Overlay Builder** to create or edit a layout. To use an image background, select the Background element, choose Image as the background type, and use **Crop & resize** to adjust the picture. Custom layouts control their own elements and appearance; Classic/Strip metric, color, and opacity controls are disabled while a custom layout is selected. Overlay scale remains adjustable.



### Custom overlay fonts
- Choose from built-in Default (Sans serif), Serif, Monospace, and Condensed fonts, with live typeface previews in the font selector. Explicit system font files are preferred where available to improve compatibility with ROMs that map font aliases to the same default face.
- Import custom **TTF or OTF** fonts from local files into a persistent font library.
- Reuse imported fonts in global settings and individual per-app profiles without importing the same file again.
- Manage and delete unused imported fonts; fonts referenced by active settings or saved profiles are protected from deletion.

Use **Overlay Font** alongside Overlay Style in Floating Overlay settings or in the per-app profile editor.



### Portable overlay layouts
- Export and share custom layouts as **`.onyx`** files, preserving the canvas, element configuration, colors, icons, background images, frames, cutouts, hue settings, recording indicators and interaction geometry.
- Optionally embed a custom font in the exported layout.
- Preview imported layouts before saving them to a free custom layout slot; existing layouts are not overwritten.
- Included custom fonts are imported into the font library. Select the desired font separately in Overlay Font.

Use **Import layout** in the Overlay Builder gallery, or open a saved layout's preview and choose **Export layout**.

</details>

<details>
<summary><b>📊 Session recording, analysis & metric definitions</b></summary>

### Session recording and recovery
- Record performance sessions from the Monitor dashboard, floating overlay, or ongoing overlay notification, including while the overlay is locked.
- For a timed run, open the arrow beside **Overlay** in Monitor, choose **Benchmark**, and set a duration in minutes. Turn on the overlay from Monitor or Quick Settings to start. To skip menus and loading screens, turn off **Start when overlay turns on** and tap the unlocked overlay when gameplay begins. The full timer runs from the start of recording in either case. You can stop early or let ONYX save automatically and leave the overlay visible. Select **Normal** for untimed sessions.
- Save sessions as CSV files with device information, hardware readings, and individual frame intervals when available. New recordings distinguish valid signed power readings (including −1 W) from unavailable power using an appended validity field, without moving existing CSV columns.
- Browse, import, export, and delete saved recordings.
- **Undo a deletion:** Tap **Undo** in the banner above the navigation bar. You have 10 seconds by default. Each additional deletion restarts the timer. Undo restores all pending deletions together. Switching tabs or leaving the app finalizes the deletion.
- Open the **All** picker in Sessions to choose a named group, **Ungrouped** or **New group**. In **All**, tap a group heading to expand or collapse it. **Export all** includes collapsed groups.
- Long-press or swipe left to pin, then tap other sessions to add or remove pins, even across groups. **Compare** is available with exactly two pins. The first pin (A) uses the app accent and the second uses the comparison B color. With three or more pins, all use the B color and show their selection order. **Group** moves any number of pins to an existing group, a new group or **Ungrouped**. **Clear** cancels the selection.
- Each session belongs to one group at a time. Select a group and open **More** to edit or export it. Removing a group keeps its recordings.
- Export individual CSV files or multiple sessions in a ZIP archive. **Rename session** uses the new name for exports by default. Turn off **Use name for CSV exports** to keep the original filename. Duplicate names in a ZIP get numbered suffixes. Internal recording IDs stay the same.
- If an overlay recording is interrupted or a write fails, open **Sessions** and tap **Recover**. ONYX checks the saved readings before removing the temporary file.
- If some readings are damaged, ONYX saves a **Partial recovery** copy when possible and keeps the original in the recovery banner. It skips invalid readings with clear boundaries and stops when broken CSV quotes make those boundaries uncertain. You can check the copy before deleting the interrupted recording. ONYX marks gaps between readings even in older CSV formats. Retrying a partial or complete recovery skips an identical saved copy.
- Screen-off sampling is suspended; recording state is preserved and sampling baselines are refreshed on wake.
- Identify recoverable recordings through an amber indicator on the Sessions tab.
- Preserve compatibility with older ONYX session CSV formats.
- ONYX reads session card statistics in chunks regardless of the total CSV file size, including imported and recovered sessions with multiline fields. Both Rust and Java limit each CSV record to 262,144 UTF-16 code units.



### Session analysis and comparison
- **Frame-pacing summary** with average frame time, frame-time variation, hitches, jank, big jank, recording gaps, FPS stability, 1% frame lows, and worst 1% lows across 1,000-frame windows when sufficient data is available.
- **Interactive chart inspection** — Hold or drag to inspect the same time across charts. Only the chart you touch shows a time and value box. Tap to pin it while scrolling, tap another chart to move it, or tap the pin again to clear it. A temporary inspection returns to your pin on release. Sensors show their nearest valid recorded reading.
- **Hand mode** — Tap the hand icon (**Hand** in Minimal) beside **Scale** in analysis or comparison. Spread two fingers apart to zoom in, pinch them together to zoom out, swipe horizontally to pan and double-tap a chart to reset the whole session. Turn the mode off to inspect the current window. Charts in the same session share one time range. Comparison panes A and B remain independent. Statistics always cover the full recording. **Scale** adjusts chart and text size without changing the time range.
- **Frequency residency:** explore expandable breakdowns of sampled CPU cluster and GPU clock speeds. CPU cluster distributions use a representative core; percentages reflect recorded samples rather than exact hardware time-in-state.
- Explore charts for FPS, RAM, per-core CPU load and frequency, GPU load and frequency, CPU/GPU temperatures, and battery metrics.
- Toggle thermal-throttling indicators on the FPS chart and review recorded thermal periods and battery drain intervals.
- Identify frame capture gaps and source limitations through analysis warnings, including panel-rate warnings for older imported recordings.
- **Performance efficiency:** estimate recorded discharge energy (Wh), time-weighted average discharge power, FPS/W and mJ/frame using timestamp-aligned samples. Data coverage is shown; unavailable readings, charging and long sampling gaps are excluded.
- **Advanced session metadata:** inspect recording-start ONYX version, SoC, ROM build, build fingerprint, kernel and display mode when available, alongside summaries of foreground apps and FPS sources. Efficiency and metadata display can be independently disabled.
- **Charts Mode** shows two recordings side by side in wide landscape windows and stacks them in portrait or narrow windows. Linked scrolling is optional.
- **Stats Mode** compares Session B with Session A using color-coded changes in frame pacing, CPU/GPU load, temperatures and battery metrics. Compare **1% Low** and **Worst 1%** together to spot brief slowdowns that a full-session average can hide.
- Adjust analysis and comparison content scaling from 75% to 125%, with the preference saved.
- Export a complete session analysis as a PNG image.
- Read metric definitions in the Frame Pacing Summary information dialog and the illustrated **Metric Calculation Guide** on the About page, with individual explanation cards for frame lows, hitches, jank, FPS stability, capture gaps, frequency residency, and measurement limitations.



### Performance efficiency definitions

- **Recorded energy (Wh):** integrate valid discharge power over adjacent sample timestamps (trapezoidal integration), without bridging intervals longer than two seconds.
- **Average discharge power (W):** estimated discharge energy divided by covered discharge time.
- **Estimated FPS/W:** estimated frames divided by discharge energy in joules across matched FPS and power intervals. **mJ/frame** is the reciprocal expressed in millijoules.
- **Coverage:** the percentage of recorded time with usable discharge data or matched FPS and power data. FPS efficiency excludes app/source transitions, capture gaps and mixed FPS sources.
- **Comparison:** efficiency deltas are color-coded only when both sessions have a matching single foreground app and FPS source, at least 80% matched coverage, and no more than a 10-percentage-point coverage difference. Other deltas remain neutral. Matching these conditions does not guarantee identical workloads.

These are estimates of whole-device battery discharge, not isolated GPU/CPU power. For meaningful comparisons, match gameplay, graphics settings, brightness, refresh rate and thermal conditions. Older sessions may not contain precise timestamps or metadata; ambiguous legacy −1 W readings remain unavailable.

### Frame-pacing metric definitions

- **Average frame time:** arithmetic mean of valid individual presentation intervals.
- **Frame-time variation:** population standard deviation of those intervals.
- **Hitch:** a frame interval greater than 1.5× the median valid frame interval for the session.
- **Jank:** a frame interval greater than 1.5× the refresh period captured with its SurfaceFlinger batch.
- **Big jank:** a frame interval greater than 3× that batch's refresh period.
- **FPS stability:** percentage of positive, valid FPS samples within 5% of the median FPS; zero and invalid readings are excluded.
- **1% frame low:** frame count divided by elapsed seconds for the slowest 1% of valid frame intervals (rounded up). Reanalyzing older sessions can produce lower values than versions that averaged instantaneous FPS. At least 1,000 valid intervals are required, ensuring at least 10 frames contribute to the low.
- **Worst 1% / 1,000 frames:** the lowest 1% frame low found in overlapping 1,000-frame windows, evaluated with a 500-frame step and a final window aligned to the end of each eligible segment. Windows do not cross recording or frame capture gaps.
- **Recording gap:** an interval longer than 10 seconds. Gaps are preserved and counted separately, but excluded from frame-time averages, variation, hitches, jank, big jank, and frame-percentile lows.

- **Frame capture gap:** a detected discontinuity where frame intervals were missed during capture, such as when a SurfaceFlinger history buffer overwrites unread timestamps. Reported separately from recording gaps.

Refresh periods are stored per captured batch so analysis can account for display refresh-rate changes during a session. If a frame source does not provide a valid refresh period, FPS and hitch metrics can still be available, while jank and big-jank counts remain unavailable. A stable low frame rate can therefore register jank without registering hitches (for example, steady 20 FPS on a 60 Hz display).

> **Device compatibility:** Available metrics depend on the device, Android version, kernel, vendor implementation, and access permissions. Some devices may not expose particular CPU/GPU temperatures, frequencies, utilization values, thermal diagnostics, or frame-level timestamps. When a frame-timestamp source is unavailable, ONYX can attempt SurfaceFlinger frame counters or TimeStats. Frame-pacing statistics that require individual frame intervals remain unavailable. If no FPS detection method provides a valid reading, FPS is unavailable rather than substituted with display refresh rate. Older recordings containing panel / composition-rate FPS may still show a warning because those readings may not represent foreground-app FPS.

</details>

<details>
<summary><b>📦 Backup, restore & app updates</b></summary>

### Backup & restore
- Export selected preferences and data to a portable **`.onyxbackup`** file.
- Include appearance preferences (including the selected app UI style and Minimal Light/Dark theme), custom overlay layouts, imported fonts, per-app profiles, data collection and analysis preferences, monitoring compatibility settings, automatic update preferences, and optionally recorded sessions. Older backups without an app UI style leave the current selection unchanged.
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

</details>

<details>
<summary><b>🛠️ Hardware discovery, compatibility & diagnostics</b></summary>

### Hardware Path Scan
- Discover and validate hardware sensor paths exposed by your device.
- Create separate hardware profiles for ROOT, Shizuku and Wireless ADB.
- Prune unsupported or unusable sensor paths to reduce unnecessary polling and CPU overhead.
- View scan results and supported metrics; unavailable metric options are disabled according to the active profile.
- Run, cancel, or reset the scan from **Settings → Advanced → Hardware Path Scan**.

The scan is optional. ONYX can use its existing hardware discovery methods without a saved profile. Always compare Device Check before and after pruning as described in the [first-time setup guide](#2-check-device-compatibility-and-prune-sensor-paths). WADB and Shizuku share broad GPU discovery on current WADB helpers; saved profiles remain an optional optimization.



### Hardware Diagnostics
- Generate an on-demand, read-only hardware report for the current access method.
- Inspect CPU topology and frequency policies, GPU and devfreq paths, and thermal zones, including unfamiliar candidate sensor nodes.
- View raw sensor values, read status, validation results, and applicable parser output and frequency conversions.
- Include device model, hardware/SoC information when available, Android and kernel versions, ONYX version, and access mode.
- View the report in a terminal-style panel, copy it to the clipboard, or save it as a **TXT file**.
- Cancel the scan and retain a partial report when available.

Open **Settings → Advanced → Hardware Diagnostics → Generate Diagnostic Report**. If a metric is missing or looks incorrect, generate a report (preferably while the relevant hardware is active), review it, and attach it to a GitHub issue. ROOT, Shizuku and Wireless ADB may expose different paths. Discovery is bounded and does not exhaust every possible kernel interface; an absent reading does not necessarily mean the hardware cannot expose it. Diagnostics do not modify hardware profiles or automatically upload reports.



### Display & FPS Diagnostics

- Open **Settings → Advanced → Diagnostics** for display and FPS diagnostic reports.
- FPS Diagnostics supports ROOT, Shizuku and Wireless ADB, including isolated diagnostic probes for an external display. WADB diagnostics can reuse a retained helper without opening a new wireless connection.
- Choose the affected display, start the five-second countdown and return to the game. Keep it focused during capture.
- Inspect foreground/layer discovery, SurfaceFlinger latency and counter sources, and available TimeStats information without changing monitoring settings.
- Return to ONYX and select **View Latest FPS Report** to review, copy or save the report. Reports are generated on demand, not uploaded automatically.

### Customization and data controls
- Choose the original **ONYX**, **Material 3** or **Minimal** app UI style in Appearance settings. Minimal has dedicated Light and Dark themes, with monochrome accents and no app animations. Settings are organized into grouped panels with compact switches, color selectors and consolidated monitoring compatibility information. Reopen the app after finishing any active recording if prompted to apply the style. This does not change the selected floating overlay or sampling configuration.
- In Original ONYX or Material 3, choose **ONYX**, **Emerald**, **Crimson** or **Custom** for your app accent. Minimal follows its monochrome theme. Overlay colors are independent.
- Configure which overlay metrics are displayed and which metrics are collected in session files.
- Control thermal data collection separately from thermal-throttling visibility in analysis and comparison.
- Enable or disable app animations in Original ONYX and Material 3; animations are disabled in Minimal.
- Open **Settings → Advanced → Monitoring Compatibility** to adjust direct Binder FPS and foreground transports, structured foreground lookup, task change listeners and eager foreground refresh. Supported paths are enabled by default; existing explicit opt-outs remain respected. Optional performance timing logs are for diagnostics.

</details>

<details>
<summary><b>🔒 Privacy & efficient sampling</b></summary>

### Network access and privacy

The optional update checker uses Android's Internet permission to retrieve public release metadata from the ONYX GitHub repository over HTTPS. It does not transmit monitoring data, installed version information, or account credentials, and does not download APKs automatically. Disable automatic checks in the About tab for manual-only operation. There is no background update service or scheduled polling. Diagnostic reports, backup archives, and exported layouts are created locally and shared only when you choose to share them.

The optional Internet latency overlay element sends ICMP echo requests or opens TCP connections to public endpoints (Cloudflare `1.1.1.1` or Google `8.8.8.8`, TCP port 443). TCP probes do not send application payloads. The destination can observe normal network metadata such as the public source IP address. Probing runs only while the enabled element is part of a visible overlay with the screen on; it pauses when no default network is available and resumes when a network returns, where Android network callbacks are supported. It does not run for unrelated layouts or record latency in session CSVs. A successful route is reused until repeated failures; `~` marks a retained stale reading and `-- ms` means unavailable. Measurements are not game-server ping.

Wireless ADB connects to the device's local debugging service using locally stored pairing credentials for initialization. In offline mode, the authenticated shell helper communicates locally over Binder without a persistent network connection. USB debugging is required to retain the helper; ONYX only enables it with explicit consent and never automatically re-enables it. Optional auto-start uses a separately authorized `WRITE_SECURE_SETTINGS` permission to enable Wireless debugging for startup or active monitoring recovery. No ONYX account or remote monitoring server is required.



### Efficient sampling
- Collect only the metrics required by active monitoring and recording settings.
- Coordinate dashboard and overlay sampling to avoid competing sampling loops.
- Reuse persistent ROOT, Shizuku and Wireless ADB helpers, with bounded reconnection and process lifetime handling. Offline WADB closes its ADB transport after setup and uses authenticated Binder requests; a limited read-only revocation watchdog is used when the USB observer is unavailable.
- Use direct ICMP datagram sockets when supported to avoid launching a subprocess for every latency sample. Keep probes off the telemetry and UI threads, remember the working method and endpoint, and stop probing when not needed.
- Prefer verified direct Binder transports over repeated shell commands where supported; retain fallback paths for compatibility.
- Coalesce task changes and use event-driven foreground refresh on supported Android versions (Android 12+).
- Suspend sampling when the display is off, refresh baselines on wake and avoid full frame-pacing calculations when the overlay only needs average frametime.
- Adapt FPS polling frequency to rendering activity.
- Scope foreground and FPS discovery to the target display during multi-display monitoring, reuse verified layer mappings and periodically revalidate composition instead of querying it on every stable FPS detection pass.
- Use event-driven battery state and Android thermal severity, independent metric deadlines and acquisition-local reuse of battery, thermal and CPU policy reads. Reduce parsing allocations and cache bounded root fallback command variants.
- Minimize redundant UI updates; render the overlay in response to new readings, coalesce events and retain bounded fallback checks for recovery. Reuse render snapshots, fixed primitive graph history, graph geometry, formatted text, decoded images and frame masks. Coalesce accepted dashboard sample publications instead of polling the overlay mirror.
- Use reusable recording samples and CSV buffers, shared collection masks, direct frame interval serialization and batched writes. Preserve full legacy FPS fallback during frame capture where needed for recording accuracy.
- Load gallery assets only for visible previews and release dismissed preview resources; use a bounded renderer cache with memory-pressure eviction.
- Avoid unnecessary continuous monitoring while idle.
- Update overlay lock flags and notification controls only when relevant state changes, without introducing additional sensor polling or continuous sampling loops.
- Reuse foreground-app detection and Android layout-change events for per-app position and lock restoration. Save dragged positions on release rather than continuously during movement.
- Sample only the metrics required by the active custom layout, recording, or dashboard; decorative elements and image backgrounds do not trigger extra hardware polling.
- Downsample user-imported background images to a maximum of 768 pixels on the longest side, compress them for storage, and cache decoded bitmaps and crop geometry. The bundled ONYX background uses its original asset rather than the user-import downsampling pipeline.
- Cache resolved overlay typefaces and perform font import, layout sharing, backup restoration, and hardware diagnostics only on demand; these features do not introduce additional continuous sensor polling.

</details>

## Developers

<details>
<summary><b>Build from source, release signing & dependency verification</b></summary>

### Building from Source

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

### Rebuilding the optional native engine

When an older native library is present, ONYX uses Java for both frame lows and keeps native acceleration for the remaining frame statistics.

The ARM64 and ARMv7 shared libraries are checked in under `app/src/main/jniLibs/`. The normal Gradle build uses these binaries; it does not compile Rust automatically. After changing the native source, rebuild both ABIs with the Rust toolchain, `cargo-ndk`, and Android NDK r23b (23.1.7779620), targeting API 26. For example, from the repository root:

```bash
cd rust/onyx-native
export CARGO_TARGET_AARCH64_LINUX_ANDROID_RUSTFLAGS="-C link-arg=-Wl,-z,max-page-size=16384"
cargo ndk -t arm64-v8a -t armeabi-v7a --platform 26 -o ../../app/src/main/jniLibs build --release --locked
cd ../..
```

Set `ANDROID_NDK_HOME` to the installed NDK directory if needed. Run `cargo test --locked` from the Rust crate on a supported Unix host, and run the Android unit tests and native session parity instrumentation test before distributing changed native binaries. Java fallback remains available when the native library cannot load. Check the native dependency license files and include the applicable notices with distributed binaries.

To run the unit tests:

**Windows:**
```powershell
.\gradlew.bat testDebugUnitTest
```

**Linux / macOS:**
```bash
./gradlew testDebugUnitTest
```

### Release signing and build verification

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

</details>

<details>
<summary><b>Official release signing certificate</b></summary>

### Official Release Signing Certificate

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

</details>

## Development & AI Transparency

ONYX is an independently maintained, AI-assisted open-source project.

AI tools, including ChatGPT and Gemini, assist with code implementation, debugging, research, optimization, documentation, and UI design. The developer directs the project, makes feature and design decisions, tests builds on real devices, reviews changes, and manages releases.

AI assistance does not replace testing, accountability, or community feedback. The source code is publicly available for inspection, review, and contributions.

AI is used during development; ONYX does not require an AI service for its monitoring features.

## Feedback & contributions

Found a bug or have a suggestion? [Open an issue](https://github.com/Klod9s/ONYX/issues). For monitoring problems, include your device model, Android version, access method and relevant diagnostics. Review diagnostic reports before sharing them.

## License

Copyright © 2026 Klod9s.

ONYX is licensed under the **GNU General Public License v3.0 or later (GPL-3.0-or-later)**.

See [LICENSE](LICENSE) for the complete license text.
---

<div align="center">

**Built for people who care about performance.**

[Download ONYX](https://github.com/Klod9s/ONYX/releases/latest) · [View source](https://github.com/Klod9s/ONYX) · [Report an issue](https://github.com/Klod9s/ONYX/issues)

</div>
