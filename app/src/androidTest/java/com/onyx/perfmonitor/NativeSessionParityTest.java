package com.onyx.perfmonitor;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import static org.junit.Assert.*;

/** Exercises the real packaged JNI library, not the JVM fallback. */
@RunWith(AndroidJUnit4.class)
public class NativeSessionParityTest {
    @Test public void packagedLibraryComputesElapsedTimeLowsDirectly() {
        assertTrue(OnyxNative.isAvailable());
        // Bypass the Java fallback so an outdated packaged library fails this test.
        double[] intervals = {10, 10, 10, 10, 10, 30, 30, 30, 30, 30};
        double[] stats = OnyxNative.computeFrameStats(intervals, intervals.length,
                null, 0, null, 0, 1.0, intervals.length);
        assertNotNull(stats);
        // Ten frames in 200 ms give 50 FPS for both the session and the full window.
        assertEquals(50.0, stats[9], 1e-8);
        assertEquals(50.0, stats[10], 1e-8);
    }

    @Test public void frameStatsMatchJava() {
        assertTrue("Native library must load on the test device", OnyxNative.isAvailable());
        Random random = new Random(20261212L);
        for (int n : new int[]{1, 10, 999, 1000, 1001, 1500, 10000, 10001, 60000}) {
            SessionData.DoubleList intervals = new SessionData.DoubleList();
            SessionData.DoubleList refresh = new SessionData.DoubleList();
            Set<Integer> gaps = new HashSet<>();
            for (int i = 0; i < n; i++) {
                double v = i % 113 == 0 ? 11000 : i % 97 == 0 ? Double.NaN
                        : i % 89 == 0 ? -1 : i % 13 == 0 ? 50 : 8 + random.nextInt(8);
                intervals.addDouble(v);
                if (i < n - 1) refresh.addDouble(i % 7 == 0 ? -1 : i % 2 == 0 ? 8.0 : 16.0);
                if (i > 0 && i % 3071 == 0) gaps.add(i);
            }
            for (double p : new double[]{0.01, 0.001, 1.0}) {
                compare(intervals, refresh, gaps, p, p == 0.001 ? 10000 : 1000);
            }
        }
        // Continuous windows, odd/even median, repeated boundaries and a capture gap.
        for (int n : new int[]{1000, 1001, 2500, 10000, 20001}) {
            SessionData.DoubleList iv = new SessionData.DoubleList();
            SessionData.DoubleList rf = new SessionData.DoubleList();
            for (int i = 0; i < n; i++) { iv.addDouble(i % 5 == 0 ? 12 : 8); rf.addDouble(8); }
            Set<Integer> gaps = new HashSet<>();
            if (n > 1500) gaps.add(1500);
            compare(iv, rf, gaps, .01, 1000);
            compare(iv, rf, gaps, .001, 10000);
        }
    }

    private static void compare(SessionData.DoubleList iv, SessionData.DoubleList rf,
                                Set<Integer> gaps, double p, int window) {
        int[] g = new int[gaps.size()]; int i = 0;
        for (int v : gaps) g[i++] = v;
        double[] actual = OnyxNative.tryComputeFrameStats(iv.rawArray(), iv.size(),
                rf.rawArray(), rf.size(), g, g.length, p, window);
        assertNotNull("Native path must return results", actual);
        FramePacingSummaryCalculator.Result f = FramePacingSummaryCalculator.calculate(iv, rf);
        double[] expected = {f.averageFrameTimeMs, f.standardDeviationMs, f.hitchCount,
                f.jankCount, f.bigJankCount, f.recordingGapCount, f.recordingGapDurationMs,
                f.validIntervalCount, f.refreshRateIntervalCount,
                FramePercentileCalculator.averageLowFps(iv, p),
                FramePercentileCalculator.worstWindowedLowFps(iv, p, window, gaps)};
        for (i = 0; i < expected.length; i++) {
            double tolerance = i >= 2 && i <= 5 || i == 7 || i == 8 ? 0 : 1e-8;
            assertEquals("n=" + iv.size() + " p=" + p + " field=" + i,
                    expected[i], actual[i], tolerance);
        }
    }

    @Test public void subMicrosecondIntervalsMatchJavaValidityBoundary() {
        assertTrue(OnyxNative.isAvailable());
        SessionData.DoubleList iv = new SessionData.DoubleList();
        SessionData.DoubleList rf = new SessionData.DoubleList();
        for (int i = 0; i < 1000; i++) {
            iv.addDouble(i == 0 ? 0.0001 : i == 1 ? 0.001 : 16.667);
            rf.addDouble(16.667);
        }
        assertEquals(999, FramePacingSummaryCalculator.calculate(iv, rf).validIntervalCount);
        compare(iv, rf, new HashSet<>(), 0.01, 1000);
        compare(iv, rf, new HashSet<>(), 1.0, 1000);
    }

    @Test public void invalidJniLengthsReturnNull() {
        assertTrue(OnyxNative.isAvailable());
        assertNull(OnyxNative.computeFrameStats(new double[]{8}, 2, null, 0, null, 0, .01, 1000));
        assertNull(OnyxNative.computeFrameStats(new double[]{8}, 1, new double[0], 1, null, 0, .01, 1000));
        assertNull(OnyxNative.computeFrameStats(new double[]{8}, 1, null, 0, new int[0], 1, .01, 1000));
    }

    @Test public void quickSummaryMatchesJavaForModernAndLegacyCsv() throws Exception {
        assertTrue(OnyxNative.isAvailable());
        File dir = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getCacheDir();
        for (boolean modern : new boolean[]{true, false}) {
            File file = File.createTempFile("onyx-parity", ".csv", dir);
            try {
                String header = modern ? "Time,Time (ms),App,FPS,Current (mA),Voltage (V),Power (W),Battery (%),Temperature (°C)"
                        : "Time,App,FPS,Current (mA),Voltage (V),Power (W),Battery (%),Temperature (°C)";
                String rows = modern ? "00:00,0,\"app, name\",120,-100,4,-.4,90,35\n00:01,1250,app,60,-100,4,-.4,89,35\n00:02,2500,app,,0,4,0,,35\n"
                        : "00:00,\"app, name\",120,-100,4,-.4,90,35\n00:01,app,60,-100,4,-.4,89,35\n00:02,app,,0,4,0,,35\n";
                try (FileOutputStream out = new FileOutputStream(file)) {
                    out.write(("SESSION INFO\n\nPERFORMANCE READINGS\n" + header + "\n" + rows).getBytes(StandardCharsets.UTF_8));
                }
                double[] nativeResult = OnyxNative.tryReadSessionQuickSummary(file.getAbsolutePath());
                assertNotNull(nativeResult);
                assertArrayEquals(new double[]{3, modern ? 2.5 : 2, 90, 90, 89}, nativeResult, 1e-9);
                assertArrayEquals(SessionsAdapter.readQuickSummaryJava(file), nativeResult, 1e-9);
            } finally { assertTrue(file.delete()); }
        }
    }

    @Test public void importedCardHonorsMultilineFieldsWhenNativeIsLoaded() throws Exception {
        assertTrue(OnyxNative.isAvailable());
        File dir = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getCacheDir();
        File file = File.createTempFile("onyx-multiline", ".csv", dir);
        try {
            String csv = "PERFORMANCE READINGS\n" + SessionCsvFormatter.headerLine(8)
                    + "00:01,1250,\"one\ntwo\",60,-100,4,-.4,90,35,1,2,3,4,5,6,7,8\n";
            try (FileOutputStream out = new FileOutputStream(file)) {
                out.write(csv.getBytes(StandardCharsets.UTF_8));
            }
            assertArrayEquals(new double[]{1, 1.25, 60, 90, 90},
                    OnyxNative.tryReadSessionQuickSummary(file.getAbsolutePath()), 1e-9);
        } finally {
            assertTrue(file.delete());
        }
    }

    @Test public void recoveredCardMatchesNativeMultilineSummary() throws Exception {
        assertTrue(OnyxNative.isAvailable());
        File cache = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getCacheDir();
        File dir = java.nio.file.Files.createTempDirectory(cache.toPath(), "onyx-recovery").toFile();
        try {
            File source = new File(dir, "overlay_recovery_2026-12-01_01-02-03.tmp");
            String csv = SessionCsvFormatter.headerLine(8)
                    + "00:01,1250,\"one\ntwo\",60,-100,4,-.4,90,35,1,2,3,4,5,6,7,8\n";
            java.nio.file.Files.write(source.toPath(), csv.getBytes(StandardCharsets.UTF_8));
            assertEquals(SessionFileManager.RecoveryResult.COMPLETE,
                    SessionFileManager.recoverRecording(dir, source.getName(), "Phone", "16", true));
            SessionItem item = SessionFileManager.loadHistoryItems(
                    null, dir, java.util.Collections.emptySet()).get(0);
            assertTrue(item.recovered);
            assertFalse(item.imported);
            File saved = new File(dir, item.fileName);
            double[] nativeResult = OnyxNative.tryReadSessionQuickSummary(saved.getAbsolutePath());
            assertArrayEquals(new double[]{1, 1.25, 60, 90, 90}, nativeResult, 1e-9);
            assertArrayEquals(nativeResult, SessionsAdapter.readQuickSummary(saved), 1e-9);
        } finally {
            File[] files = dir.listFiles();
            if (files != null) for (File file : files) file.delete();
            dir.delete();
        }
    }

    @Test public void uncommonNumericSyntaxUsesJavaFallback() throws Exception {
        assertTrue(OnyxNative.isAvailable());
        File cache = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getCacheDir();
        File file = File.createTempFile("onyx-fallback", ".csv", cache);
        try {
            String csv = "PERFORMANCE READINGS\n" + SessionCsvFormatter.headerLine(8)
                    + "00:01,1250,app,0x1.ep5,0,4,0,90d,35\n";
            java.nio.file.Files.write(file.toPath(), csv.getBytes(StandardCharsets.UTF_8));
            assertNull(OnyxNative.tryReadSessionQuickSummary(file.getAbsolutePath()));
            assertArrayEquals(new double[]{1, 1.25, 60, 90, 90},
                    SessionsAdapter.readQuickSummary(file), 1e-9);
        } finally {
            assertTrue(file.delete());
        }
    }

    @Test public void nativeLimitAppliesPerRecordEvenInLargeFiles() throws Exception {
        assertTrue(OnyxNative.isAvailable());
        File cache = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .getTargetContext().getCacheDir();
        File file = File.createTempFile("session_imported_", ".csv", cache);
        try {
            byte[] row = "00:01,1250,\"one\r\nname\",60,0,4,0,90,35\r\n".getBytes(StandardCharsets.UTF_8);
            try (java.io.BufferedOutputStream out = new java.io.BufferedOutputStream(new FileOutputStream(file))) {
                out.write(("Summary\n\"one\nPERFORMANCE READINGS\ntwo\"\nPERFORMANCE READINGS\n"
                        + SessionCsvFormatter.headerLine(8)).getBytes(StandardCharsets.UTF_8));
                for (int i = 0; i < 20000; i++) out.write(row);
            }
            assertTrue(file.length() > SessionData.MAX_RECORD_CHARS);
            double[] result = OnyxNative.tryReadSessionQuickSummary(file.getAbsolutePath());
            assertArrayEquals(new double[]{20000, 1.25, 60, 90, 90}, result, 1e-9);
            assertArrayEquals(SessionsAdapter.readQuickSummaryJava(file), result, 1e-9);
            try (FileOutputStream out = new FileOutputStream(file, true)) {
                byte[] invalid = new byte[SessionData.MAX_RECORD_CHARS + 1];
                java.util.Arrays.fill(invalid, (byte) 'x');
                out.write(invalid);
            }
            assertNull(OnyxNative.tryReadSessionQuickSummary(file.getAbsolutePath()));
            assertNull(SessionsAdapter.readQuickSummary(file));
        } finally {
            assertTrue(file.delete());
        }
    }

    @Test public void packagedBackendUsesElapsedTimeForBothLows() {
        assertTrue(OnyxNative.isAvailable());
        double[] values = new double[2000];
        java.util.Arrays.fill(values, 10);
        java.util.Arrays.fill(values, 1990, 1995, 20);
        java.util.Arrays.fill(values, 1995, 2000, 40);
        double[] stats = OnyxNative.tryComputeFrameStats(values, 2000, null, 0, null, 0, .01, 1000);
        assertNotNull(stats);
        assertEquals(50.0, stats[9], 1e-9);
        assertEquals(10000.0 / 300, stats[10], 1e-9);
    }
}
