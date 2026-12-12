package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class MetricProfileRouteTest {
    @Test public void onlyReportsTransitions() {
        MetricProfileRoute route = new MetricProfileRoute();
        Object profile = new Object();
        assertTrue(route.changed("ROOT", 0, null));
        assertFalse(route.changed("ROOT", 0, null));
        assertTrue(route.changed("ROOT", 1, profile));
        assertFalse(route.changed("ROOT", 1, profile));
        assertTrue(route.changed("SHIZUKU", 1, null));
        assertTrue(route.changed("ROOT", 1, profile));
        assertTrue(route.changed("ROOT", 2, null));
        assertFalse(route.changed("ROOT", 2, null));
    }

    @Test public void allCpuSlotsKeepExactLegacyPaths() {
        for (int i = 0; i < CpuTopology.MAX_CORES; i++) {
            String base = "/sys/devices/system/cpu/cpu" + i + "/cpufreq/";
            assertEquals(base + "scaling_cur_freq", LegacyCpuFrequencyPaths.scaling(i));
            assertEquals(base + "cpuinfo_cur_freq", LegacyCpuFrequencyPaths.cpuinfo(i));
            assertSame(LegacyCpuFrequencyPaths.scaling(i), LegacyCpuFrequencyPaths.scaling(i));
        }
    }
}
