package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class SharedCpuFrequencyReadTest {
    @Test public void repeatedPolicyPathReadOncePerSampleAndFreshNextTime() {
        String path = "/sys/devices/system/cpu/cpufreq/policy0/scaling_cur_freq";
        ProfiledReadSpec.Spec spec = ProfiledReadSpec.parse("CF0:" + path + ";CF1:" + path);
        int[] reads = {0};
        ProfiledMetricsReader.Files files = new ProfiledMetricsReader.Files() {
            public String firstLine(String p) {
                assertEquals(path, p);
                return Integer.toString(++reads[0] * 100000);
            }
            public String whole(String p) { throw new AssertionError(p); }
        };
        String first = ProfiledMetricsReader.read(spec, files, 2);
        assertTrue(first.contains("__CPU_FREQ__\n100000\n100000\n"));
        assertEquals(1, reads[0]);
        String second = ProfiledMetricsReader.read(spec, files, 2);
        assertTrue(second.contains("__CPU_FREQ__\n200000\n200000\n"));
        assertEquals(2, reads[0]);
    }

    @Test public void cpuTrackerDoesNotReusePublishedArrays() {
        CpuUsageTracker tracker = new CpuUsageTracker();
        tracker.parse("cpu0 10 0 0 90");
        double[] first = tracker.parse("cpu0 20 0 0 100");
        assertEquals(50, first[0], 0);
        double[] second = tracker.parse("cpu0 40 0 0 100");
        assertEquals(100, second[0], 0);
        assertEquals(50, first[0], 0);
        assertNotSame(first, second);
        tracker.parse("cpu1 100 0 0 100");
        assertEquals(-1, tracker.parse("cpu0 60 0 0 200")[0], 0);
    }
}
