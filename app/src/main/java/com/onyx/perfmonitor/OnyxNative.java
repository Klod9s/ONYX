package com.onyx.perfmonitor;

import java.io.File;

/**
 * Optional Rust JNI accelerator for persistent-FD sysfs reads, streaming
 * SurfaceFlinger pipe parsing, fast Sessions-tab CSV summaries, and native
 * frame-pacing statistics. Fails closed to false when unavailable (plain JVM
 * tests or builds without the .so), so callers fall back cleanly to Java.
 */
final class OnyxNative {
    private static final boolean AVAILABLE = loadLibrary();
    private static final java.util.concurrent.atomic.AtomicBoolean FRAME_USED =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static final java.util.concurrent.atomic.AtomicBoolean SUMMARY_USED =
            new java.util.concurrent.atomic.AtomicBoolean();
    private static volatile boolean frameDisabled, summaryDisabled, scalarSensorDisabled;

    private OnyxNative() {
    }

    static boolean isAvailable() {
        return AVAILABLE;
    }

    private static boolean loadLibrary() {
        try {
            System.loadLibrary("onyx_native");
            return true;
        } catch (Throwable ignored) {
            // app_process helpers (RootMetricsHelper / WadbOfflineMain) do not inherit
            // the app's java.library.path; resolve the .so from CLASSPATH instead.
        }
        try {
            String classpath = System.getenv("CLASSPATH");
            if (classpath == null || classpath.isEmpty()) return false;
            int sep = classpath.indexOf(File.pathSeparatorChar);
            String apkPath = sep > 0 ? classpath.substring(0, sep) : classpath;
            File apkFile = new File(apkPath);
            if (!apkFile.isFile()) return false;

            boolean is64 = is64BitProcess();
            String[] abiDirs = is64
                    ? new String[]{"arm64", "arm64-v8a", "x86_64"}
                    : new String[]{"arm", "armeabi-v7a", "x86"};
            File parent = apkFile.getParentFile();
            if (parent != null) {
                for (String dir : abiDirs) {
                    File candidate = new File(new File(new File(parent, "lib"), dir), "libonyx_native.so");
                    if (candidate.isFile()) {
                        try {
                            System.load(candidate.getAbsolutePath());
                            return true;
                        } catch (Throwable ignored) {
                        }
                    }
                }
            }

            // Direct-from-APK load when extractNativeLibs="false" (uncompressed aligned .so).
            String[] zipAbis = is64
                    ? new String[]{"arm64-v8a", "x86_64"}
                    : new String[]{"armeabi-v7a", "x86"};
            for (String abi : zipAbis) {
                try {
                    System.load(apkPath + "!/lib/" + abi + "/libonyx_native.so");
                    return true;
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private static boolean is64BitProcess() {
        try {
            return android.os.Process.is64Bit();
        } catch (Throwable ignored) {
            String arch = System.getProperty("os.arch", "");
            return arch.contains("64");
        }
    }

    // A successfully loaded library may still be incompatible with this
    // Java build. A missing symbol must not disable privileged monitoring.
    static String tryReadSensor(String path, boolean firstLine) {
        if (!AVAILABLE || scalarSensorDisabled) return null;
        try {
            return firstLine ? readSysfsFirstLine(path)
                    : "/proc/stat".equals(path) ? readProcStatCpuRows() : readSysfsWhole(path);
        } catch (LinkageError | RuntimeException failure) {
            scalarSensorDisabled = true;
            reportFallback("scalar-sensor", failure);
            return null;
        }
    }

    static native String readSysfsFirstLine(String path);

    static native String readMetricBlock(String plan, boolean cpu);

    static native String readSysfsWhole(String path);

    static native String readProcStatCpuRows();

    static native void clearSysfsFdCache();

    static native String parseSfCounterFromFd(int fd, String pkg, int timeoutMs, int maxBytes);

    static native String parseSfCompositionFromFd(int fd, int targetStack, int timeoutMs, int maxBytes);

    static native String filterSfLayersFromFd(int fd, int timeoutMs, int maxBytes, int maxOutBytes);

    // Guard session-only accelerators independently. Do not disable telemetry
    // just because a session JNI symbol is missing or a call fails.
    static double[] tryReadSessionQuickSummary(String path) {
        if (!AVAILABLE || summaryDisabled) return null;
        try {
            double[] result = readBoundedSessionQuickSummary(path);
            if (!finiteResult(result, 5) || result[0] <= 0) return null;
            reportUsed(SUMMARY_USED, "session-summary");
            return result;
        } catch (LinkageError | RuntimeException failure) {
            summaryDisabled = true;
            reportFallback("session-summary", failure);
            return null;
        }
    }

    // Detect the formula once, on first analysis. Both generations export the same JNI ABI.
    private static final class FrameBackend {
        static final boolean TIME_BASED = supportsTimeBasedLows();

        private static boolean supportsTimeBasedLows() {
            double[] probe = {10,10,10,10,10,30,30,30,30,30};
            double[] stats = computeFrameStats(probe, probe.length, null, 0, null, 0, 1.0, 10);
            return finiteResult(stats, 11) && Math.abs(stats[9] - 50) < 1e-8
                    && Math.abs(stats[10] - 50) < 1e-8;
        }
    }

    static double[] tryComputeFrameStats(double[] intervals, int count,
            double[] refreshPeriods, int refreshCount, int[] gaps, int gapCount,
            double percentile, int windowSize) {
        if (!AVAILABLE || frameDisabled) return null;
        try {
            boolean nativeLows = FrameBackend.TIME_BASED;
            double[] result = computeFrameStats(nativeIntervals(intervals, count), count, refreshPeriods,
                    refreshCount, gaps, gapCount, nativeLows ? percentile : 0.0, nativeLows ? windowSize : 0);
            if (!finiteResult(result, 11)) return null;
            if (!nativeLows) {
                FramePercentileCalculator.fillFrameLows(result, intervals, count, gaps, gapCount, percentile, windowSize);
            }
            reportUsed(FRAME_USED, "frame-stats");
            return result;
        } catch (OutOfMemoryError lowMemory) {
            // An unusual recording may require a compatibility copy. Let the
            // caller use the original arrays with Java for this session only.
            return null;
        } catch (LinkageError | RuntimeException failure) {
            frameDisabled = true;
            reportFallback("frame-stats", failure);
            return null;
        }
    }

    // Earlier packaged libraries accepted every positive interval. Mask only
    // sub-microsecond samples, keeping refresh and capture-gap indices aligned.
    static double[] nativeIntervals(double[] intervals, int count) {
        if (intervals == null || count > intervals.length) return intervals;
        double[] result = intervals;
        for (int i = 0; i < count; i++) {
            double ms = intervals[i];
            if (ms > 0 && ms < FramePacingSummaryCalculator.MIN_VALID_INTERVAL_MS) {
                if (result == intervals) result = java.util.Arrays.copyOf(intervals, count);
                result[i] = 0;
            }
        }
        return result;
    }

    private static boolean finiteResult(double[] result, int length) {
        if (result == null || result.length != length) return false;
        for (double value : result) if (!Double.isFinite(value)) return false;
        return true;
    }

    private static void reportUsed(java.util.concurrent.atomic.AtomicBoolean once, String operation) {
        if (once.compareAndSet(false, true))
            android.util.Log.i("OnyxNative", operation + " backend=rust");
    }

    private static void reportFallback(String operation, Throwable failure) {
        android.util.Log.w("OnyxNative", operation + " backend=java: "
                + failure.getClass().getSimpleName());
    }

    // Deliberately distinct symbol so an older, unbounded scanner cannot be
    // selected for large or imported files if an APK contains a stale library.
    private static native double[] readBoundedSessionQuickSummary(String path);

    static native double[] computeFrameStats(
            double[] intervals, int count,
            double[] refreshPeriods, int refreshCount,
            int[] gapIndices, int gapCount,
            double percentile, int windowSize);
}