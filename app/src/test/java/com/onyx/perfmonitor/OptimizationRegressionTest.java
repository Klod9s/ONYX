package com.onyx.perfmonitor;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.*;

public class OptimizationRegressionTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private static final String LEGACY = "Time,App,FPS,Current,Voltage,Power,Battery,Temperature";
    private static final String PREAMBLE = "SESSION INFO\nDevice,Test phone\nPERFORMANCE READINGS\n";
    private static final String ROW = "00:01,game,60,-100,4,-0.4,90,35";

    private File file(String csv) throws IOException {
        File f = temp.newFile();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(csv.getBytes(StandardCharsets.UTF_8));
        }
        return f;
    }

    @Test public void currentCsvAndMultilineMetadataRoundTrip() throws Exception {
        Sample s = new Sample();
        s.timeMs = 1250;
        s.app = "Game, \"quoted\"\nname";
        s.fps = 60;
        s.battery = 90;
        StringBuilder csv = new StringBuilder("SESSION INFO\r\nDevice,\"Test, phone\"\r\n"
                + "Summary\r\n\"Summary with \"\"quotes\"\"\r\nsecond line\"\r\n"
                + "PERFORMANCE READINGS\r\n");
        SessionCsvFormatter.appendHeader(csv);
        SessionCsvFormatter.appendSample(csv, s);
        File f = file(csv.toString());
        assertTrue(SessionData.isValidSession(f));
        SessionData data = SessionData.load(f);
        assertNotNull(data);
        assertEquals(1, data.times.size());
        assertEquals(1.25, data.times.get(0), 0.0001);
        assertEquals(s.app, data.apps.get(0));
    }

    @Test public void acceptsLegacyFractionalTimesAndSparseTrailingColumns() throws Exception {
        String header = LEGACY.replace("App", "Unused")
                .replace("Temperature", "Seconds per 1% drain,Temperature")
                + ",CPU0,CPU1";
        File f = file(PREAMBLE + header + "\n"
                + "00:00:01.500,game,60,-100,4,-0.4,90,600,35\n"
                + "00:02,game,61,-100,4,-0.4,90,600");
        assertTrue(SessionData.isValidSession(f));
        SessionData data = SessionData.load(f);
        assertNotNull(data);
        assertEquals(Arrays.asList(1.5, 2.0), data.times);
        assertEquals(600.0, data.secondsPerPercent.get(0), 0.001);
    }

    @Test public void acceptsMissingOptionalModernTrailingMetrics() throws Exception {
        String header = SessionCsvFormatter.headerLine(8);
        File f = file(PREAMBLE + header + "00:01,1000,game,60,-100,4,-0.4,90\n");
        assertTrue(SessionData.isValidSession(f));
        assertNotNull(SessionData.load(f));
    }

    @Test public void rejectsMisorderedOrLookalikeHeaders() throws Exception {
        for (String header : new String[]{
                "Timestamp,App,NotFPS,Current,Voltage,Power,Battery,Temperature",
                "Time,App,Current,FPS,Voltage,Power,Battery,Temperature",
                LEGACY + ",Time (ms)",
                "Time,App,FPS,Current,Voltage,Power,Battery,NotTemperature"}) {
            assertFalse(header, SessionData.isValidSession(file(PREAMBLE + header + "\n" + ROW)));
        }
    }

    @Test public void rejectsCorruptTailAfterValidFirstRow() throws Exception {
        String start = PREAMBLE + LEGACY + "\n" + ROW + "\n";
        for (String bad : new String[]{
                "00:02,game,60",
                "not-a-time,game,60,-100,4,-0.4,90,35",
                "00:02:,game,60,-100,4,-0.4,90,35",
                "00:02,ga\"me\",60,-100,4,-0.4,90,35",
                "00:02,\"game\"suffix,60,-100,4,-0.4,90,35",
                "00:02,\"game,60,-100,4,-0.4,90,35",
                ROW + ",unexpected"}) {
            assertFalse(bad, SessionData.isValidSession(file(start + bad)));
        }
    }

    @Test public void acceptsLargeRealisticFrameBatchButRejectsOversizedRecord() throws Exception {
        String header = SessionCsvFormatter.headerLine(8);
        String[] cols = new String[header.trim().split(",", -1).length];
        Arrays.fill(cols, "");
        cols[0] = "00:01";
        cols[1] = "1000";
        cols[2] = "game";
        cols[3] = "120";
        StringBuilder frames = new StringBuilder();
        for (int i = 0; i < 20000; i++) {
            if (i > 0) frames.append(';');
            frames.append("16.667");
        }
        cols[31] = "\"" + frames + "\"";
        assertTrue(SessionData.isValidSession(file(PREAMBLE + header + String.join(",", cols))));
        char[] huge = new char[300000];
        Arrays.fill(huge, 'x');
        assertFalse(SessionData.isValidSession(file(new String(huge))));
        assertFalse(SessionData.isValidSession(file(PREAMBLE + LEGACY + "\n"
                + "00:01,\"" + new String(huge) + "\",60,-100,4,-0.4,90,35")));
    }

    @Test public void crlfAndEscapedQuotesAcrossReaderChunks() throws Exception {
        char[] prefix = new char[8191];
        Arrays.fill(prefix, 'a');
        String app = new String(prefix) + "\"quoted\"";
        String escaped = "\"" + app.replace("\"", "\"\"") + "\"";
        File f = file(PREAMBLE.replace("\n", "\r\n") + LEGACY + "\r\n"
                + "00:01," + escaped + ",60,-100,4,-0.4,90,35\r\n"
                + "00:02,game,60,-100,4,-0.4,89,35");
        assertTrue(SessionData.isValidSession(f));
        assertEquals(app, SessionData.load(f).apps.get(0));
    }

    @Test public void overlayFpsSourceUsesSameFormulaProtectionAsFormatter() {
        Sample sample = new Sample();
        for (String value : new String[]{"  =1+1", "\t+1", "  -1", " @SUM(A1)", "a,b", "a\"b"}) {
            sample.fpsSource = value;
            StringBuilder row = new StringBuilder();
            OverlaySessionRecorder.appendRow(row, sample);
            assertTrue(value, row.toString().contains("," + SessionCsvFormatter.quoteSafeText(value) + ","));
        }
    }

    @Test public void batteryDrainMeasuresFullPlateauAndMultiPercentDrop() {
        BatteryDrainTracker tracker = new BatteryDrainTracker();
        assertEquals(-1, tracker.observe(90, 0, -1), 0);
        assertEquals(-1, tracker.observe(90, 500, -1), 0);
        assertEquals(-1, tracker.observe(90, 59999, -1), 0);
        assertEquals(60, tracker.observe(89, 60000, -1), 0);
        assertEquals(30, tracker.observe(87, 120000, -1), 0);
    }

    @Test public void batteryDrainResetsOnChargeClockResetAndNewSession() {
        BatteryDrainTracker tracker = new BatteryDrainTracker();
        tracker.observe(90, 0, -1);
        assertEquals(-1, tracker.observe(91, 10000, -1), 0);
        assertEquals(-1, tracker.observe(-1, 20000, -1), 0);
        assertEquals(30, tracker.observe(90, 40000, -1), 0);
        assertEquals(-1, tracker.observe(89, 100, -1), 0);
        assertEquals(1, tracker.observe(88, 1100, -1), 0);
        tracker.reset();
        assertEquals(7, tracker.observe(50, 0, 7), 0);
        assertEquals(1, tracker.observe(49, 1000, -1), 0);
    }

    @Test public void overlayTapAndDragHaveDistinctActions() {
        OverlayDragGesture g = new OverlayDragGesture();
        g.begin(4);
        assertTrue(g.canMove(0));
        assertFalse(g.canMove(1));
        assertFalse(g.move(false));
        assertEquals(OverlayDragGesture.TOGGLE, g.finish());
        g.begin(7);
        assertTrue(g.move(true));
        assertTrue(g.move(false));
        assertEquals(OverlayDragGesture.SAVE, g.finish());
        assertEquals(OverlayDragGesture.NONE, g.finish());
    }

    @Test public void overlayMultiTouchNeverTogglesRecording() {
        OverlayDragGesture g = new OverlayDragGesture();
        g.begin(4);
        g.additionalPointer();
        assertEquals(OverlayDragGesture.NONE, g.pointerUp(8));
        assertTrue(g.active());
        assertEquals(OverlayDragGesture.NONE, g.finish());
        g.begin(4);
        g.additionalPointer();
        assertTrue(g.move(true));
        assertEquals(OverlayDragGesture.SAVE, g.pointerUp(4));
        assertFalse(g.canMove(0));
        assertEquals(OverlayDragGesture.NONE, g.finish());
    }

    @Test public void cancelledOverlayCannotSaveOldPointerPosition() {
        OverlayDragGesture g = new OverlayDragGesture();
        g.begin(3);
        g.move(true);
        g.cancel(); // Profile/display change or lock transition.
        assertEquals(OverlayDragGesture.NONE, g.pointerUp(3));
        assertEquals(OverlayDragGesture.NONE, g.finish());
        assertFalse(g.canMove(0));
        g.begin(5);
        assertEquals(OverlayDragGesture.TOGGLE, g.finish());
    }

    @Test public void frameStatsUseSameMinimumIntervalForAverageAndWindows() {
        java.util.List<Double> iv = new java.util.ArrayList<>(java.util.Collections.nCopies(999, 10.0));
        iv.add(0.0001);
        assertEquals(999, FramePacingSummaryCalculator.calculate(iv).validIntervalCount);
        assertEquals(-1, FramePercentileCalculator.averageLowFps(iv, 0.01), 0);
        assertEquals(-1, FramePercentileCalculator.worstWindowedLowFps(iv, 0.01, 1000), 0);
        iv.set(999, 0.001);
        assertEquals(1000, FramePacingSummaryCalculator.calculate(iv).validIntervalCount);
        assertEquals(100, FramePercentileCalculator.averageLowFps(iv, 0.01), 0.001);
        assertEquals(100, FramePercentileCalculator.worstWindowedLowFps(iv, 0.01, 1000), 0.001);
    }

    @Test public void setupLeaseIsIdempotentEvenWhenCleanupPathsOverlap() throws Exception {
        WadbIdentityGate gate = new WadbIdentityGate();
        WadbIdentityGate.Lease first = gate.acquire(false);
        WadbIdentityGate.Lease other = gate.acquire(false);
        assertNotNull(first);
        assertNotNull(other);
        Thread a = new Thread(first::close);
        Thread b = new Thread(first::close);
        a.start();
        b.start();
        a.join(2000);
        b.join(2000);
        assertFalse(a.isAlive());
        assertFalse(b.isAlive());
        assertNull(gate.acquire(true));
        other.close();
        try (WadbIdentityGate.Lease reset = gate.acquire(true)) {
            assertNotNull(reset);
        }
    }

    @Test public void cancelledQueuedWadbCallReleasesBusyAndQueueSlot() throws Exception {
        CountDownLatch occupied = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicBoolean ran = new AtomicBoolean();
        try (WadbOfflineLane lane = new WadbOfflineLane("queued-cancel", false, () -> 0)) {
            // Hold the actual worker before a submitted request starts. This
            // makes the previously rare cancellation window deterministic.
            Field field = WadbOfflineLane.class.getDeclaredField("executor");
            field.setAccessible(true);
            ThreadPoolExecutor executor = (ThreadPoolExecutor) field.get(lane);
            executor.execute(() -> {
                occupied.countDown();
                try { release.await(5, TimeUnit.SECONDS); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            });
            assertTrue(occupied.await(2, TimeUnit.SECONDS));
            try {
                lane.call("queued", 20, () -> { ran.set(true); return "unexpected"; });
                fail("Queued call should time out");
            } catch (IOException expected) {
                assertTrue(expected.getMessage().contains("timeout"));
            }
            assertFalse(ran.get());
            assertTrue("Cancelled work must not occupy the one-entry queue", executor.getQueue().isEmpty());
            release.countDown();
            assertEquals("fresh", lane.call("fresh", 2000, () -> "fresh"));
            assertFalse(ran.get());
        } finally {
            release.countDown();
        }
    }
}
