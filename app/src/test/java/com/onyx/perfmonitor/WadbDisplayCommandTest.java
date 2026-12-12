package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WadbDisplayCommandTest {
    @Test public void supportsDisplayZeroAndExternalDisplays() {
        assertEquals("D:0:T", WadbDisplayCommand.foreground(0, false));
        assertEquals("D:7:F", WadbDisplayCommand.foreground(7, true));
        assertTrue(WadbDisplayCommand.valid(WadbDisplayCommand.foreground(7, false)));
        assertTrue(WadbDisplayCommand.valid(WadbDisplayCommand.foreground(7, true)));
        assertTrue(WadbDisplayCommand.valid(WadbDisplayCommand.stack(7)));
        assertTrue(WadbDisplayCommand.valid(WadbDisplayCommand.composition(6, true)));
        assertTrue(WadbDisplayCommand.valid(WadbDisplayCommand.composition(6, false)));
    }

    @Test public void rejectsUnsupportedOrMalformedRequests() {
        for (String invalid : new String[]{null, "", "D:-1:T", "D:2147483648:T",
                "D:7:E", "D:7:W", "D:7:F:extra", "WDS\t-1", "WDS\t7\n",
                "WDS\t2147483648", "WDC\t6\t2", "WDC\t6\t1\textra",
                "WDC\t6;id\t1", "WDC\t\t1"})
            assertFalse(String.valueOf(invalid), WadbDisplayCommand.valid(invalid));
    }

    @Test public void scopedEventCommandsNeverUseGlobalFocus() {
        for (String command : new String[]{"WE", "WQ", "WV", "WW"}) {
            String wire = WadbDisplayCommand.eventForeground(7, command);
            assertEquals("WDFG\t7\t" + command, wire);
            assertTrue(WadbDisplayCommand.valid(wire));
            assertTrue(WadbOfflineMain.valid(wire));
        }
        for (String bad : new String[]{"WDFG\t-1\tWQ", "WDFG\t2147483648\tWQ",
                "WDFG\t7\tOFF", "WDFG\t7\tT", "WDFG\t7\tWQ\textra", "WDFG\t7;id\tWQ"})
            assertFalse(bad, WadbDisplayCommand.valid(bad));
    }

    @Test public void boundsIdsToNonnegativeInts() {
        assertTrue(WadbDisplayCommand.validId("2147483647"));
        assertFalse(WadbDisplayCommand.validId("2147483648"));
        assertFalse(WadbDisplayCommand.validId("+1"));
    }

    @Test(expected = IllegalArgumentException.class)
    public void rejectsNegativeDisplayAtSender() {
        WadbDisplayCommand.foreground(-1, false);
    }
}
