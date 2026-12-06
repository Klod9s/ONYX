# WADB3.4.1.1 — Bounded GPU probing

This standalone experimental APK is **not ONYX's production monitoring app**. It installs as com.onyx.adbprobe and can coexist with ONYX. No changes to the existing application, access selection, signing, lockfiles or CI.

## Build locally (Windows, from repository root)

```powershell
.\gradlew.bat -p experiments/wireless-adb assembleDebug --write-locks --write-verification-metadata sha256
```

First resolution generates experiment-specific locks/checksums. Review the generated dependency inventory and checksums against trusted upstream artifacts before committing or distributing any build. The JitPack dependency is pinned to a release but has not been security-audited; this is a local debug experiment only.

APK: experiments/wireless-adb/build/outputs/apk/debug/OnyxWirelessAdbProbe-debug.apk (if the filename differs, inspect the debug directory).

## Test

1. Install the debug APK separately from ONYX.
2. Android 11+, enable Developer options and Wireless debugging on a trusted Wi-Fi network. Open Pair device with pairing code. Use split screen if switching apps dismisses the pairing dialog.
3. Enter the pairing port and six-digit pairing code in the probe. Do not enter the IP address; the client is fixed to 127.0.0.1. No remote ADB connections or legacy TCP/5555 setup.
4. Tap Auto connect. The probe first reads the current service.adb.tls.port property if Android permits it. Otherwise it discovers the local _adb-tls-connect._tcp service, checks its address belongs to this device and connects only to 127.0.0.1. No port scanning. Android 17 may request local network permission. If discovery fails, enter the separate connection port and tap Connect manually.
5. Run the read-only probe. Verify id returns uid=2000(shell) on an ordinary non-root adbd, /proc/stat has CPU counters, SurfaceFlinger lists layers, and ActivityManager exposes foreground information. A failed or blank command is a compatibility finding.
6. Disconnect, force-stop the probe, reopen it, and connect with the current connection port without pairing again. Repeat after toggling Wireless debugging off/on and after a device reboot (re-enable Wireless debugging if required).
7. When finished, forget ONYX WADB Probe in Wireless debugging and turn Wireless debugging off. To reset a lost/corrupt local identity, also clear the probe app's data and pair again.

WADB2.1 stores its RSA identity and certificate in an atomic no-backup file encrypted with an Android Keystore AES-GCM key. WADB1 used a temporary identity, so the first WADB2.1 run requires a fresh pairing. The previous successful connection port is remembered for convenience, not assumed to remain valid. WADB2.2 adds user-initiated port discovery with an twelve-second discovery deadline, manual fallback, and no background polling. A pending platform resolve may finish after the deadline; its result is ignored. The underlying ADB connection and pairing timeouts remain provisional. WADB2.3.1 adds explicit connection states, user cancellation with worker-owned cleanup, a foreground-only local transport-state check every four seconds while connected, and at most two recovery cycles per loss. When the readable adb_wifi_enabled setting is off, recovery waits for the setting observer or activity resume. Manual disconnect/cancel clears recovery intent. No periodic shell commands or background recovery service. WADB2.3.2 adds an explicit notification pairing session with a two-minute expiry, one-shot private reply receiver and automatic local pairing-port discovery. The activity/process must remain alive; this prototype does not use a foreground service. The code is never persisted or logged; manual pairing is retained. Cancellation is cooperative: the UI waits for the current upstream call to return before cleanup; it is not a hard socket deadline. Never post pairing codes or unreviewed layer/app names. The probe has no arbitrary command input or telemetry upload. Connect and read have provisional bounds; the upstream pairing/open-stream operations may still block and require force-stopping the test app. WADB1 passed manual pairing, reconnect, shell telemetry and connection-loss tests on one Android 15 device. WADB2.1 passed user-reported storage and restart tests. WADB2.2 failed after a wireless-debugging toggle on the test device. WADB2.2.1 initially connected in 237 ms but repeated the same advertised port after toggling debugging. WADB2.2.2 keeps discovery active after failed candidates, throttles re-resolution/retry, recreates the transport with the saved key, verifies shell UID and reports transport exceptions. The 12-second discovery budget does not interrupt a blocking upstream connection attempt. WADB2.2.2 reconnection passed the user's toggle test; WADB2.3.1 passed all seven lifecycle checks on the user's device. WADB2.3.2 passed the user's notification pairing and regression checks.

## Plan after WADB1

- WADB2.1: persistent private identity, remembered connection port and manual reconnect.
- WADB2.2: explicit local port discovery and manual fallback.
- WADB2.3.1: connection state, foreground recovery, cooperative cancellation.
- WADB2.3.2: pairing port discovery and notification-based pairing.
- WADB3: evaluate starting an authenticated shell-UID helper with app_process, reusing existing foreground/FPS/metrics logic where possible. No unauthenticated listening endpoint. Prefer a bounded local IPC channel over shell-per-sample.
- WADB4: introduce explicit Wireless ADB access mode, preserve Root/Shizuku behavior, test display scoping and recording.
- WADB5: compare telemetry parity, latency, recovery, CPU and battery overhead, APK growth, licensing and dependency verification.

Candidate upstream: https://github.com/MuntashirAkon/libadb-android/tree/3.1.1 (GPL-3.0-or-later OR Apache-2.0; transitive licenses require review).

## WADB2.3.1 tests

Connect using the saved key. Toggle Wireless debugging off and on, return to the probe and verify recovery without tapping Auto connect. Disconnect manually and confirm no recovery starts. With no current connection, start discovery and cancel; verify eventual cleanup and successful subsequent connection. Run the telemetry probe after recovery. Observe state changes and report any failure/elapsed time. Recovery is limited to the visible activity and may require a manual retry if discovery fails twice or the OS hides the debugging setting.

## WADB2.3.2 tests

1. Verify existing Auto connect and telemetry still work. Disconnect.
2. Forget only the probe's pairing entry in Android Wireless debugging settings (do not clear app data). Open the probe and tap Start notification pairing; grant notification/local-network permission as requested.
3. Open Wireless debugging > Pair device with pairing code. Leave the dialog open, pull down the notification shade, tap Enter pairing code and submit the six digits. No port entry needed.
4. Return to the probe; verify paired result, Auto connect, and run the telemetry probe.
5. Test cancellation, expiry, invalid input and manual pairing fallback. Existing credentials remain stored. If the OS kills the activity/process during pairing, restart the pairing session. No background foreground-service implementation in this patch.

## WADB3.1 persistent helper test

Install a recent normal ONYX APK (com.onyx.perfmonitor) containing RootMetricsHelper, as well as this probe. Auto connect with the saved identity and tap Test persistent ONYX helper. The probe obtains the installed base APK path through the already authenticated local shell, validates its own PID/start ticks from both app and shell, and launches the existing RootMetricsHelper via app_process in one ADB shell stream. No su, separate listening socket, app-data modification or arbitrary user command input. The helper's existing owner watchdog remains active. The test sends PING x20, existing read-only metrics M x10 and structured foreground T x10, prints startup/average/median/max, then sends exit and closes the stream. A 1 ms read polling interval affects measured latency; these are transport round trips, not pure Binder timings. Reply waits are bounded, but upstream stream-open/write/close may block and cancellation remains cooperative. FPS and full telemetry parity are not tested in WADB3.1. Helper compatibility depends on the installed ONYX APK and shell SELinux access. If the app reports an unavailable owner PID or a startup error, report it instead of bypassing the watchdog. No production app source changes.

## WADB3.2 FPS test

WADB3.1 passed 20 PING, 10 metrics and 10 structured foreground requests; all eight CPU rows returned. WADB3.2 adds a separate Test FPS helper button. Auto connect, press it, then switch to an already running game within five seconds and keep it rendering until the test finishes. Uses existing RootMetricsHelper H/S (direct layer list), L (direct latency), H/C (direct counter), T (foreground) commands. Measures layer list, ten latency queries and two counter reads, reports timestamp advancement and a diagnostic presentation rate. Idle or unsupported latency layers may return no valid timestamps; the independent counter test still runs. No claim of actual FPS parity or measurement accuracy yet; counter delta is not converted to FPS. No app data writes or additional listening endpoint. Existing helper test remains available. WADB3.2 is untested.

## WADB3.2.1 background test

WADB3.2 returned only the probe's own foreground layer and took 58–73 seconds after the user switched away. Background suspension is suspected, not yet proven. WADB3.2.1 starts a non-exported, short-lived foreground service from the visible activity for the FPS test, waits for foreground promotion before launching the helper, rejects the probe itself as target, and waits up to 25 seconds for a stable non-probe foreground app. The service stops on completion, cancellation cleanup or activity destruction. No foreground service is used for the ordinary telemetry probe or connection recovery. The user should keep the game rendering until the ongoing FPS test notification disappears, then return to the probe. If notification permission is denied, foreground service can still run but notification shade visibility may differ. OEM background restrictions may still interfere; no exemption or wakelock is requested. This patch is untested.

## WADB3.2.2

WADB3.2.1 still did not finish until returning to the activity (86 seconds). WADB3.2.2 moves the actual FPS worker and its own authenticated localhost ADB transport into the non-exported :fpsprobe foreground service process, not just a service that raises the activity process importance. It uses the last successfully verified port and loads only an existing identity; no new pairing key is created. The production helper's owner watchdog tracks the service process. Results are delivered by a private ResultReceiver; logcat tag OnyxWadbFps records progress and timing even if the activity is suspended. The test service stops itself on completion. UI cancellation requests service stop and interrupts its worker; underlying ADB calls remain cooperatively cancellable. Countdown wall time and largest wake gap are logged. OEM per-package freezing may still affect both processes. No wake lock or battery exemption. Device test required; master unchanged.

## WADB3.2.3

WADB3.2.2 device testing confirmed the :fpsprobe process was frozen by the kernel while the foreground service was active (cgroup.events reported frozen 1). The OEM component responsible is not established. This patch changes only the Android 14+ foreground service classification to specialUse, matching production ONYX, with its required manifest permission and use-case property. Android 11–13 retain the legacy foreground promotion. The separate process, saved ADB identity, helper protocol, test duration, and countdown/wake-gap diagnostics are unchanged. No overlay, wake lock, battery exemption or additional polling is introduced. Compare the same game and battery/Game Turbo settings as the previous run. Keep the game rendering until the FPS notification disappears; if it stays after about 45 seconds, return to the probe and collect OnyxWadbFps logs and, where readable, the service process cgroup.events while the game is foreground. The test remains local and experimental; changing the foreground service type is not proof that HyperOS will stop freezing it. Master is unchanged.

## WADB3.2.4

WADB3.2.3 successfully registered specialUse but still reported a 96,065 ms worker wake gap while the game was foreground. This patch adds one user-authorized, visible, non-focusable and touch-through test label in the same service process. It displays ONYX · FPS TEST, not a fabricated live FPS number. The worker starts only after the window attaches; the window is removed when the test completes or is stopped. Grant Display over other apps to the probe before testing. Keep production ONYX overlay disabled during this comparison. The foreground service type, process, helper and timing protocol are unchanged; no wakelock, battery exemption or background polling added. Confirm the label remains visible over the game, and collect the same logcat output. If the label is not visible or the window does not attach, report that separately from the freezing result. Master unchanged.

## WADB3.3

WADB3.2.4 passed one MLBB test on the user device: 101 ms largest countdown wake gap, 10/10 valid latency replies, 120.1 diagnostic presentation FPS, and 9.55 s total runtime. WADB3.3 retains the short test and adds an explicit 180-second live FPS mode (210-second service watchdog, 240-second activity watchdog). It uses the same visible touch-through window, same authenticated persistent helper and specialUse service. The worker polls foreground and latency about four times a second, bounds candidate discovery, resets timestamp history on target changes, validates ring overlap, rejects long gaps, and updates FPS from new unique presentations per elapsed window of at least one second. No previous-app FPS is retained on detected switches. Unsupported or stale layers display -- FPS; there is no counter fallback, reconnect or production estimator in this patch. Ten-second heartbeat logs and final summary report query latency, valid replies, transitions and loop gaps. Stop via notification or the activity Cancel button. Cleanup removes the window and notification; upstream transport cancellation remains cooperative. Test with production ONYX overlay disabled first, then compare a separate run at the same game cap. Master unchanged.

## WADB3.4.1

WADB3.3 passed 180.2 seconds, 704/704 valid latency replies, 16.51 ms average latency query, 252 ms largest loop gap, app switching and notification cancellation on one HyperOS device. WADB3.4.1 adds three- and ten-minute live tests, one helper metrics request per second, aggregate CPU usage and peak current CPU clock, GPU usage and recognized Hz clock paths, RAM via ActivityManager, diagnostic battery power magnitude (not signed/calibrated), battery temperature and classified CPU/GPU/SoC thermal readings. Unknown formats show --; these are not production ONYX telemetry parity or calibrated values. GPU discovery is rate limited and successful paths are reused. Foreground polls are spaced 500 ms apart except validation, recent layer IDs cached up to eight packages, activity layers rechecked every 1.5 seconds for a better SurfaceView, and nonadvancing layers rediscovered sooner. Timing metrics are logged; serial metrics queries can delay FPS polling. No automatic reconnection or hidden-overlay recording in this patch; WADB3.4.2 will isolate recovery. Existing short test remains available. Master unchanged.

## WADB3.4.1.1

The first 180-second full telemetry run reported 127/127 metrics replies, 360.53 ms average and 4530.75 ms maximum metrics round trip; largest FPS loop gap 4582 ms, 11 timestamp resets, no GPU frequency/load readings. The recurring legacy GPU search can perform recursive sysfs scans and block the single request loop. Replace it with at most five pairs of known scalar GPU node probes through the helper before timed sampling, using searchMali=0 and GPU-only mask. Log raw replies and durations, retain only validated paths, and omit unavailable GPU bits for the rest of the run rather than repeatedly searching. Distinguish clock_mhz from Hz; other vendor formats may remain unavailable. SoC shows explicitly approximate CPU/GPU hotspot if no dedicated sensor is exposed. Slow metrics requests over 100 ms are logged separately. No changes to the helper or production master. This tests whether legacy scanning caused the stalls; if GPU paths are inaccessible to shell, they remain unavailable and require diagnosis. Serial I/O still can stall and further work may be needed.
