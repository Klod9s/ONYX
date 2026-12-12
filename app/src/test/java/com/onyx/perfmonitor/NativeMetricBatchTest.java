package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class NativeMetricBatchTest {
    @Test public void planPreservesCoreSlotsOrderAndRepeatedPaths() {
        ProfiledReadSpec.Spec spec = ProfiledReadSpec.parse(
                "CS;CF0:/sys/a;CF0:/sys/b;CF1:/sys/b;CF3:/sys/c;"
                + "GL:/sys/load;CT:/sys/temp;ST:/sys/temp;CD:cpu-0:/sys/cooling");
        NativeMetricBatch.Plan plan = NativeMetricBatch.plan(spec, 4);
        assertEquals("S\nF\t/sys/a\t*/sys/b\nF\t*/sys/b\nF\nF\t/sys/c\n", plan.cpu);
        assertEquals("G\t/sys/load\nT\tCPU\t*/sys/temp\nT\tSOC\t*/sys/temp\nD\tcpu-0\t/sys/cooling\n", plan.tail);
        assertSame(plan, NativeMetricBatch.plan(spec, 4));
        assertNotSame(plan, NativeMetricBatch.plan(spec, 2));
    }

    @Test public void noRequestedMetricsMeansNoNativeRead() {
        NativeMetricBatch.Plan plan = NativeMetricBatch.plan(ProfiledReadSpec.parse("-"), 8);
        assertNull(plan.cpu);
        assertNull(plan.tail);
    }

    @Test public void unsafeCoolingLabelFallsBack() {
        ProfiledReadSpec.Spec spec = ProfiledReadSpec.parse("CD:cpu\tbad:/sys/cooling");
        assertNull(NativeMetricBatch.plan(spec, 8).tail);
    }

    @Test public void batchAndScalarReplyMatchAndDoNotRereadNativeBlocks() {
        ProfiledReadSpec.Spec spec = ProfiledReadSpec.parse(
                "CS;CF0:/sys/freq;CF1:/sys/freq;GL:/sys/load;CT:/sys/temp;ST:/sys/temp;CD:cpu-0:/sys/cooling");
        ProfiledMetricsReader.Files scalar = new ProfiledMetricsReader.Files() {
            public String firstLine(String path) {
                switch (path) {
                    case "/sys/freq": return "123";
                    case "/sys/load": return "45 100";
                    case "/sys/temp": return "-10";
                    case "/sys/cooling/cur_state": return "1";
                    case "/sys/cooling/max_state": return "5";
                    default: throw new AssertionError(path);
                }
            }
            public String whole(String path) {
                assertEquals("/proc/stat", path);
                return "cpu 1 2 3\n";
            }
        };
        String expected = ProfiledMetricsReader.read(spec, scalar, 2);
        ProfiledMetricsReader.Files batch = new ProfiledMetricsReader.Files() {
            public String firstLine(String path) { throw new AssertionError(path); }
            public String whole(String path) { throw new AssertionError(path); }
            public String cpuBlock(ProfiledReadSpec.Spec ignored, int cores) {
                return "__PROC_STAT__\ncpu 1 2 3\n__CPU_FREQ__\n123\n123\n";
            }
            public String tailBlock(ProfiledReadSpec.Spec ignored, int cores) {
                return "__GPU_LOAD_BLOCK__\n45 100 /sys/load\n__THERMAL_BLOCK__\n"
                        + "CPU -10 /sys/temp\nSOC -10 /sys/temp\n__COOLING_BLOCK__\ncpu-0 1 5\n";
            }
        };
        assertEquals(expected, ProfiledMetricsReader.read(spec, batch, 2));
    }
}
