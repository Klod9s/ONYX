package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class OverlayDisplayTargetTest {
    @Test public void automaticUsesLaunchingDisplayRatherThanUnrelatedSecondary() {
        assertEquals(2, OverlayDisplayTarget.chooseId(-1, 2, new int[]{0, 2, 3}));
        assertEquals(0, OverlayDisplayTarget.chooseId(-1, 0, new int[]{0, 2}));
    }
    @Test public void explicitOverridesActivityAndFallsBackWhenMissing() {
        assertEquals(0, OverlayDisplayTarget.chooseId(0, 2, new int[]{0, 2}));
        assertEquals(2, OverlayDisplayTarget.chooseId(2, 0, new int[]{0, 2}));
        assertEquals(0, OverlayDisplayTarget.chooseId(2, 3, new int[]{0, 3}));
    }
}
