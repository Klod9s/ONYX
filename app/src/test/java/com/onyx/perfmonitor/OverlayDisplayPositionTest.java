package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class OverlayDisplayPositionTest {
    @Test public void phoneRetainsLegacyKeys() {
        assertEquals(OverlayProfileStore.PORTRAIT_POSITION, OverlayProfileStore.positionKey(false, false));
        assertEquals(OverlayProfileStore.LANDSCAPE_POSITION, OverlayProfileStore.positionKey(false, true));
    }
    @Test public void externalPositionsAreIndependentAndRecognized() {
        String portrait = OverlayProfileStore.positionKey(true, false);
        String landscape = OverlayProfileStore.positionKey(true, true);
        assertNotEquals(portrait, landscape);
        assertNotEquals(OverlayProfileStore.PORTRAIT_POSITION, portrait);
        assertNotEquals(OverlayProfileStore.LANDSCAPE_POSITION, landscape);
        assertTrue(OverlayProfileStore.isPositionKey(portrait));
        assertTrue(OverlayProfileStore.isPositionKey(landscape));
        assertEquals(4, OverlayProfileStore.POSITION_KEYS.length);
        assertFalse(OverlayProfileStore.isPositionKey("unknown"));
    }
    @Test public void clampingAllowsPhysicalEdgesButNotOffscreen() {
        assertEquals(0, OverlayPosition.clamp(-200, 2772, 242));
        assertEquals(0, OverlayPosition.clamp(0, 2772, 242));
        assertEquals(2530, OverlayPosition.clamp(3000, 2772, 242));
        assertEquals(677, OverlayPosition.clamp(1400, 1280, 603));
        assertEquals(0, OverlayPosition.clamp(100, 400, 600));
        assertEquals(0, OverlayPosition.clamp(100, 400, 400));
    }
    @Test public void savedCornerPositionRetainsExactEdgeOnExternalDisplay() {
        int packed = OverlayPosition.pack(677, 2530, 677, 2530);
        assertEquals(1632, OverlayPosition.x(packed, OverlayPosition.travel(1920, 288)));
        assertEquals(969, OverlayPosition.y(packed, OverlayPosition.travel(1080, 111)));
    }
    @Test public void normalizedPositionsFitDifferentDisplaySizes() {
        int packed = OverlayPosition.pack(500, 200, 1000, 400);
        assertEquals(300, OverlayPosition.x(packed, 600));
        assertEquals(450, OverlayPosition.y(packed, 900));
    }
}
