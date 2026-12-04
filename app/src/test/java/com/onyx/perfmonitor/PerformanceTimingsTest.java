package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class PerformanceTimingsTest {
    @Test public void batchReportsSubMillisecondAverageAndMaximumAndResets() {
        PerformanceTimings.Window w = new PerformanceTimings.Window();
        for (int i = 0; i < 29; i++) assertNull(w.add(100_000));
        assertEquals("n=30 avg=0.130ms max=1.000ms", w.add(1_000_000));
        for (int i = 0; i < 29; i++) assertNull(w.add(500_000));
        assertEquals("n=30 avg=0.500ms max=0.500ms", w.add(500_000));
    }
}
