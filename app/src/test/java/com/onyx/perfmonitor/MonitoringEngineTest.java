package com.onyx.perfmonitor;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertEquals;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public class MonitoringEngineTest {

    @Test
    public void rejectsFpsResultFromPreviousForegroundPackage() {
        assertFalse(MonitoringEngine.isFpsProbeCurrent(
                "com.example.old", "com.example.new", "ROOT", "ROOT"));
    }

    @Test
    public void rejectsFpsResultFromPreviousMonitoringMode() {
        assertFalse(MonitoringEngine.isFpsProbeCurrent(
                "com.example.game", "com.example.game", "SHIZUKU", "ROOT"));
    }

    @Test
    public void acceptsFpsResultWhenPackageAndModeStillMatch() {
        assertTrue(MonitoringEngine.isFpsProbeCurrent(
                "com.example.game", "com.example.game", "ROOT", "ROOT"));
    }

    @Test public void rejectsSamePackageResultAcrossRapidForegroundRoundTrip() {
        assertFalse(MonitoringEngine.isFpsProbeCurrent(
                "com.example.game", "com.example.game", "ROOT", "ROOT", 4, 6));
        assertTrue(MonitoringEngine.isFpsProbeCurrent(
                "com.example.game", "com.example.game", "SHIZUKU", "SHIZUKU", 6, 6));
        assertFalse(MonitoringEngine.isFpsProbeCurrent(
                "com.example.old", "com.example.new", "WADB", "WADB", 6, 6));
    }

    @Test
    public void pendingFrameBufferPreservesMatchingRefreshPeriod() {
        MonitoringEngine.PendingFrameBuffer buf = new MonitoringEngine.PendingFrameBuffer();
        buf.add(Arrays.asList(8.33, 8.34), 8.333, 0);
        buf.add(Arrays.asList(8.32, 8.35), 8.334, 0);

        assertFalse(buf.mixedRefreshPeriods);
        assertEquals(8.333, buf.refreshPeriodMs, 0.001);
        assertEquals(4, buf.intervals.size());
        assertEquals(0, buf.droppedGaps);
    }

    @Test
    public void pendingFrameBufferMarksMixedWhenRefreshRateChanges() {
        MonitoringEngine.PendingFrameBuffer buf = new MonitoringEngine.PendingFrameBuffer();
        buf.add(Arrays.asList(8.33, 8.34), 8.333, 0);
        buf.add(Arrays.asList(16.66, 16.67), 16.667, 0);

        assertTrue(buf.mixedRefreshPeriods);
        assertEquals(4, buf.intervals.size());
    }

    @Test
    public void pendingFrameBufferCountsGapWhenCapacityExceeded() {
        MonitoringEngine.PendingFrameBuffer buf = new MonitoringEngine.PendingFrameBuffer();
        buf.add(Collections.nCopies(20_005, 8.33), 8.333, 0);

        assertEquals(20_000, buf.intervals.size());
        assertEquals(1, buf.droppedGaps);
    }

    @Test
    public void legacyScript_pollCoolingTrue_scansCoolingDevices() {
        String script = MonitoringEngine.buildRootLegacyScript(
                MetricMask.ALL, "", "", "", false, false, true);
        assertTrue(script.contains("cooling_device*"));
        assertFalse(script.contains("__SKIP__"));
    }

    @Test
    public void legacyScript_pollCoolingFalse_emitsSkipMarker() {
        String script = MonitoringEngine.buildRootLegacyScript(
                MetricMask.ALL, "", "", "", false, false, false);
        assertFalse(script.contains("cooling_device*"));
        assertTrue(script.contains("echo __SKIP__;"));
    }

    @Test
    public void legacyScript_sixArgOverload_defaultsToPollingCooling() {
        String script = MonitoringEngine.buildRootLegacyScript(
                MetricMask.ALL, "", "", "", false, false);
        assertTrue(script.contains("cooling_device*"));
        assertFalse(script.contains("__SKIP__"));
    }

    @Test
    public void legacyScript_withoutThermalMask_omitsCoolingAndSkip() {
        MetricMask noThermal = new MetricMask(MetricMask.FPS);
        String script = MonitoringEngine.buildRootLegacyScript(
                noThermal, "", "", "", false, false, false);
        assertFalse(script.contains("cooling_device*"));
        assertFalse(script.contains("__SKIP__"));
    }

    @Test public void wadbCaptureRejectsPreviousSessionAndUnappliedStart() {
        assertTrue(MonitoringEngine.acceptsWadbCapture(true, false, 3, 3));
        assertFalse(MonitoringEngine.acceptsWadbCapture(true, false, 2, 3));
        assertFalse(MonitoringEngine.acceptsWadbCapture(false, false, 3, 3));
        assertFalse(MonitoringEngine.acceptsWadbCapture(true, true, 3, 3));
    }

    @Test public void allAccessModesUseSameLiveAndCaptureCadence() {
        assertEquals(1000L, MonitoringEngine.ACTIVE_FOREGROUND_REFRESH_MS);
        assertEquals(450L, MonitoringEngine.fpsPollDelayMs(false, false, false, false));
        assertEquals(900L, MonitoringEngine.fpsPollDelayMs(true, false, false, false));
        assertEquals(250L, MonitoringEngine.fpsPollDelayMs(false, false, false, true));
        assertEquals(250L, MonitoringEngine.fpsPollDelayMs(true, false, false, true));
        assertEquals(450L, MonitoringEngine.fpsPollDelayMs(true, true, false, false));
        assertEquals(450L, MonitoringEngine.fpsPollDelayMs(false, true, false, true));
        assertEquals(450L, MonitoringEngine.fpsPollDelayMs(false, false, true, true));
        assertEquals(900L, MonitoringEngine.fpsPollDelayMs(true, false, true, true));
    }

    @Test public void oldFpsWorkerNeverBecomesCurrentAfterRestart() {
        assertTrue(MonitoringEngine.isFpsWorkerCurrent(true, 1, 1));
        assertFalse(MonitoringEngine.isFpsWorkerCurrent(false, 1, 2));
        assertFalse(MonitoringEngine.isFpsWorkerCurrent(true, 1, 3));
        assertTrue(MonitoringEngine.isFpsWorkerCurrent(true, 3, 3));
    }
}
