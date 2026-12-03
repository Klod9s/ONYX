package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class CoolingReadMaskTest {
    @Test public void onlyCoolingSysfsIsSkippedUntilExistingCacheExpires() {
        MetricMask mask = new MetricMask(MetricMask.THERMAL | MetricMask.CPU_TEMP
                | MetricMask.GPU_TEMP | MetricMask.CPU_FREQUENCY | MetricMask.FPS);
        MetricMask reduced = mask.forCoolingRead(true, 1000, 2999, 2000);
        assertFalse(reduced.needsCoolingSysfs());
        assertTrue(reduced.needsCpuTemp());
        assertTrue(reduced.needsGpuTemp());
        assertTrue(reduced.needsCpuFrequency());
        assertTrue(reduced.needsFrameData());
        assertTrue(mask.needsCoolingSysfs());
        assertSame(mask, mask.forCoolingRead(true, 1000, 3000, 2000));
        assertSame(mask, mask.forCoolingRead(false, 1000, 1001, 2000));
        assertSame(mask, mask.forCoolingRead(true, 1000, 999, 2000));
    }

    @Test public void coolingOnlyCacheCanAvoidEntirePrivilegedRoundTrip() {
        MetricMask mask = new MetricMask(MetricMask.THERMAL);
        assertFalse(mask.forCoolingRead(true, 1000, 1100, 2000).needsSysfsMetrics());
        assertTrue(mask.forCoolingRead(false, 1000, 1100, 2000).needsSysfsMetrics());
    }
}
