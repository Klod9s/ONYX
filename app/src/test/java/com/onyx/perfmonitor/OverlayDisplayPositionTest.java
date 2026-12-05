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
    @Test public void normalizedPositionsFitDifferentDisplaySizes() {
        int packed = OverlayPosition.pack(500, 200, 1000, 400);
        assertEquals(300, OverlayPosition.x(packed, 600));
        assertEquals(450, OverlayPosition.y(packed, 900));
    }
}
