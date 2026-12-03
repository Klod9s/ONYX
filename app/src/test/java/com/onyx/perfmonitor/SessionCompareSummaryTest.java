package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.assertEquals;

public class SessionCompareSummaryTest {
    @Test public void validZeroFpsIsIncluded() {
        assertEquals(90.0, SessionCompareSummary.avgNonNegative(
                Arrays.asList(120.0, 120.0, 0.0, 120.0, -1.0)), 0.001);
    }
    @Test public void normalizeHitchesByDuration() {
        assertEquals(2.0, SessionCompareSummary.rate(10, 300, 60), 0.001);
        assertEquals(2.0, SessionCompareSummary.rate(60, 1800, 60), 0.001);
        assertEquals(-1.0, SessionCompareSummary.rate(10, 0, 60), 0.001);
    }
    @Test public void batteryRateUsesValidEndpoints() {
        double[] stats = SessionCompareSummary.batteryStats(
                Arrays.asList(-1.0, 90.0, 85.0, -1.0),
                Arrays.asList(0.0, 10.0, 1810.0, 2000.0));
        assertEquals(5.0, stats[0], 0.001);
        assertEquals(10.0, stats[1], 0.001);
    }
}
