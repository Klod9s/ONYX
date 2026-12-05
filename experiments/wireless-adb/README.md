# WADB2.1 — Persistent Wireless ADB identity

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
3. Enter the pairing port and six-digit pairing code in the probe. Do not enter the IP address; the client is fixed to 127.0.0.1. No remote discovery or legacy TCP/5555 setup.
4. Return to the main Wireless debugging screen and enter the separate connection port. Connect.
5. Run the read-only probe. Verify id returns uid=2000(shell) on an ordinary non-root adbd, /proc/stat has CPU counters, SurfaceFlinger lists layers, and ActivityManager exposes foreground information. A failed or blank command is a compatibility finding.
6. Disconnect, force-stop the probe, reopen it, and connect with the current connection port without pairing again. Repeat after toggling Wireless debugging off/on and after a device reboot (re-enable Wireless debugging if required).
7. When finished, forget ONYX WADB Probe in Wireless debugging and turn Wireless debugging off. To reset a lost/corrupt local identity, also clear the probe app's data and pair again.

WADB2.1 stores its RSA identity and certificate in an atomic no-backup file encrypted with an Android Keystore AES-GCM key. WADB1 used a temporary identity, so the first WADB2.1 run requires a fresh pairing. The previous successful connection port is remembered for convenience, not assumed to remain valid. No automatic reconnect, port discovery or pairing notification is implemented yet. Never post pairing codes or unreviewed layer/app names. The probe has no arbitrary command input or telemetry upload. Connect and read have provisional bounds; the upstream pairing/open-stream operations may still block and require force-stopping the test app. WADB1 passed manual pairing, reconnect, shell telemetry and connection-loss tests on one Android 15 device. WADB2.1 storage and restart behavior are not yet device-tested.

## Plan after WADB1

- WADB2.1: persistent private identity, remembered connection port and manual reconnect.
- WADB2.2: local port discovery, explicit connection state and bounded cancellation/reconnect. Pairing notification/UI follow after that.
- WADB3: evaluate starting an authenticated shell-UID helper with app_process, reusing existing foreground/FPS/metrics logic where possible. No unauthenticated listening endpoint. Prefer a bounded local IPC channel over shell-per-sample.
- WADB4: introduce explicit Wireless ADB access mode, preserve Root/Shizuku behavior, test display scoping and recording.
- WADB5: compare telemetry parity, latency, recovery, CPU and battery overhead, APK growth, licensing and dependency verification.

Candidate upstream: https://github.com/MuntashirAkon/libadb-android/tree/3.1.1 (GPL-3.0-or-later OR Apache-2.0; transitive licenses require review).
