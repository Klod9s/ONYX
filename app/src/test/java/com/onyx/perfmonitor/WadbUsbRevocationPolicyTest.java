package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WadbUsbRevocationPolicyTest {
    @Test public void onlyUsbDisableRevokes() {
        for (int enabled = -1; enabled <= 2; enabled++) {
            for (int transport = -1; transport <= 2; transport++) {
                assertEquals(enabled == 0 && transport == 0,
                        WadbUsbRevocationPolicy.revokes(enabled, transport));
            }
        }
    }

    @Test public void detachedOrUnsupportedObserverAlwaysRequiresVerification() {
        assertTrue(WadbUsbRevocationPolicy.needsPeriodicRead(false, false));
        assertTrue(WadbUsbRevocationPolicy.needsPeriodicRead(false, true));
        assertTrue(WadbUsbRevocationPolicy.needsPeriodicRead(true, true));
        assertFalse(WadbUsbRevocationPolicy.needsPeriodicRead(true, false));
    }
}
