package com.onyx.perfmonitor;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;

public class SessionConsistencyTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private static final String HEADER = "Time,App,FPS,Current,Voltage,Power,Battery,Temperature";

    private File session(String csv) throws IOException {
        File file = temp.newFile();
        Files.write(file.toPath(), csv.getBytes(StandardCharsets.UTF_8));
        assertTrue(SessionData.isValidSession(file));
        return file;
    }

    @Test public void cardIncludesEntireMultilineRecordAndSkipsQuotedMarker() throws Exception {
        File f = session("Summary\r\n\"foo\r\nPERFORMANCE READINGS\r\nbar\"\r\n"
                + "PERFORMANCE READINGS\r\n" + HEADER + "\r\n"
                + "00:00,app,60,-100,4,-.4,90,35\r\n"
                + "01:02:03.5,\"multi,\"\"line\"\"\r\napp\",120,-100,4,-.4,88,36");
        assertEquals(2, SessionData.load(f).times.size());
        assertArrayEquals(new double[]{2, 3723.5, 90, 90, 88},
                SessionsAdapter.readQuickSummaryJava(f), 1e-9);
    }

    @Test public void modernCardIgnoresLongTailAndUsesPreciseClock() throws Exception {
        File f = session("PERFORMANCE READINGS\n" + SessionCsvFormatter.headerLine(8)
                + "00:01,1250,\"one\ntwo\",60,-100,4,-.4,90,35,1,2,3,4,5,6,7,8\n"
                + "00:02,2250,app,,0,4,0,,35\n");
        assertArrayEquals(new double[]{2, 2.25, 60, 90, 90},
                SessionsAdapter.readQuickSummaryJava(f), 1e-9);
    }

    @Test public void extensionNameDoesNotShiftTemperature() throws Exception {
        File f = session("PERFORMANCE READINGS\n" + HEADER + ",Old Seconds per 1% drain\n"
                + "00:01,game,60,-100,4,-0.4,90,35,600\n");
        SessionData data = SessionData.load(f);
        assertEquals(35, data.temperature.get(0), 0);
        assertEquals(-1, data.secondsPerPercent.get(0), 0);
    }

    @Test public void excessiveGapCountDoesNotWrapNegative() throws Exception {
        File f = session("PERFORMANCE READINGS\n" + HEADER + ",Frame Capture Gaps\n"
                + "00:01,game,60,-100,4,-0.4,90,35,2147483647\n"
                + "00:02,game,60,-100,4,-0.4,90,35,1\n");
        assertEquals(Integer.MAX_VALUE, SessionData.load(f).frameCaptureGapCount);
    }

    @Test public void clockRollbackDuringPlateauRestartsDrainMeasurement() {
        BatteryDrainTracker t = new BatteryDrainTracker();
        t.observe(90, 1000, -1);
        t.observe(90, 61000, -1);
        assertEquals(-1, t.observe(89, 11000, -1), 0);
        assertEquals(30, t.observe(88, 41000, -1), 0);
    }

    @Test public void impossibleWindowDoesNotAllocateAnArray() {
        assertEquals(-1, FramePercentileCalculator.worstWindowedLowFps(
                Collections.singletonList(16.0), .01, Integer.MAX_VALUE), 0);
    }

    @Test public void closingLaneReleasesQueuedCallerImmediately() throws Exception {
        CountDownLatch workerBusy = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (WadbOfflineLane lane = new WadbOfflineLane("close-queued", false, () -> 0)) {
            java.lang.reflect.Field field = WadbOfflineLane.class.getDeclaredField("executor");
            field.setAccessible(true);
            ThreadPoolExecutor executor = (ThreadPoolExecutor) field.get(lane);
            executor.execute(() -> {
                workerBusy.countDown();
                try { release.await(5, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            });
            assertTrue(workerBusy.await(2, TimeUnit.SECONDS));
            FutureTask<Boolean> caller = new FutureTask<>(() -> {
                try {
                    lane.callDraining("pending", 10000, () -> "unexpected");
                    return false;
                } catch (IOException expected) {
                    return expected.getCause() instanceof java.util.concurrent.CancellationException;
                }
            });
            Thread thread = new Thread(caller);
            thread.setDaemon(true);
            thread.start();
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (executor.getQueue().isEmpty() && System.nanoTime() < until) Thread.sleep(1);
            assertFalse(executor.getQueue().isEmpty());
            lane.close();
            assertTrue(caller.get(2, TimeUnit.SECONDS));
        } finally {
            release.countDown();
        }
    }

    @Test public void shorterLegacyRecordingSurvivesHeaderChanges() throws Exception {
        File dir = temp.getRoot();
        File rows = new File(dir, "overlay_session_rows.tmp");
        byte[] original = (HEADER + "\n00:01,game,60,-100,4,-.4,90,35\n").getBytes(StandardCharsets.UTF_8);
        Files.write(rows.toPath(), original);
        assertTrue(OverlaySessionRecorder.preserveUnfinishedRows(rows, dir));
        java.util.List<String> backups = SessionFileManager.listRecoveryFileNames(dir);
        assertEquals(1, backups.size());
        assertArrayEquals(original, Files.readAllBytes(new File(dir, backups.get(0)).toPath()));
        assertTrue(SessionFileManager.recoverSessionFile(dir, backups.get(0), "Test", "16"));
        File[] saved = dir.listFiles((folder, name) -> name.endsWith(".csv"));
        assertNotNull(saved);
        assertEquals(1, saved.length);
        assertEquals(60, SessionData.load(saved[0]).fps.get(0), 0);
    }

    @Test public void emptyCurrentRecordingDoesNotCreateRecovery() throws Exception {
        File dir = temp.getRoot();
        File rows = new File(dir, "overlay_session_rows.tmp");
        Files.write(rows.toPath(), SessionCsvFormatter.headerLine().getBytes(StandardCharsets.UTF_8));
        assertTrue(OverlaySessionRecorder.preserveUnfinishedRows(rows, dir));
        assertFalse(rows.exists());
        assertTrue(SessionFileManager.listRecoveryFileNames(dir).isEmpty());
    }

    @Test public void corruptCompleteRowDoesNotDestroyOnlyRecoveryCopy() throws Exception {
        File dir = temp.getRoot();
        File rows = new File(dir, "overlay_recovery_2026-12-01_01-02-03.tmp");
        byte[] original = (HEADER + "\n00:01,game,60,-100,4,-.4,90,35\n"
                + "corrupt,game,60,-100,4,-.4,90,35\n").getBytes(StandardCharsets.UTF_8);
        Files.write(rows.toPath(), original);
        assertFalse(SessionFileManager.recoverSessionFile(dir, rows.getName(), "Test", "16"));
        assertArrayEquals(original, Files.readAllBytes(rows.toPath()));
        assertFalse(new File(dir, "session_2026-12-01_01-02-03.csv").exists());
    }

    @Test public void frameCompatibilityKeepsSourceIndicesAndSkipsUnusedCapacity() {
        double[] a = {.001, 16, .0001, .0005, 8};
        assertSame(a, OnyxNative.nativeIntervals(a, 2));
        assertArrayEquals(new double[]{.001, 16, 0, 0, 8},
                OnyxNative.nativeIntervals(a, 5), 0);
        assertArrayEquals(new double[]{.001, 16, .0001, .0005, 8}, a, 0);
    }

    @Test public void cardCacheInvalidatesChangedOrRemovedFiles() {
        SessionItem item = new SessionItem("a.csv", 1, 0, "phone", true, "a", 500);
        assertTrue(item.sameStatsSource(new SessionItem("a.csv", 1, 0, "phone", true, "a", 500)));
        assertFalse(item.sameStatsSource(new SessionItem("a.csv", 2, 0, "phone", true, "a", 500)));
        assertFalse(item.sameStatsSource(new SessionItem("a.csv", 1, 0, "phone", true, "a", 501)));
        assertFalse(item.sameStatsSource(null));
    }
}
