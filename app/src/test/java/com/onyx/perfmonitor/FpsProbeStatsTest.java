package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class FpsProbeStatsTest {
    @Test public void reportsOnlyEnabledWindowAndResetsAfterReport() {
        FpsProbeStats stats = new FpsProbeStats();
        stats.begin(false);
        stats.add(FpsProbeStats.Event.WARM_HIT);
        assertNull(stats.end());
        stats.begin(true);
        stats.add(FpsProbeStats.Event.SWITCH);
        stats.add(FpsProbeStats.Event.WARM_HIT);
        stats.add(FpsProbeStats.Event.COUNTER);
        for (int i = 0; i < 29; i++) assertNull(stats.end());
        String report = stats.end();
        assertTrue(report.startsWith("passes=30 "));
        assertTrue(report.contains("warm_hit=1 "));
        assertTrue(report.contains("counter=1 "));
        for (int i = 0; i < 29; i++) assertNull(stats.end());
        assertTrue(stats.end().contains("warm_hit=0 "));
    }

    @Test public void disablingDropsIncompleteWindow() {
        FpsProbeStats stats = new FpsProbeStats();
        stats.begin(true);
        stats.add(FpsProbeStats.Event.WARM_HIT);
        assertNull(stats.end());
        stats.begin(false);
        stats.begin(true);
        for (int i = 0; i < 29; i++) assertNull(stats.end());
        assertTrue(stats.end().contains("warm_hit=0 "));
    }
}
