package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.onyx.perfmonitor.OverlayAutomation.Action.*;

public class OverlayFeatureTest {
    @Test public void autoStartTransfersBetweenGamesButDoesNotClaimManualWindows() {
        OverlayAutomation a = new OverlayAutomation();
        assertEquals(SHOW, a.update("a", false, true, false));
        assertEquals(NONE, a.update("", true, false, false));
        assertEquals(NONE, a.update("b", true, true, false));
        assertEquals(HIDE, a.update("home", true, false, false));
        assertEquals(NONE, a.update("a", true, true, false));
        assertEquals(NONE, a.update("home", true, false, false));
    }

    @Test public void manualStopSuppressesUntilExitAndKeepSurvivesExit() {
        OverlayAutomation a = new OverlayAutomation();
        assertEquals(SHOW, a.update("game", false, true, true));
        assertEquals(NONE, a.update("home", true, false, false));
        a.manualHide("game");
        assertEquals(NONE, a.update("game", false, true, true));
        assertEquals(NONE, a.update("home", false, false, false));
        assertEquals(SHOW, a.update("game", false, true, false));
        assertEquals(HIDE, a.disarm());
    }

    @Test public void newPeaksIgnoreDuplicateBatchesAndLostCursors() {
        FramePeakStream s = new FramePeakStream();
        FramePeakStream.Cursor c = new FramePeakStream.Cursor();
        long[] frames = {1000000, 17000000, 117000000, 133000000};
        assertEquals(0, c.read(s, frames, 2), 0);
        assertEquals(100, c.read(s, frames, 4), 0);
        assertEquals(0, c.read(s, frames, 4), 0);
        assertEquals(-1, c.read(s, new long[]{200000000, 216000000}, 2), 0);
        assertEquals(0, c.read(new FramePeakStream(), frames, 4), 0);
        OverlayGraphHistory h = new OverlayGraphHistory(60);
        s.offer("a", 85);
        s.offer("a", 16);
        assertTrue(s.drain(h));
        assertEquals(85, h.valueAt(0), 0);
        assertFalse(s.ready());
    }

    @Test public void slowFpsWindowKeepsSpikesAndOtherMetricsLive() {
        OverlayFpsWindow window = new OverlayFpsWindow();
        FramePeakStream stream = new FramePeakStream();
        OverlayGraphHistory history = new OverlayGraphHistory(60);
        String[] values = {"60", "", "16 ms", "5%", "", "", "", "", "", "", "", "SF"};
        for (int interval : new int[]{1000, 2000}) {
            assertSame(values, window.apply(values, 0, interval, this));
            assertFalse(window.due());
            String[] latest = values.clone();
            latest[0] = "48";
            latest[2] = "21 ms";
            latest[3] = "80%";
            for (int time = 500; time < interval; time += 500) {
                stream.offer("game", time == 500 ? 100 : 16);
                String[] held = window.apply(latest, time, interval, this);
                assertFalse(window.due());
                assertEquals("60", held[0]);
                assertEquals("16 ms", held[2]);
                assertEquals("80%", held[3]);
                assertEquals("48", latest[0]);
            }
            stream.offer("game", 17);
            assertSame(latest, window.apply(latest, interval, interval, this));
            assertTrue(window.due());
            assertTrue(stream.drain(history));
            assertEquals(100, history.valueAt(history.size() - 1), 0);
            assertFalse(stream.ready());
        }
    }

    @Test public void fpsWindowReleasesOnResetSourceDisplayAndRateChanges() {
        OverlayFpsWindow w = new OverlayFpsWindow();
        String[] a = {"60", "", "", "", "", "", "", "", "", "", "", "SF"};
        String[] b = a.clone();
        b[0] = "35";
        w.apply(a, 0, 2000, this);
        assertSame(b, w.apply(b, 200, 2000, new Object()));
        w.apply(a, 300, 2000, this);
        b[11] = "estimated";
        assertSame(b, w.apply(b, 400, 2000, this));
        w.reset();
        assertSame(a, w.apply(a, 500, 2000, this));
        for (int ms : new int[]{0, 250, 500}) {
            assertSame(b, w.apply(b, 600, ms, this));
            assertEquals(0, w.deadline());
        }
    }

    @Test public void fastTicksAreIndependentOfBaseRows() {
        OverlayPolling p = new OverlayPolling();
        int cpu = MetricMask.CPU_USAGE;
        for (int i = 0; i < 20; i++) {
            assertEquals(i % 4 == 0, p.plan(i * 250L, 1000, 1, "a", this, this, true, cpu, 250, cpu));
            assertEquals(250, p.delayMs);
        }
        assertTrue(p.plan(5000, 1000, 1, "b", this, this, true, cpu, 250, MetricMask.GPU_USAGE));
        assertEquals(1000, p.delayMs);
        assertTrue(p.plan(6000, 1000, 1, "b", this, this, false, cpu, 2000, cpu));
        assertTrue(p.customDue);
        assertTrue(p.plan(7000, 1000, 1, "b", this, this, false, cpu, 2000, cpu));
        assertFalse(p.customDue);
    }

    @Test public void temporaryWindowsDoNotCountAsLeavingAndRestoresKeepOwnership() {
        OverlayAutomation a = new OverlayAutomation();
        a.restore(false);
        assertEquals(NONE, a.update("com.android.permissioncontroller", true, false, false));
        assertEquals(NONE, a.update("com.android.systemui", true, false, false));
        assertEquals(HIDE, a.update("launcher", true, false, false));
        a.restore(true);
        assertEquals(NONE, a.disarm());
    }

    @Test public void fastUpdatesLeaveOtherMetricsAndRecorderUntouched() {
        Sample base = new Sample(), fast = new Sample();
        base.gpuLoadPercent = 24;
        base.timeMs = 177;
        fast.cpu[0] = 84;
        fast.gpuLoadPercent = 72;
        fast.frameIntervalsMs.addDouble(22);
        OverlayPolling.copyMetrics(fast, base, MetricMask.CPU_USAGE);
        assertEquals(84, base.cpu[0], 0);
        assertEquals(24, base.gpuLoadPercent, 0);
        assertEquals(177, base.timeMs);
        assertTrue(base.frameIntervalsMs.isEmpty());
    }

    @Test public void chartNavigationAnchorsPinchClampsPanAndResets() {
        ChartViewport w = new ChartViewport(1000);
        w.begin();
        assertTrue(w.scale(.5, .25));
        assertEquals(125, w.first);
        assertEquals(500, w.count);
        assertFalse(w.scale(.5, .25));
        w.begin();
        assertTrue(w.move(-2));
        assertEquals(500, w.first);
        assertTrue(w.move(2));
        assertEquals(0, w.first);
        w.begin();
        assertTrue(w.scale(.001, 1));
        assertEquals(10, w.count);
        assertEquals(490, w.first);
        w.begin();
        assertTrue(w.scale(2, .5));
        assertEquals(20, w.count);
        assertTrue(w.reset());
        assertEquals(0, w.first);
        assertEquals(1000, w.count);
        for (int n = 0; n <= 10; n++) {
            ChartViewport shortChart = new ChartViewport(n);
            shortChart.begin();
            assertFalse(shortChart.scale(.01, .5));
            assertFalse(shortChart.move(1));
        }
    }

    @Test public void frameStatsExcludeInvalidIntervalsAndCaptureGaps() {
        SessionData.DoubleList frames = new SessionData.DoubleList();
        for (double ms : new double[]{16, 8, -1, Double.NaN, 100000, 24}) frames.addDouble(ms);
        FrameChartData data = new FrameChartData(frames, java.util.Collections.emptySet());
        assertEquals(16, data.average, 0);
        assertEquals(8, data.minimum, 0);
        assertEquals(24, data.maximum, 0);
        assertTrue(data.gap(2, 5));
        assertEquals(-1, data.peak(2, 5));
    }

    @Test public void chartPreservesPeaksAndGapsAcrossBlocks() {
        SessionData.DoubleList frames = new SessionData.DoubleList();
        for (int i = 0; i < 100000; i++) frames.addDouble(i == 65231 ? 92 : 16);
        FrameChartData data = new FrameChartData(frames, java.util.Collections.singleton(938));
        assertEquals(65231, data.peak(0, 100000));
        assertEquals(92, data.maximum, 0);
        assertFalse(data.gap(0, 938));
        assertTrue(data.gap(938, 939));
    }
}
