package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class CustomOverlayImageGeometryTest {
    @Test public void cropFillsCanvasAndUsesNormalizedPosition() {
        float[] out = new float[4];
        CustomOverlayImageGeometry.bounds(200, 100, 100, 100, CustomOverlayLayout.IMAGE_FILL, 100, 500, 500, out);
        assertArrayEquals(new float[]{0, -50, 200, 150}, out, .001f);
        CustomOverlayImageGeometry.bounds(200, 100, 100, 100, CustomOverlayLayout.IMAGE_FILL, 100, 500, 1000, out);
        assertArrayEquals(new float[]{0, -100, 200, 100}, out, .001f);
    }

    @Test public void fitPreservesAspectAndStretchUsesCanvas() {
        float[] out = new float[4];
        CustomOverlayImageGeometry.bounds(200, 100, 100, 100, CustomOverlayLayout.IMAGE_FIT, 100, 500, 500, out);
        assertArrayEquals(new float[]{50, 0, 150, 100}, out, .001f);
        CustomOverlayImageGeometry.bounds(200, 100, 100, 100, CustomOverlayLayout.IMAGE_STRETCH, 200, 500, 500, out);
        assertArrayEquals(new float[]{-100, -50, 300, 150}, out, .001f);
    }

    @Test public void dragClampsAndDoesNotMoveAFullDimension() {
        assertEquals(0, CustomOverlayImageGeometry.drag(500, 500, -100));
        assertEquals(1000, CustomOverlayImageGeometry.drag(500, -500, -100));
        assertEquals(750, CustomOverlayImageGeometry.drag(500, 25, 100));
        assertEquals(500, CustomOverlayImageGeometry.drag(500, 25, 0));
    }

    @Test public void imageChangesAreUndoableAndDoNotChangeSampling() {
        CustomOverlayLayout layout = new CustomOverlayLayout(0);
        int mask = layout.maskBits();
        int id = CustomOverlayLayout.BACKGROUND;
        CustomOverlayHistory history = new CustomOverlayHistory(layout, id);
        assertTrue(layout.importBackground("image"));
        layout.elements[id].imageScale = 250;
        layout.elements[id].imageX = 100;
        history.record(layout, id);
        assertEquals(mask, layout.maskBits());
        assertFalse(history.undo().layout.hasBackgroundImage());
        CustomOverlayLayout restored = history.redo().layout;
        assertTrue(restored.hasBackgroundImage());
        assertEquals(250, restored.elements[id].imageScale);
        assertEquals(100, restored.elements[id].imageX);
        restored.removeElement(id);
        assertFalse(restored.hasBackgroundImage());
        assertEquals(mask, restored.maskBits());
    }
}
