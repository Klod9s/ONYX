package com.onyx.perfmonitor;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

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
}
