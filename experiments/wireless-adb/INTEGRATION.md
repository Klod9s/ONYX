# WADB4 production integration

Integration branch only; master and the tested probe branch stay unchanged.

## WADB4.1 — transport foundation

Production app includes the tested dependency coordinates, an independent encrypted app-private identity, local discovery and a serial worker-owned connection/helper channel. Android 11+ only for Wireless ADB; existing app minSdk remains 26. No startup connection, permission prompt, UI entry point or monitoring-mode change is introduced. Pairing identity is not shared with the probe, and connection/recovery cannot generate a new identity. The helper is launched from the installed ONYX APK, with the existing PID/start-tick watchdog and verified PING. The channel invalidates itself after framing errors or timeouts. Production metric mask, event lanes, recovery and lifecycle wiring are later phases.

## First local build

Dependency locking and SHA-256 verification remain enabled. The new dependencies have not yet been resolved in this repository's production build; lock and verification files must be regenerated from actual resolved artifacts, reviewed and committed on this integration branch. Never disable verification to work around missing checksums.

From the integration branch, with the Android SDK and Gradle configured:

```powershell
.\gradlew.bat --no-configuration-cache --write-verification-metadata sha256 --write-locks :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
git diff -- app/gradle.lockfile gradle/verification-metadata.xml
.\gradlew.bat --no-configuration-cache :app:testDebugUnitTest :app:assembleDebug :app:lintDebug :app:assembleRelease
```

Review newly added/changed dependency checksums and versions against trusted upstream artifacts before accepting them. Check the release runtime license inventory and APK size/native ABIs before enabling WADB for users. The upstream ADB library states it has not undergone a security audit; review the implementation and local-only trust boundary before shipping. The prior experiment used identical dependencies; production resolution, native-library compatibility, lint and release packaging are not yet verified. No lockfile/checksum values are guessed.

After the build passes, regression-test existing Root and Shizuku modes. WADB4.2 adds the explicit pairing/connect UI and device smoke test. No release APK should be published from this branch yet.


## WADB4.2 — setup and smoke test

Monitor includes Wireless ADB (Experimental) on Android 11+. The existing themed dialog supports explicit notification pairing, manual pairing, current/saved/mDNS connection discovery and manual connection verification. The notification uses a non-exported receiver, unique one-shot token, two-minute session and in-memory input only; dismissing the dialog or activity cancels the session. Android 17 local-network and Android 13+ notification permissions are requested only on action; retry after granting. A connection test verifies the shell UID and production helper PING, attempts a foreground query, then closes both the stream and the connection. No live telemetry backend is enabled yet. Only the last verified port and encrypted identity survive. Test cancellation is cooperative; a blocked library call can finish before cleanup returns.

Test both UI styles, notification pairing, auto and manual connect, cancellation, wireless debugging off/on and saved identity after relaunch, then verify Root/Shizuku remain working. Use a debug build signed with the same key as the installed app. Check that `adb shell ps -A -o PID,ARGS | findstr onyx_wadb_helper` is empty after each test.


## WADB4.3.1 — first production monitoring integration

Opt in from the Wireless ADB dialog after successful connection verification. Single-display, non-recording monitoring only; multi-display and recording select the normal Root/Shizuku/Android mode for now. The WADB mode uses the production MetricMask, battery/CPU/GPU/thermal parsers and FpsDetector, with the same RootMetricsHelper running as the authenticated ADB UID. The Activity and overlay use a shared serial transport executor with generation-bound leases. No recursive GPU search occurs; a bounded list of known GPU candidates is tried, and unavailable metrics remain unavailable. Structured foreground polling and fixed compatibility requests are available; task listeners, hardware path profiles, complete recovery, recording and external-display parity are later work. A disconnected opted-in mode temporarily reports ANDROID while attempting a fresh authenticated connection; this is not the final recovery UI. Disable the experimental mode to restore normal automatic access selection. Pairing and the standalone connection test require live mode disabled.

Test debug/release/lint, then enable WADB on the phone, with the overlay and recording off first. Monitor status should become WADB and metrics update. Turn on overlay and switch to a game. Check foreground changes, FPS, CPU, RAM and power, compare Shizuku, then disable the option and verify normal mode returns and no helper remains. Test screen off/on and Activity-to-overlay handoff; report connection or helper failures. No claims of full feature parity yet.


## WADB4.3.3 — session recording

Single-display live WADB now stays selected when recording starts. Both app-owned and overlay-owned sessions use the existing production frame capture, recording buffers, CSV and session analysis. The WADB adapter disables sparse session shortcuts and counter deferral while capturing, retains the normal 450 ms FPS polling interval even at zero FPS, and rejects old recording-epoch frame batches. Helper identity changes invalidate the adapter and sampling baselines. CSV round-trip and capture-epoch regression tests added. No new CSV schema. Test healthy connected sessions first: start/stop from Monitor and overlay notification, verify Mode,WADB and frame intervals, lows, analysis and export. Multi-display and full interruption/recovery fidelity remain deferred; do not assume an uninterrupted session or accurate lows during disconnects. Existing session metadata records the last sampled access mode, not a mode history.
