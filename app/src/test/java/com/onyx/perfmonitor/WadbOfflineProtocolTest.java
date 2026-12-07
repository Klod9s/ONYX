package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WadbOfflineProtocolTest {
    @Test public void productionReadsAreAllowed() {
        for (String command : new String[]{"PING", "T", "F", "WF", "WL", "WTS",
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
