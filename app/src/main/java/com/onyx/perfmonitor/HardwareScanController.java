package com.onyx.perfmonitor;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.Map;

/**
 * Runs one hardware path scan at a time, off the main thread, with the reader
 * for the current access mode. Started only by the user (Settings > Device
 * Check); nothing in the app starts it on its own.
 */
final class HardwareScanController {
    static final long SCAN_TIMEOUT_MS = 90_000;

    interface Listener {
        /** UI thread. total is 0 while candidates are still being listed. */
        void onProgress(int done, int total);

        /** UI thread. */
        void onFinished(Report report);
    }

    static final class Report {
        final HardwarePathScanner.Result.Kind kind;
        final String engineMode;
        final String message;
        /** Completed scans only. */
        final HardwarePathProfile profile;
        final boolean saved;

        final Map<String, Map<String, Integer>> pruneReasons;

        Report(HardwarePathScanner.Result.Kind kind, String engineMode, String message,
               HardwarePathProfile profile, boolean saved) {
            this(kind, engineMode, message, profile, saved, null);
        }

        Report(HardwarePathScanner.Result.Kind kind, String engineMode, String message,
               HardwarePathProfile profile, boolean saved,
               Map<String, Map<String, Integer>> pruneReasons) {
            this.kind = kind;
            this.engineMode = engineMode;
            this.message = message;
            this.profile = profile;
            this.saved = saved;
            this.pruneReasons = pruneReasons;
        }
    }

    private static final AtomicBoolean SCANNING = new AtomicBoolean(false);
    private static volatile AtomicBoolean activeCancel;

    private HardwareScanController() {
    }

    static boolean isScanning() {
        return SCANNING.get();
    }

    static void cancel() {
        AtomicBoolean cancel = activeCancel;
        if (cancel != null) cancel.set(true);
    }

    /** Returns false (and does nothing) when a scan is already running. */
    static boolean start(final MainActivity activity, final Listener listener) {
        if (HardwareDiagnosticsSettings.isRunning() || !SCANNING.compareAndSet(false, true)) return false;
        final AtomicBoolean cancel = new AtomicBoolean(false);
        activeCancel = cancel;

        Thread worker = new Thread(() -> {
            Report report;
            try {
                report = run(activity, listener, cancel);
            } catch (Throwable t) {
                report = new Report(HardwarePathScanner.Result.Kind.FAILED, "",
                        "The scan could not run on this device.", null, false);
            } finally {
                activeCancel = null;
                SCANNING.set(false);
            }
            final Report finished = report;
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing()) listener.onFinished(finished);
            });
        }, "OnyxPathScanMain");
        worker.setDaemon(true);
        worker.start();
        return true;
    }

    private static Report run(MainActivity activity, Listener listener, AtomicBoolean cancel) {
        String engineMode = activity.monitoringEngine.awaitHardwareProfileMode(cancel::get);
        if (cancel.get()) {
            return new Report(HardwarePathScanner.Result.Kind.CANCELLED, engineMode,
                    "Scan cancelled.", null, false);
        }
        if ("CHECKING".equals(engineMode)) {
            return new Report(HardwarePathScanner.Result.Kind.FAILED, engineMode,
                    "Access detection is still in progress. Try again.", null, false);
        }
        String modeName = "ROOT".equals(engineMode) || "SHIZUKU".equals(engineMode) || "WADB".equals(engineMode)
                ? engineMode : "NONE";

        PathReader reader;
        if ("ROOT".equals(engineMode)) {
            reader = new RootPathReader();
        } else if ("SHIZUKU".equals(engineMode)) {
            IOnyxUserService service = activity.shizukuService;
            if (!isShizukuAlive(service)) {
                activity.runOnUiThread(activity::startShizukuService);
                long deadline = android.os.SystemClock.elapsedRealtime() + 2500;
                while (!cancel.get() && android.os.SystemClock.elapsedRealtime() < deadline) {
                    service = activity.shizukuService;
                    if (isShizukuAlive(service)) break;
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            if (!isShizukuAlive(service)) {
                return new Report(HardwarePathScanner.Result.Kind.FAILED, engineMode,
                        "Shizuku is not connected yet. Open Shizuku, then try again.", null, false);
            }
            reader = new ShizukuPathReader(service);
        } else if ("WADB".equals(engineMode) && android.os.Build.VERSION.SDK_INT >= 30) {
            reader = new WirelessAdbPathReader(activity, cancel::get);
        } else {
            reader = new DirectPathReader();
        }

        HardwarePathProfileManager manager = HardwarePathProfileManager.get(activity);
        HardwarePathScanner.Result result = new HardwarePathScanner().scan(
                modeName, manager.fingerprint(), System.currentTimeMillis(), reader,
                (done, total) -> activity.runOnUiThread(() -> {
                    if (!activity.isFinishing()) listener.onProgress(done, total);
                }),
                cancel, SCAN_TIMEOUT_MS);

        if (result.kind != HardwarePathScanner.Result.Kind.COMPLETED) {
            // Nothing is saved: the previous profile (or the defaults) stays in charge.
            return new Report(result.kind, engineMode, result.message, null, false);
        }
        if (cancel.get() || ("WADB".equals(engineMode)
                && (android.os.Build.VERSION.SDK_INT < 30 || !WirelessAdbBackend.selectedForDisplay(activity)))) {
            return new Report(HardwarePathScanner.Result.Kind.CANCELLED, engineMode,
                    "Scan cancelled.", null, false);
        }
        boolean saved = manager.save(result.profile);
        return new Report(result.kind, engineMode,
                saved ? "" : "The scan finished but its result could not be saved.",
                result.profile, saved, result.pruneReasons);
    }

    private static boolean isShizukuAlive(IOnyxUserService service) {
        return service != null
                && service.asBinder() != null
                && service.asBinder().pingBinder();
    }
}
