package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class BackgroundEraseMaskTest {
    @Test public void boundedNormalizedStrokeData() {
        String stroke = BackgroundEraseMask.segment(100, 200, 900, 1000, 50, 70);
        assertTrue(BackgroundEraseMask.valid(stroke));
        assertEquals(1, BackgroundEraseMask.count(stroke));
        assertTrue(BackgroundEraseMask.valid(""));
        assertFalse(BackgroundEraseMask.valid("0,0,10001,10,10,10;"));
        assertFalse(BackgroundEraseMask.valid("0,0,10,10,0,10;"));
        assertFalse(BackgroundEraseMask.valid("broken;"));
        StringBuilder many = new StringBuilder();
        for (int i = 0; i <= BackgroundEraseMask.MAX_SEGMENTS; i++) many.append(stroke);
        assertFalse(BackgroundEraseMask.valid(many.toString()));
        assertEquals(0, BackgroundEraseMask.quantize(-1));
        assertEquals(10000, BackgroundEraseMask.quantize(2));
    }

    @Test public void erasingDoesNotChangeImageOrSamplingAndSupportsUndo() {
        CustomOverlayLayout layout = new CustomOverlayLayout(0);
        layout.enableIndependentInteraction();
        assertTrue(layout.importBackground("original-image"));
        int id = CustomOverlayLayout.BACKGROUND;
        CustomOverlayLayout.Element bg = layout.elements[id];
        int mask = layout.maskBits();
        CustomOverlayHistory history = new CustomOverlayHistory(layout, id);
        bg.eraseMask = BackgroundEraseMask.segment(100,200,300,400,20,30);
        history.record(layout, id);
        assertEquals("original-image", bg.imageData);
        assertEquals(mask, layout.maskBits());
        assertTrue(layout.sameContent(layout.copy()));
        assertEquals("", history.undo().layout.elements[id].eraseMask);
        assertEquals(bg.eraseMask, history.redo().layout.elements[id].eraseMask);
        assertTrue(layout.importBackground("replacement"));
        assertEquals("", bg.eraseMask);
    }
}
