package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WadbOfflineProtocolTest {
    @Test public void productionReadsAreAllowed() {
        for (String command : new String[]{"PING", "T", "F", "WF", "WL", "WHL", "WTS",
                "WFG\tWQ", "WFG\tWW", "WFG\tOFF", "H\tS", "H\tC\tcom.example.game",
                "L\tSurfaceView[com.example.game](BLAST)#42", "WT\tapp#42", "WC\tcom.example.game",
                "P\tCS;GF:/sys/class/kgsl/kgsl-3d0/gpuclk", "M\t\t\t\t0\t1"})
            assertTrue(command, WadbOfflineMain.valid(command));
    }

    @Test public void arbitraryCommandsAndMalformedPathsAreRejected() {
        for (String command : new String[]{"id", "sh", "exit", "WFG\tbad", "L\t--help",
                "H\tD\t0", "L\ta\nb", "M\t/data/local/tmp/a\t\t\t0\t1",
                "M\t\t\t\t1\t1", "M\t\t\t\t0\t-1", "P\tCS\tbad", "WR\t/proc/stat"})
            assertFalse(command, WadbOfflineMain.valid(command));
    }

    @Test public void gpuDiscoveryIsRestrictedToScanLaneAndGpuMetrics() {
        int frequency = MetricMask.GPU_FREQUENCY, load = MetricMask.GPU_USAGE;
        for (int bits : new int[]{frequency, load, frequency | load}) {
            String command = WadbOfflineMain.gpuScanCommand(bits);
            assertTrue(WadbOfflineMain.validScan(command));
            assertFalse(WadbOfflineMain.valid(command));
            assertEquals(bits, WadbOfflineMain.gpuScanBits(command));
        }
        for (String invalid : new String[]{"GPU:", "GPU:CPU", "GPU:LF", "GPU:L\\n", "GPU:L\t/sys/a", "GPU:L;id"}) {
            assertFalse(invalid, WadbOfflineMain.validScan(invalid));
            assertEquals(0, WadbOfflineMain.gpuScanBits(invalid));
        }
        assertEquals("", WadbOfflineMain.gpuScanCommand(0));
        assertEquals("", WadbOfflineMain.gpuScanCommand(MetricMask.CPU_USAGE | load));
    }

    @Test public void discoveryOnlyRequestsMissingEnabledGpuPaths() {
        int frequency = MetricMask.GPU_FREQUENCY, load = MetricMask.GPU_USAGE;
        assertEquals(frequency | load, MonitoringEngine.missingGpuBits(frequency | load, "", ""));
        assertEquals(load, MonitoringEngine.missingGpuBits(frequency | load, "/sys/freq", ""));
        assertEquals(0, MonitoringEngine.missingGpuBits(frequency | load, "/sys/freq", "/sys/load"));
        assertEquals(0, MonitoringEngine.missingGpuBits(MetricMask.CPU_USAGE, "", ""));
        assertEquals(0, MonitoringEngine.missingGpuBits(load, "", "/sys/load"));
    }

    @Test public void fpsDiagnosticIsRestrictedToScanLane() {
        assertTrue(WadbOfflineMain.validScan("WFD\t0"));
        assertTrue(WadbOfflineMain.validScan("WFD\t7"));
        assertFalse(WadbOfflineMain.valid("WFD\t0"));
        for (String invalid : new String[]{"WFD", "WFD\t-1", "WFD\t2147483648", "WFD\t0\t1", "WFD\t0;id"})
            assertFalse(invalid, WadbOfflineMain.validScan(invalid));
    }

    @Test public void scannerHasSeparateAllowlist() {
        assertTrue(WadbOfflineMain.validScan("FIND"));
        assertTrue(WadbOfflineMain.validScan("WR\t/proc/stat"));
        assertTrue(WadbOfflineMain.validScan("WD\t/sys/class/thermal"));
        assertFalse(WadbOfflineMain.validScan("WR\t/data/local/tmp/a"));
        assertFalse(WadbOfflineMain.validScan("WD\t/sys/../data"));
        assertFalse(WadbOfflineMain.validScan("FIND\t/sys"));
        assertFalse(WadbOfflineMain.validScan("T"));
    }
}
