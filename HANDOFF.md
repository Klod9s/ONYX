# ONYX v1.9.4 handoff

Build 28 targets the changes from [v1.9.3 through c220d4f3](https://github.com/Klod9s/ONYX/compare/v1.9.3...c220d4f3) on master. The release preparation changes only version metadata, About text and documentation. Use [RELEASE_NOTES.md](RELEASE_NOTES.md#onyx-performance-monitor-v194) for the public notes.

## Behavior to preserve

- OverlayAutomation captures Keep running at launch. Test both directions by opening A, switching to B with the opposite setting, then returning home. A decides whether the overlay stays. A Hide profile can temporarily hide the window. Manual hiding persists until another foreground package is observed. A very fast exit and return can go undetected.
- FloatingFpsService uses task events on Android 12+ with at least one Show + Auto-start profile. The six-second renewal checks focus within the 12-second lease. Standby skips sensor and FPS sampling. Check screen-off suspension, stale helper/display replies and attachment retries at 6, 12 and 24 seconds. Keep recording ownership intact and never start a benchmark automatically.
- OverlayBootReceiver can resume watching after unlock. Force stop requires reopening ONYX. Test without HYDRA and with each backend available and disconnected.
- Overlay polling affects selected live readings. Preserve recording cadence, peak frametime, genuine gaps and a shared chart window per session. Comparison panes zoom independently.

## Verification and remaining work

- [Automation validation](https://github.com/Klod9s/ONYX/actions/runs/53083720429) covered 1,128 unit tests, 17 targeted emulator tests, reboot and process recovery, debug and unsigned release builds, and lint (201 warnings, zero errors).
- [Earlier expanded comparison](https://github.com/Klod9s/ONYX/actions/runs/53082336012) passed 84/85 on both revisions. Recheck the stale Zoom assertion against Hand mode separately. Emulator FPS detection remains a separate investigation.
- Before publishing, upgrade a signed v1.9.3 installation and check About, saved profiles, sessions and accent colors. Verify Root, Shizuku and Wireless ADB on physical devices, especially ROM startup restrictions, reconnection after unlock and standby battery use. Confirm a recording survives app switches. Emulator results do not establish OEM or signed-build behavior.
