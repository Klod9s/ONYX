<div align="center">

# ONYX Performance Monitor

**Track FPS and frametime on Android with a custom overlay and side-by-side benchmarks.**

[![Latest release](https://img.shields.io/github/v/release/Klod9s/ONYX?label=Latest%20release&style=for-the-badge&color=536dfe)](https://github.com/Klod9s/ONYX/releases/latest)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](#getting-started)
[![Downloads](https://img.shields.io/github/downloads/Klod9s/ONYX/total?style=for-the-badge&label=Downloads&color=536dfe)](https://github.com/Klod9s/ONYX/releases)

[**Download APK**](https://github.com/Klod9s/ONYX/releases/latest) · [User guide](GUIDE.md) · [Release notes](RELEASE_NOTES.md) · [Report an issue](https://github.com/Klod9s/ONYX/issues)

[![Custom ONYX overlay displaying 120 FPS during Mobile Legends gameplay](screenshots/gameplay-custom-overlay.jpg)](screenshots/gameplay-custom-overlay.jpg)

Free and open source · No ads · No subscriptions · No user tracking

</div>

## Highlights

| Feature | What you can do |
| :-- | :-- |
| **Live overlay** | Watch FPS, frametime, CPU and GPU load, temperatures and battery power while you play. |
| **Overlay Builder** | Start with Classic or Strip, or drag metrics, graphs, icons and text into your own layout. |
| **Per-app profiles** | Pick a layout and position for each game. On Android 12+, the overlay can open automatically. |
| **Benchmarks** | Time a run, check 1% lows and hitches, then compare two sessions side by side. Export CSV data or PNG charts. |
| **External displays** | Move the overlay to a second screen, including [Samsung DeX](GUIDE.md#multi-display-support). |

<a name="screenshots"></a>

<details>
<summary><strong>Screenshots</strong> · Overlay Builder, session analysis and comparison</summary>

<p align="center">
  <a href="screenshots/minimal-overlay-builder.jpg"><img src="screenshots/minimal-overlay-builder.jpg" width="31%" alt="Customize the overlay"></a>
  <a href="screenshots/minimal-analysis.jpg"><img src="screenshots/minimal-analysis.jpg" width="31%" alt="Inspect a recording"></a>
  <a href="screenshots/minimal-comparison.jpg"><img src="screenshots/minimal-comparison.jpg" width="31%" alt="Compare two sessions"></a>
</p>

[Browse gameplay overlays and all three app themes](GUIDE.md#screenshots)

</details>

## Getting started

**Android 8.0+** · Android 14+ recommended. Choose **Root**, [**Shizuku**](https://shizuku.rikka.app/) or **Wireless ADB** (Android 11+). Shizuku and Wireless ADB work without root.

1. [Install ONYX](https://github.com/Klod9s/ONYX/releases/latest) and connect your preferred access method on **Monitor**.
2. Allow **Display over other apps** and notifications. Turn on **Overlay** and open a game.
3. Drag the overlay into place. Tap **Lock** in the ONYX notification so touches pass through to the game.

<a name="offline-wireless-adb"></a>

<details>
<summary><strong>How do I use Wireless ADB without a PC?</strong></summary>

1. Enable Developer options and Wireless debugging while connected to Wi-Fi.
2. Select WADB on the Monitor tab and tap **Pair**.
3. Open Android's **Pair device with pairing code** screen. Keep the dialog open, pull down notifications and enter the six-digit code in ONYX's pairing notification. On supported devices the prompt appears automatically when the pairing service is found.
4. Enable USB debugging manually or approve ONYX's request.
5. Tap **Start** and wait until the helper is ready before turning off Wi-Fi or Wireless debugging.

**Keep USB debugging enabled** while you use the helper. Tap **Stop** when you finish.

[Pairing and recovery guide](GUIDE.md#offline-wireless-adb)

</details>

<a name="overlay-builder"></a>

<details>
<summary><strong>How do I customize the overlay for each game?</strong></summary>

Open **Settings → Floating Overlay → Layout & size → Open Overlay Builder**. Duplicate a preset, tap **+ Element → Metrics** and drag your choices into place. Save the layout.

Under **Settings → Per-app Overlay Profiles**, choose a game and assign the layout. Enable **Show overlay** and **Auto-start overlay** to show it at launch on Android 12+. The app that starts the overlay controls **Keep running** for that run.

[Overlay Builder guide](GUIDE.md#overlay-builder) · [Per-app settings](GUIDE.md#per-app-overlay-profiles)

</details>

<details>
<summary><strong>Did a graphics change actually help?</strong></summary>

Record the same scene twice, changing one setting between runs. For a fixed duration, open the arrow beside **Overlay** on Monitor and select **Benchmark**.

In **Sessions**, hold or swipe left on the first run, tap the second and choose **Compare**. Check the frametime chart and 1% lows for stutters that average FPS can hide.

[Reading the results](GUIDE.md#more-than-just-fps) · [Optional HYDRA integration](GUIDE.md#hydra-companion-integration)

</details>

<a name="troubleshooting"></a>

<details>
<summary><strong>Missing a reading or losing the overlay?</strong></summary>

- **Missing readings** — Open **Settings → Advanced → Device Check → Check This Device**. Sensor access varies by phone and connection method. Try checking GPU readings while a game is running.
- **Overlay disappears** — Check overlay permission, the active connection and the game’s visibility setting. If Android stops ONYX in the background, check its battery restrictions.

[More fixes](GUIDE.md#troubleshooting) · [Tested devices](GUIDE.md#tested-devices) · [Emulator support](GUIDE.md#emulator-compatibility)

</details>

## Project

[![AI-Assisted](https://img.shields.io/badge/Development-AI--Assisted-536dfe?style=flat-square)](#development--ai-transparency)
[![License](https://img.shields.io/badge/License-GPL--3.0--or--later-8b5cf6?style=flat-square)](LICENSE)

[Build from source](GUIDE.md#developers) · [Privacy](GUIDE.md#network-access-and-privacy) · [Performance tests](GUIDE.md#performance-by-design) · [Contribute](https://github.com/Klod9s/ONYX/issues)

<a name="development--ai-transparency"></a>

<details>
<summary><strong>Development &amp; AI transparency</strong></summary>

ONYX is an independently maintained, AI-assisted open-source project.

AI tools, including ChatGPT and Gemini, assist with code implementation, debugging, research, optimization, documentation, and UI design. The developer directs the project, makes feature and design decisions, tests builds on real devices, reviews changes, and manages releases.

AI assistance does not replace testing, accountability, or community feedback. The source code is publicly available for inspection, review, and contributions.

AI is used during development; ONYX does not require an AI service for its monitoring features.

</details>

Copyright © 2026 Klod9s · [GNU GPL v3.0 or later](LICENSE)
