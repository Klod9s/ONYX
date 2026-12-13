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
