package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class WirelessAdbForegroundFallbackTest {
    @Test public void fallbackSelectsRealComponent() {
        assertEquals("com.example.game", RootMetricsHelper.firstForegroundComponent(
                "com.android.systemui/.Shade\ncom.example.game/.Main"));
        assertEquals("com.example.game", RootMetricsHelper.firstForegroundComponent(
                "com.example.game/.Main\ncom.example.other/.Activity"));
        assertEquals("", RootMetricsHelper.firstForegroundComponent("com.android.systemui/.Shade"));
        assertEquals("", RootMetricsHelper.firstForegroundComponent(null));
        assertEquals("", RootMetricsHelper.firstForegroundComponent("Permission denied"));
    }
}
