# ONYX Performance Monitor v1.9.4

**Build 28 · Android 8.0+**

## Per-app overlay

- On Android 12+, enable **Show overlay** and **Auto-start overlay** in a game’s profile to bring up the overlay when you open it. You need overlay permission and a working Root, Shizuku or Wireless ADB connection. ONYX works standalone without Usage Access or Accessibility.
- The game that starts the overlay controls **Keep running** for that run. Switching games keeps one overlay and respects each app’s **Hide overlay** setting. Auto-start never starts a benchmark.
- ONYX retries missed launches and resumes watching after a reboot and unlock when the backend is available. Standby pauses with the screen off and skips performance sampling. After Force stop, reopen ONYX.

## Live metrics and charts

- Choose **Settings → Floating overlay → Polling** to update selected metrics every 250 ms, 500 ms, 1 s or 2 s. **Default** restores normal timing. Recording cadence stays the same.
- Reduced blinking in the live frametime graph and kept the smooth curve. Each point shows the slowest new frame, so you can spot spikes even when FPS stays steady.
- Use **Hand** mode to zoom and pan linked charts within a session. Double-tap to reset the view. In comparisons, A and B move independently.

## Appearance

- Choose a custom app accent in Original ONYX or Material 3. Minimal keeps its monochrome themes.

---

# ONYX Performance Monitor v1.9.3

**Build 27 · Android 8.0+**

## Timed benchmarks

- Choose **Monitor → Overlay → Benchmark** to record a fixed-length run. Start automatically when the overlay appears, or tap the unlocked overlay after the game loads. ONYX saves the recording when time runs out and keeps the overlay visible.

## Sessions and exports

- Organize recordings into collapsible groups. Pin sessions across groups, compare two runs or move several recordings together. Removing a group keeps its recordings.
- Pin A uses your app accent and pin B uses your comparison color. With three or more pins, all use the B color and show their selection order.
- Use session names for CSV and ZIP exports, or keep the original filenames. Duplicate names in a ZIP are numbered automatically.
- Simplified the group editor and aligned coverage percentages in Session Analysis.
- Fixed a stale recording indicator after an interrupted recording. Recoverable data stays available in Sessions.

## Overlay Builder

- Add **Display Resolution (DISP)** and **Surface Resolution (RES)** separately under **+ Element → Metrics**. Customize each reading and use it in per-app profiles. Both are off by default.
- **DISP** follows the overlay display in all access modes. **RES** is experimental and requires compatible Root, Shizuku or Wireless ADB access. It shows the game surface submitted to Android and displays **N/A** when ONYX cannot identify it reliably. Games can upscale internally before submission.

## Frame lows

- Updated the bundled ARM libraries to use the elapsed-time calculation for 1% Low and Worst 1%, matching the Java implementation.

---

# ONYX Performance Monitor v1.9.2

**Build 26 · Android 8.0+**

## FPS detection

- ONYX can now show an estimated UI frame rate when SurfaceFlinger repeatedly returns no usable reading. This helps on devices such as iQOO phones when scrolling outside games.
- The fallback works with Root, Shizuku and Wireless ADB on a single display. Monitor labels it **GFXINFO EST.** and switches back when SurfaceFlinger recovers.
- Estimated UI FPS stays out of recorded sessions and benchmark results. Games and videos can render separately from the Android UI.

## Frame lows and comparisons

- **1% Low** and **Worst 1%** now use the total duration of the selected slow frame intervals. This gives longer stalls more weight. Reopening an older recording may show lower frame lows. Average FPS and the original recording are unchanged.
- **Stats Mode** now includes **Worst 1%** for side-by-side comparisons. It shows the lowest 1% low across overlapping 1,000-frame windows. Windows never cross capture gaps.
- Fixed comparison charts when rotating or resizing the app. Wide landscape windows show both sessions side by side. Portrait and narrow windows stack them.

## Undo deleted sessions

- Made **Undo** easier to spot after deleting a session. ONYX and Material 3 use your accent color. Minimal uses a larger, high-contrast rectangular banner.
- The default Undo window is now **10 seconds**, up from 5.5. Another deletion restarts the timer, and Undo restores the whole pending group. Stay on the Sessions tab until you undo or finish deleting.

## Optional Hydra integration

- Starting or stopping a recording from the dashboard or overlay now signals compatible Hydra builds to capture kernel settings. Open the recording in **Hydra → Advisor → Kernel configuration** to compare them.
- Hydra needs root access for snapshots. ONYX can still record without Hydra or if a snapshot is unavailable.

[Changes since v1.9.1](https://github.com/Klod9s/ONYX/compare/v1.9.1...2cebdb6d50dda08e2f1620b3fecb9e7bdc8d16a4)

---

# ONYX Performance Monitor v1.9.1

A refinement update focused on responsiveness, efficiency, stability and usability.

## What's new

- Landscape and adaptive window layouts across the main interface, Overlay Builder, session analysis and comparison screens.
- Side-by-side session charts in sufficiently wide landscape windows, stacked charts in portrait or narrow windows. Linked scrolling, chart zoom and Stats mode remain available.

## Performance improvements

- Faster foreground and FPS acquisition with shared scheduling across Root, Shizuku and Wireless ADB.
- Faster pending SF Counter follow-ups, bounded startup recovery on supported transports and immediate FPS worker wake-up on confirmed foreground changes.
- More responsive event-driven overlay updates while retaining slower idle monitoring and hidden-overlay recovery.
- Further native-assisted session summaries, percentile calculations, CSV handling, metric caching and recording optimizations.

## Fixes and stability

- Validated battery temperature sysfs readings with automatic fallback.
- Reject stale FPS results across rapid foreground transitions.
- Improved recording integrity, interrupted recording recovery and session cache consistency.
- Improved Shizuku and Wireless ADB connection lifecycle, overlay gestures, landscape scaling and dialog layouts.
- Fixed pinned session banners overlapping session cards and refined Overlay Builder and Settings layouts.
- Expanded regression coverage for native processing, monitoring lifecycle, session integrity and adaptive layouts.

## Compatibility

Android 8.0+; Root, Shizuku or Wireless ADB. HYDRA integration remains optional. No new controlled battery-saving figure is claimed; the v1.8.1 benchmark remains historical.

Full changelog: [v1.9.0...v1.9.1](https://github.com/Klod9s/ONYX/compare/v1.9.0...v1.9.1)

---

# ONYX Performance Monitor v1.9.0

## What's new

### HYDRA companion integration

- Optional integration with [HYDRA](https://github.com/Klod9s/HYDRA), an independent root kernel manager.
- HYDRA's Advisor can access ONYX recordings on demand through a protected, read-only session provider.
- Reuse HYDRA's foreground detector while automatic profiles are active, avoiding redundant foreground lookups on eligible fullscreen displays.
- Automatic independent fallback and reconnection when HYDRA stops, the connection fails, observations become stale or the display is unsupported.
- Improved transition coalescing, bounded ownership grace and ordered Binder subscriptions.
- Companion access works with ONYX Root, Shizuku and Wireless ADB on tested hardware.

### Overlay Builder and UI

- Added customizable **Session duration**: MM:SS, automatically expanding to HH:MM:SS after one hour. Supports recordings started from the Monitor page or overlay and resets when idle.
- Restored single-series session chart gradient fills in Minimal Light and Dark.
- Existing custom layouts and archive imports remain compatible.

### Recording and efficiency

- Publish completed session files atomically, avoiding partially written files in history or companion queries.
- Isolate recorded samples from live overlay readings and honor session collection settings.
- Improve interrupted recording recovery and session indexing.
- Harden shared session file access and support mutually trusted separate release signing certificates on Android 12+.
- Reduce avoidable allocations in foreground detection, metric parsing, FPS latency parsing and CSV serialization.

## Compatibility

Android 8.0+; Root, Shizuku or Wireless ADB. HYDRA is entirely optional and requires root itself. Separate-key companion sharing requires Android 12+ and mutually trusted signing certificates. DeX and other external displays retain independent foreground detection. No additional hardware metrics are requested by the session timer.

Shared detection has passed development-device regression in all three access modes. The latest Android CI passed before merging; the adaptive timer still needs final device verification. No controlled battery-saving figure is claimed.

[HYDRA](https://github.com/Klod9s/HYDRA) · [README](README.md) · [Companion signing](COMPANION_SIGNING.md)
