package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.onyx.perfmonitor.OverlayAutomation.Action.*;

public class OverlayFeatureTest {
    @Test public void stickyRecoveryKeepsManualHideButDropsAttachmentFailure() {
        OverlayAutomation a = new OverlayAutomation();
        a.manualHide("game");
        OverlayAutomation restarted = new OverlayAutomation();
        restarted.manualHide(a.suppressedPackage());
        assertEquals(NONE, restarted.update("game", false, true, true));
        restarted.observe("launcher");
        assertEquals("", restarted.suppressedPackage());
        assertEquals(SHOW, restarted.update("game", false, true, true));
        restarted.attachmentFailed("game", 500);
        assertEquals("", restarted.suppressedPackage());
        restarted.manualShow();
        assertEquals(NONE, restarted.update("game", true, true, true));
        assertFalse(restarted.owned());
    }

    @Test public void renewalCanProveExitEvenIfNewerTaskSignalIsPending() {
        OverlayAutomation a = new OverlayAutomation();
        a.manualHide("game");
        for (String pkg : new String[]{"", null, "com.android.systemui", "com.android.permissioncontroller", "game"})
            assertEquals(NONE, a.update(pkg, false, true, true, 6000));
        assertTrue(a.observe("launcher"));
        assertEquals(SHOW, a.update("game", false, true, true, 12000));
        assertEquals(NONE, a.update("game", true, true, true, 18000));
        assertEquals(NONE, a.update("hidden", true, false, false, 24000));
        assertEquals(NONE, a.update("second", true, true, false, 25000));
        assertEquals(NONE, a.update("launcher", true, false, false, 26000));
    }

    @Test public void onlyTheLaunchingProfileSetsKeepUntilManualStop() {
        OverlayAutomation a = new OverlayAutomation();
        assertEquals(SHOW, a.update("first", false, true, true));
        assertEquals(NONE, a.update("second", true, true, false));
        assertTrue(a.owned());
        assertTrue(a.keep());
        assertEquals(NONE, a.update("home", true, false, false));
        assertEquals(NONE, a.update("first", true, true, false));
        assertTrue(a.keep());
        a.manualHide("second");
        assertEquals(NONE, a.update("second", false, true, true));
        assertEquals(NONE, a.update("home", false, false, false));
        assertEquals(SHOW, a.update("second", false, true, false));
        assertEquals(NONE, a.update("first", true, true, true));
        assertFalse(a.keep());
        assertEquals(HIDE, a.update("home", true, false, false));
    }

    @Test public void restoredOverlayRetainsLaunchPolicyAcrossHiddenAndAutoProfiles() {
        OverlayAutomation a = new OverlayAutomation();
        a.restore(true);
        assertEquals(NONE, a.update("game", true, true, false));
        assertEquals(NONE, a.update("hidden", true, false, false));
        assertEquals(NONE, a.disarm());
        assertFalse(a.owned());
        assertEquals(NONE, a.update("game", true, true, false));
        assertEquals(NONE, a.update("home", true, false, false));
        a.restore(false);
        assertEquals(NONE, a.update("game", true, true, true));
        assertEquals(HIDE, a.update("home", true, false, false));
    }

    @Test public void attachmentRetriesAreBoundedAndResetOnRealExit() {
        OverlayAutomation a = new OverlayAutomation();
        long now = 100;
        assertEquals(SHOW, a.update("game", false, true, true, now));
        for (long delay : new long[]{6000, 12000, 24000}) {
            a.attachmentFailed("game", now);
            assertFalse(a.owned());
            now += delay;
            assertEquals(NONE, a.update("game", false, true, true, now - 1));
            assertEquals(SHOW, a.update("game", false, true, true, now));
        }
        a.attachmentFailed("game", now);
        a.observe("com.android.systemui");
        assertEquals(NONE, a.update("game", false, true, true, 100000));
        assertEquals(SHOW, a.update("second", false, true, false, 100001));
        a.attachmentFailed("second", 100002);
        assertEquals(SHOW, a.update("game", false, true, true, 100003));
        a.manualHide("game");
        assertEquals(NONE, a.update("game", false, true, true, 200000));
    }

    @Test public void autoStartContinuesBetweenGamesButDoesNotClaimManualWindows() {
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
        assertEquals(16, c.read(s, new long[]{200000000, 216000000}, 2), 0);
        assertFalse(c.gap);
        assertEquals(1, c.count);
        assertEquals(16_000_000L, c.durationNs);
        assertEquals(-1, c.read(s, new long[]{500000000}, 1), 0);
        assertEquals(0, c.read(new FramePeakStream(), frames, 4), 0);
        OverlayGraphHistory h = new OverlayGraphHistory(60);
        s.offer("a", 1, batch(85, 1, 16));
        s.offer("a", 1, batch(16, 1, 16));
        assertTrue(s.drain(h, 500));
        assertEquals(85, h.valueAt(0), 0);
        assertFalse(s.ready());
    }

    private static FpsDetector.Result batch(float peak, int count, long durationMs) {
        FpsDetector.Result result = new FpsDetector.Result(60, "SF", false);
        result.peakMs = peak;
        result.peakCount = count;
        result.peakDurationNs = durationMs * 1_000_000L;
        return result;
    }

    @Test public void shortWrapsKeepOneGraphPointPerUpdateAndRealPausesBreakTheLine() {
        int owner = OverlayMetricsStore.nextSampleGeneration();
        FramePeakStream stream = new FramePeakStream();
        FramePeakStream.Cursor cursor = new FramePeakStream.Cursor();
        OverlayGraphHistory history = new OverlayGraphHistory(60);
        long[] times = new long[60];
        long t = 1_000_000_000L;
        for (int tick = 0; tick <= 121; tick++) {
            if (tick == 121) t += 3_000_000_000L;
            // Sixty new timestamps replace the entire buffer at each 500 ms read.
            for (int i = 0; i < times.length; i++)
                times[i] = t += i == 30 ? 8_700_000L : 8_333_333L;
            float peak = cursor.read(stream, times, times.length);
            if (tick == 0) continue;
            assertEquals(8.7f, peak, .001f);
            assertEquals(59, cursor.count);
            assertEquals(times[59] - times[0], cursor.durationNs);
            FpsDetector.Result r = batch(peak, cursor.count, 0);
            r.peakDurationNs = cursor.durationNs;
            r.peakGap = cursor.gap;
            stream.offer("game", owner, r);
            long now = t / 1_000_000L;
            stream.drain(history, now);
            assertEquals(120, stream.fps("SF", now));
            assertEquals(Math.min(60, tick), history.size());
            if (tick <= 120) {
                for (int i = 0; i < history.size(); i++)
                    assertEquals(8.7f, history.valueAt(i), .001f);
            }
        }
        assertEquals(GraphSegments.GAP, history.valueAt(58), 0);
        assertEquals(8.7f, history.valueAt(59), .001f);
    }

    @Test public void earlyStallCountsEvenWhenTheLastQuarterSecondIsSmooth() {
        int owner = OverlayMetricsStore.nextSampleGeneration();
        for (int ms : new int[]{250, 500, 1000, 2000}) {
            FramePeakStream stream = new FramePeakStream();
            OverlayGraphHistory h = new OverlayGraphHistory(60);
            // Six missing frames at 60 Hz, followed by smooth batches.
            stream.offer("game", owner, batch(117, 9, 250));
            for (int t = 250; t < ms; t += 250)
                stream.offer("game", owner, batch(17, 15, 250));
            assertTrue(stream.drain(h, ms));
            assertEquals(117, h.valueAt(0), 0);
            assertEquals(60 - 6000 / ms, stream.fps("SF", ms));
            assertEquals(-1, stream.fps("other", ms));
            stream.offer("game", owner, batch(17, 15, 250));
            stream.drain(h, ms * 2);
            assertEquals(60, stream.fps("SF", ms * 2));
        }
    }

    @Test public void lateBatchDoesNotBlankTheLabelOrInsertAnArtificialGap() {
        FramePeakStream stream = new FramePeakStream();
        OverlayGraphHistory h = new OverlayGraphHistory(60);
        int owner = OverlayMetricsStore.nextSampleGeneration();
        stream.offer("game", owner, batch(17, 30, 500));
        stream.drain(h, 500);
        assertFalse(stream.drain(h, 1000));
        assertEquals(1, h.size());
        assertEquals(60, stream.fps("SF", 1000));
        stream.offer("game", owner, batch(33, 29, 500));
        stream.drain(h, 1025);
        assertEquals(2, h.size());
        assertEquals(33, h.valueAt(1), 0);
        assertEquals(58, stream.fps("SF", 1025));
        assertTrue(stream.drain(h, 3025));
        assertEquals(GraphSegments.GAP, h.valueAt(2), 0);
        assertEquals(-1, stream.fps("SF", 3025));
        stream.offer("game", owner, batch(17, 30, 500));
        stream.drain(h, 3525);
        OverlayMetricsStore.nextSampleGeneration();
        assertEquals(-1, stream.fps("SF", 3526));
        stream.offer("game", owner, batch(-1, 0, 0));
        assertTrue(stream.drain(h, 3527));
        assertEquals(GraphSegments.GAP, h.valueAt(4), 0);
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
                stream.offer("game", 1, batch(time == 500 ? 100 : 16, 1, 16));
                String[] held = window.apply(latest, time, interval, this);
                assertFalse(window.due());
                assertEquals("60", held[0]);
                assertEquals("16 ms", held[2]);
                assertEquals("80%", held[3]);
                assertEquals("48", latest[0]);
            }
            stream.offer("game", 1, batch(17, 1, 16));
            assertSame(latest, window.apply(latest, interval, interval, this));
            assertTrue(window.due());
            assertTrue(stream.drain(history, interval));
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
