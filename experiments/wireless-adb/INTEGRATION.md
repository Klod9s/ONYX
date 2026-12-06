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
