package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class OverlayRefreshPolicyTest {
    @Test public void eventsAreImmediateInitiallyAndCappedAfterRendering() {
        assertEquals(1000L, OverlayRefreshPolicy.eventAt(1000, 0, 0));
        assertEquals(1250L, OverlayRefreshPolicy.eventAt(1100, 1000, 0));
        assertEquals(2000L, OverlayRefreshPolicy.eventAt(2000, 1000, 0));
    }

    @Test public void graphDeadlineCanCoalesceNearbyEvent() {
        assertEquals(1300L, OverlayRefreshPolicy.eventAt(1100, 800, 1300));
        assertEquals(1100L, OverlayRefreshPolicy.eventAt(1100, 800, 1450));
        assertEquals(1100L, OverlayRefreshPolicy.eventAt(1100, 800, 2000));
        assertEquals(1300L, OverlayRefreshPolicy.eventAt(1100, 1000, 1300));
    }

    @Test public void freshVisibleRenderPostponesSafetyButNotGraph() {
        assertEquals(2800L, OverlayRefreshPolicy.fallbackAt(2000, 1800, false, true, false, 0));
        assertEquals(2500L, OverlayRefreshPolicy.fallbackAt(2000, 1800, false, true, true, 2500));
        assertEquals(2000L, OverlayRefreshPolicy.fallbackAt(2000, 1800, false, true, true, 1900));
    }

    @Test public void missingVisibleRefreshHasOneSecondWatchdog() {
        assertEquals(3000L, OverlayRefreshPolicy.fallbackAt(2000, 0, false, true, false, 0));
        assertEquals(2000L, OverlayRefreshPolicy.fallbackAt(2000, 900, false, true, false, 0));
        assertEquals(2250L, OverlayRefreshPolicy.eventAt(2100, 2000, 0));
    }

    @Test public void hiddenRecoveryIsConservativeWhenForegroundUncertain() {
        assertEquals(7000L, OverlayRefreshPolicy.fallbackAt(2000, 1000, true, true, false, 0));
        assertEquals(4000L, OverlayRefreshPolicy.fallbackAt(2000, 1000, true, false, true, 2100));
    }

    @Test public void successfulEventMovesFutureVisibleWatchdog() {
        assertEquals(2500L, OverlayRefreshPolicy.afterVisibleRender(1500, 3000, 1500, false, 0));
        assertEquals(2800L, OverlayRefreshPolicy.afterVisibleRender(1800, 3500, 1800, false, 0));
    }

    @Test public void graphDeadlineRemainsIndependentOfEventRefresh() {
        assertEquals(2500L, OverlayRefreshPolicy.afterVisibleRender(1500, 2500, 1500, true, 2500));
        assertEquals(2500L, OverlayRefreshPolicy.afterVisibleRender(1500, 2500, 1500, true, 5000));
        assertEquals(1500L, OverlayRefreshPolicy.afterVisibleRender(1500, 2500, 1500, true, 1400));
    }

    @Test public void neverDisplaceImmediateOrMissingWatchdog() {
        assertEquals(0L, OverlayRefreshPolicy.afterVisibleRender(1500, 0, 1500, false, 0));
        assertEquals(1500L, OverlayRefreshPolicy.afterVisibleRender(1500, 1500, 1500, false, 0));
        assertEquals(1400L, OverlayRefreshPolicy.afterVisibleRender(1500, 1400, 1500, false, 0));
    }

    @Test public void recordingStateStillRefreshesButMetadataDoesNot() {
        assertEquals(true, OverlayRefreshPolicy.sessionPreferenceAffectsOverlay("recording"));
        assertEquals(true, OverlayRefreshPolicy.sessionPreferenceAffectsOverlay("owner"));
        assertEquals(true, OverlayRefreshPolicy.sessionPreferenceAffectsOverlay(null));
        assertEquals(false, OverlayRefreshPolicy.sessionPreferenceAffectsOverlay("start_battery"));
        assertEquals(false, OverlayRefreshPolicy.sessionPreferenceAffectsOverlay("end_battery"));
        assertEquals(false, OverlayRefreshPolicy.sessionPreferenceAffectsOverlay("start_wall_ms"));
        assertEquals(false, OverlayRefreshPolicy.sessionPreferenceAffectsOverlay("advanced_metadata"));
    }
}
