package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class MaterialLogoMotionTest {
    @Test public void sweepRepeatsAndSleepsBetweenCycles() {
        assertEquals(0, MaterialLogoMotion.phase(5200));
        assertEquals(125, MaterialLogoMotion.phase(5325));
        assertTrue(MaterialLogoMotion.active(1850));
        assertFalse(MaterialLogoMotion.active(2400));
        assertEquals(2800, MaterialLogoMotion.idleDelay(2400));
    }

    @Test public void everyFacetStartsAndEndsDarkWithStaggeredPeak() {
        int previous = -1;
        for (int i = 0; i < MaterialLogoMotion.FACET_START_MS.length; i++) {
            int start = MaterialLogoMotion.FACET_START_MS[i];
            assertTrue(start > previous);
            previous = start;
            assertEquals(0f, MaterialLogoMotion.facetAmount(start, i), 0f);
            assertEquals(1f, MaterialLogoMotion.facetAmount(start + 525, i), .0001f);
            assertEquals(0f, MaterialLogoMotion.facetAmount(start + 1050, i), 0f);
            assertTrue(start + MaterialLogoMotion.FACET_MS <= MaterialLogoMotion.ACTIVE_MS);
        }
    }
}
