package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WadbAutoBootstrapTest {
    @Test public void retainedRecoveryRequiresRealSamplingDemandAndGrace() {
        assertFalse(WirelessAdbRecoveryPolicy.mayRecoverRetained(false, 1000, 60000));
        assertFalse(WirelessAdbRecoveryPolicy.mayRecoverRetained(true, -1, 60000));
        assertFalse(WirelessAdbRecoveryPolicy.mayRecoverRetained(true, 1000, 999));
        assertFalse(WirelessAdbRecoveryPolicy.mayRecoverRetained(true, 1000, 5999));
        assertTrue(WirelessAdbRecoveryPolicy.mayRecoverRetained(true, 1000, 6000));
    }

    @Test public void autoEnableRequiresConsentPermissionUsbAndNoExistingHelper() {
        for (int bits = 0; bits < 32; bits++) {
            boolean consent = (bits & 1) != 0;
            boolean permission = (bits & 2) != 0;
            boolean usb = (bits & 4) != 0;
            boolean session = (bits & 8) != 0;
            boolean ticket = (bits & 16) != 0;
            assertEquals("flags=" + bits, bits == 7,
                    WadbAutoBootstrap.mayEnable(consent, permission, usb, session, ticket));
        }
    }
}
