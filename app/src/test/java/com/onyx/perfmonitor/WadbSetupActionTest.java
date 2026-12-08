package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class WadbSetupActionTest {
    @Test public void normalFlowRequiresPairThenExplicitStartThenStop() {
        assertEquals(WadbSetupAction.PAIR, WadbSetupAction.resolve(false, false, false));
        assertEquals(WadbSetupAction.START, WadbSetupAction.resolve(false, false, true));
        assertEquals(WadbSetupAction.STOP, WadbSetupAction.resolve(true, true, true));
        assertEquals(WadbSetupAction.START, WadbSetupAction.resolve(false, false, true));
    }

    @Test public void enabledHelperTakesPriorityButPendingCleanupDoesNotBlockStart() {
        for (boolean paired : new boolean[]{false, true}) {
            assertEquals(WadbSetupAction.STOP, WadbSetupAction.resolve(true, false, paired));
            assertEquals(paired ? WadbSetupAction.START : WadbSetupAction.PAIR,
                    WadbSetupAction.resolve(false, true, paired));
            assertEquals(WadbSetupAction.STOP, WadbSetupAction.resolve(true, true, paired));
        }
    }
}
