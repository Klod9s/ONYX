package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class OverlayPositionTest {
    @Test public void positionRestoresRelativeToAvailableTravel() {
        int packed = OverlayPosition.pack(150, 40, 300, 160);
        assertTrue(OverlayPosition.valid(packed));
        assertEquals(300, OverlayPosition.x(packed, 600));
        assertEquals(80, OverlayPosition.y(packed, 320));
    }

    @Test public void positionClampsAndHandlesNoTravel() {
        int packed = OverlayPosition.pack(999, -10, 100, 200);
        assertEquals(100, OverlayPosition.x(packed, 100));
        assertEquals(0, OverlayPosition.y(packed, 200));
        assertEquals(0, OverlayPosition.x(packed, -1));
        assertFalse(OverlayPosition.valid(OverlayPosition.UNSET));
        assertFalse(OverlayPosition.valid(Integer.MAX_VALUE));
    }
}
