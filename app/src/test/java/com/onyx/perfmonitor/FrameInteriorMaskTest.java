package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class FrameInteriorMaskTest {
    @Test public void closedFrameKeepsTransparentInteriorButNotOutside() {
        int[] pixels = new int[49];
        for (int y = 1; y <= 5; y++) for (int x = 1; x <= 5; x++) {
            if (x == 1 || x == 5 || y == 1 || y == 5) pixels[y*7+x] = 0xffffffff;
        }
        boolean[] outside = FrameInteriorMask.exterior(pixels, 7, 7);
        assertTrue(outside[0]);
        assertTrue(outside[6*7+6]);
        assertFalse(outside[3*7+3]);
        assertFalse(outside[1*7+3]);
        pixels[1*7+3] = 0;
        assertTrue(FrameInteriorMask.exterior(pixels, 7, 7)[3*7+3]);
    }

    @Test public void backgroundTracksFrameWithoutChangingInteractionOrSampling() {
        CustomOverlayLayout layout = new CustomOverlayLayout(0);
        layout.enableIndependentInteraction();
        assertTrue(layout.importFrame("frame"));
        CustomOverlayLayout.Element frame = layout.elements[CustomOverlayLayout.CUSTOM_FRAME];
        CustomOverlayLayout.Element background = layout.elements[CustomOverlayLayout.BACKGROUND];
        background.fitToFrame = true;
        int mask = layout.maskBits();
        frame.x = 30; frame.y = 20; frame.width = 220; frame.height = 100;
        frame.scalePercent = 120;
        layout.constrain(frame);
        assertEquals(frame.x, background.x);
        assertEquals(frame.y, background.y);
        assertEquals(frame.width, background.width);
        assertEquals(frame.height, background.height);
        assertEquals(frame.scalePercent, background.scalePercent);
        assertEquals(180, layout.width);
        assertEquals(64, layout.height);
        assertEquals(mask, layout.maskBits());
        assertTrue(layout.sameContent(layout.copy()));
        layout.removeElement(CustomOverlayLayout.CUSTOM_FRAME);
        assertFalse(background.fitToFrame);
    }
}
