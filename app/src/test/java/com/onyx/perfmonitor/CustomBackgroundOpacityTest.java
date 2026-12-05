package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class CustomBackgroundOpacityTest {
    @Test public void overrideReplacesOnlyBackgroundOpacityWithoutMutatingLayout() {
        CustomOverlayLayout layout = new CustomOverlayLayout(0);
        layout.initAppearance(0xff45a8f5, 0xffffffff, 0xff141920, 40);
        int original = layout.backgroundColor();
        assertEquals(102, layout.backgroundAlpha(-1));
        assertEquals(original, layout.backgroundColor(-1));
        assertEquals(0x80141920, layout.backgroundColor(50));
        assertEquals(0xff141920, layout.backgroundColor(100));
        assertEquals(0, layout.backgroundColor(0) >>> 24);
        assertEquals(original, layout.backgroundColor());
        assertEquals(102, layout.elements[CustomOverlayLayout.BACKGROUND].opacity);
    }

    @Test public void overrideDoesNotEnableDisabledBackgroundOrIgnoreColorAlpha() {
        CustomOverlayLayout layout = new CustomOverlayLayout(0);
        layout.initAppearance(0xff45a8f5, 0xffffffff, 0xff141920, 40);
        CustomOverlayLayout.Element e = layout.elements[CustomOverlayLayout.BACKGROUND];
        e.customColor = 0x80141920;
        assertEquals(64, layout.backgroundColor(50) >>> 24);
        e.enabled = false;
        assertEquals(0, layout.backgroundColor(100));
        assertEquals(0, layout.backgroundAlpha(100));
    }
}
