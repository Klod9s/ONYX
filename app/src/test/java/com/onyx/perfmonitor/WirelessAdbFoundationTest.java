package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WirelessAdbFoundationTest {
    @Test public void portsAndPairingCodesAreBounded() {
        assertFalse(WirelessAdbConnection.validPort(0));
        assertFalse(WirelessAdbConnection.validPort(1024));
        assertTrue(WirelessAdbConnection.validPort(1025));
        assertTrue(WirelessAdbConnection.validPort(65535));
        assertFalse(WirelessAdbConnection.validPort(65536));
        assertTrue(WirelessAdbConnection.validCode("012345"));
        assertFalse(WirelessAdbConnection.validCode(null));
        assertFalse(WirelessAdbConnection.validCode("12345"));
        assertFalse(WirelessAdbConnection.validCode("123456\n"));
        assertFalse(WirelessAdbConnection.validCode("abcdef"));
    }

    @Test public void layerNamesCannotInjectHelperCommands() {
        assertTrue(WirelessAdbHelperChannel.validLayer("SurfaceView[com.example/Game](BLAST)#123"));
        assertFalse(WirelessAdbHelperChannel.validLayer(null));
        assertFalse(WirelessAdbHelperChannel.validLayer(""));
        assertFalse(WirelessAdbHelperChannel.validLayer("layer\nexit"));
        assertFalse(WirelessAdbHelperChannel.validLayer("layer\rexit"));
        assertFalse(WirelessAdbHelperChannel.validLayer("layer\tPING"));
        assertFalse(WirelessAdbHelperChannel.validLayer("layer\0"));
    }
}
