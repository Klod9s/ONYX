# Resolution experiment for issue #11

The base commit is `15fb38f` on `experiment/session-groups-benchmark`. The optional metrics are included in v1.9.3. RES remains experimental. On one phone, the tester observed a live resolution change in Mobile Legends. Matched CPU, memory and battery measurements are still pending.

## Evidence and limits

[Samsung GPUWatch](https://developer.samsung.com/galaxy-gamedev/gpuwatch-userguide/gpuwatch_v2.html) labels RES as surface resolution. [Android 15 SurfaceFlinger](https://android.googlesource.com/platform/frameworks/native/+/refs/heads/android15-release/services/surfaceflinger/SurfaceFlinger.cpp) has a binary layer snapshot path separate from the full text dump. The [Perfetto layer schema](https://android.googlesource.com/platform/external/perfetto/+/0b7a36337d8cd8bf93adf6dd3eec94eaa2e3d1f2/protos/perfetto/trace/android/surfaceflinger_layers.proto) distinguishes active buffer dimensions from cropping and destination bounds.

DISP reuses the overlay display geometry. RES requests a one-shot binary snapshot through the privileged helper. The existing latency history and layer names alone do not supply width and height. No new full text dumps, tracing sessions, global TimeStats changes or recording columns are used. The binary snapshot still covers the layer tree and has a device-dependent cost. A dedicated helper worker limits reads to 1 MiB and 750 ms of pipe time. Display mapping is cached for up to 30 seconds per display lifetime. A new overlay or geometry change gets a new lifetime.

Only a visible buffer with the right package and stack can qualify. An accepted SurfaceView FPS sequence ID narrows the match when present. Without that ID, multiple candidates return N/A. TextureView-only games, unrecognized naming conventions and missing visibility metadata can also return N/A. A game that internally upscales may show the same RES at every quality setting.

The app schedules checks from existing sampling events, with one in-flight request, a five-second stable refresh, an eight-second maximum result age and failure retries after 2, 5 and then 30 seconds. Neither element starts FPS collection. Hiding or stopping the overlay stops new requests. An already started bounded read may finish, but its late result is discarded.

## Device validation

Run the normal JVM checks and Android tests on a connected test phone. In PowerShell from the repository root, use separate commands so a failed build is easy to identify.

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:connectedDebugAndroidTest
```

| Check | Required evidence | Status |
| --- | --- | --- |
| Android-only mode | DISP matches orientation and display changes. RES stays N/A. | Pending |
| Root, Shizuku, Wireless ADB | Run each separately with DISP only, RES only, both and neither. Disconnect and reconnect the helper. Confirm no stale readings. | Pending |
| Known-size SurfaceView | On a 1920 × 1080 display submit 1920 × 1080, 1600 × 900 and 1280 × 720 buffers without resizing the window. Verify the actual submitted sizes independently. | Pending |
| Samsung GPUWatch | Compare the same focused scene on a supported phone. Record layer identity, orientation, buffer dimensions and any disagreements. | Pending |
| Genshin Impact | Hold the same scene, change render resolution and allow the reading to settle. Record unchanged submitted buffers as such. | Verified on one phone. Both captures showed a 2119 × 979 active buffer on a 2772 × 1280 display, matching live RES. |
| DeX and secondary displays | Focus different apps on each display, then run the same package on both if possible. Move, disconnect and reconnect the overlay display. Check for cross-display readings. | Pending |
| Lifecycle | Rotate, change resolution, split the screen, switch A → B → A, hide via profile, sleep, wake, stop and restart. Verify invalidation and recovery. | Pending |
| FPS and recordings | Compare source, average FPS, worst 1%, frame-time variation, gaps and recording duration under matched conditions. Check overlay-only and recording runs separately. | Pending |

In **FPS Diagnostics**, choose the target display and return to the game within five seconds. Check the parsed stack, selected package and SurfaceView active buffer entry. This one-shot check requires a unique visible candidate because it runs outside the live FPS detector. With multiple surfaces it can report N/A even when live RES has an exact FPS match. Keep reports private until reviewed. Do not run diagnostics during overhead tests.

## Matched overhead runs

Use Python 3.9+ and an existing ADB connection. The script only reads process statistics and battery state. Use an unplugged phone over wireless ADB for charge measurements. Powered DeX docks may prevent discharge measurements. Keep brightness, refresh rate, temperature, battery range, game scene, FPS cap, access mode, recording and sampling settings comparable. Warm up the game first. Keep ADB connected in every run, including the baseline.

1. Run the base commit with the same existing overlay. Then run the v1.9.3 build with both elements disabled. This isolates the cost of the code when unused.
2. On the same build repeat with DISP only, RES only, and both. Confirm RES is actually producing a value when benchmarking the success path. Measure unsupported hardware separately.
3. Alternate run order and collect at least three matched pairs per mode. Record medians and the range across runs. A single charge-counter difference cannot establish battery overhead.

Example for Root, from this directory, with a 20-minute default. Use separate files for each run and change the build or layout between commands. Other modes are `shizuku`, `wadb` and `android`.

```powershell
python measure.py measure root base.json
python measure.py measure root disabled.json
python measure.py measure root both.json
python measure.py compare base.json disabled.json
python measure.py compare disabled.json both.json
```

The output gives the second run minus the first. CPU is cumulative process CPU time as a percentage of one core, with whole-second input precision. Memory is median RSS sampled every 30 seconds. Process RSS can include shared pages. App, helper and system-wide SurfaceFlinger are separate. Short-lived child processes can be missed. Battery is whole-device charge loss in mAh per hour, derived from the Android charge counter in µAh. Unsupported measurements, changed process IDs, charging and unusable charge deltas are reported as unavailable. Check absolute run values alongside differences.

## Local evidence

Synthetic tests cover the three example buffer sizes, ambiguous and missing layers, cross-display isolation, unsupported inputs, profile-style layout options, delayed replies, cache expiration, transport changes and shutdown. An OpenJDK 21 microbenchmark parsed an 8,442-byte synthetic snapshot with 120 layers. Median thread CPU time across seven batches of 5,000 reads was 4.84 µs with a known layer ID and 6.41 µs with unique-candidate selection. Allocated bytes per read were approximately 17.7 KB and 26.2 KB respectively. These are host parser measurements only. Binder, SurfaceFlinger snapshot creation, Android memory use, FPS impact and device battery cost remain unmeasured.
