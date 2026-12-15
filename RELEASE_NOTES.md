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
