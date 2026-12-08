package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class OverlayRefreshPolicyTest {
    @Test public void eventsAreImmediateInitiallyAndCappedAfterRendering() {
        assertEquals(1000L, OverlayRefreshPolicy.eventAt(1000, 0, 0));
        assertEquals(1500L, OverlayRefreshPolicy.eventAt(1100, 1000, 0));
        assertEquals(2000L, OverlayRefreshPolicy.eventAt(2000, 1000, 0));
    }

    @Test public void graphDeadlineCanCoalesceNearbyEvent() {
        assertEquals(1450L, OverlayRefreshPolicy.eventAt(1100, 800, 1450));
        assertEquals(1300L, OverlayRefreshPolicy.eventAt(1100, 800, 2000));
        assertEquals(1500L, OverlayRefreshPolicy.eventAt(1100, 1000, 1300));
    }

    @Test public void freshVisibleRenderPostponesSafetyButNotGraph() {
        assertEquals(3800L, OverlayRefreshPolicy.fallbackAt(2000, 1800, false, true, false, 0));
        assertEquals(2500L, OverlayRefreshPolicy.fallbackAt(2000, 1800, false, true, true, 2500));
        assertEquals(2000L, OverlayRefreshPolicy.fallbackAt(2000, 1800, false, true, true, 1900));
    }

    @Test public void hiddenRecoveryIsConservativeWhenForegroundUncertain() {
        assertEquals(7000L, OverlayRefreshPolicy.fallbackAt(2000, 1000, true, true, false, 0));
        assertEquals(4000L, OverlayRefreshPolicy.fallbackAt(2000, 1000, true, false, true, 2100));
    }
}
