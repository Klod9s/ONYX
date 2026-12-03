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
    @Test public void cornerResizePreservesOppositeCornerWhenPossible() {
        int[] out = new int[3];
        CustomOverlayImageGeometry.resize(200, 100, 0, -50, 200, 200,
                100, 500, 500, 3, 100, 100, out);
        assertEquals(150, out[0]);
        float[] bounds = new float[4];
        CustomOverlayImageGeometry.bounds(200, 100, 100, 100,
                CustomOverlayLayout.IMAGE_FILL, out[0], out[1], out[2], bounds);
        assertEquals(0f, bounds[0], .21f);
        assertEquals(-50f, bounds[1], .21f);
        assertEquals(300f, bounds[2], .21f);
        assertEquals(250f, bounds[3], .21f);
    }

    @Test public void topLeftResizeAnchorsBottomRight() {
        int[] out = new int[3];
        CustomOverlayImageGeometry.resize(200, 100, 0, -50, 200, 200,
                100, 500, 500, 0, -100, -100, out);
        assertEquals(150, out[0]);
        float[] bounds = new float[4];
        CustomOverlayImageGeometry.bounds(200, 100, 100, 100,
                CustomOverlayLayout.IMAGE_FILL, out[0], out[1], out[2], bounds);
        assertEquals(200f, bounds[2], .21f);
        assertEquals(150f, bounds[3], .21f);
    }

    @Test public void resizeClampsScaleAndDoesNotChangeStateWithoutMovement() {
        int[] out = new int[3];
        CustomOverlayImageGeometry.resize(200, 100, -50, -50, 300, 200,
                150, 500, 500, 3, 0, 0, out);
        assertArrayEquals(new int[]{150, 500, 500}, out);
        CustomOverlayImageGeometry.resize(200, 100, -50, -50, 300, 200,
                150, 500, 500, 3, -2000, -2000, out);
        assertEquals(100, out[0]);
        CustomOverlayImageGeometry.resize(200, 100, -50, -50, 300, 200,
                150, 500, 500, 3, 2000, 2000, out);
        assertEquals(400, out[0]);
        assertTrue(out[1] >= 0 && out[1] <= 1000);
        assertTrue(out[2] >= 0 && out[2] <= 1000);
    }
    @Test public void freeModeUsesIndependentCanvasRelativeDimensions() {
        float[] out = new float[4];
        CustomOverlayImageGeometry.bounds(200, 100, 100, 100, CustomOverlayLayout.IMAGE_FREE,
                100, 500, 500, 150, 50, out);
        assertArrayEquals(new float[]{-50, 25, 250, 75}, out, .001f);
    }

    @Test public void freeSideHandlesChangeOnlyOneAxis() {
        int[] out = new int[4];
        CustomOverlayImageGeometry.resizeFree(200, 100, 0, 0, 200, 100, 100, 100,
                500, 500, 5, 100, 50, out);
        assertArrayEquals(new int[]{150, 100, 0, 500}, out);
        CustomOverlayImageGeometry.resizeFree(200, 100, 0, 0, 200, 100, 100, 100,
                500, 500, 6, 100, -50, out);
        assertArrayEquals(new int[]{100, 150, 500, 1000}, out);
    }

    @Test public void freeCornerChangesBothAxesAndKeepsOppositeCorner() {
        int[] out = new int[4];
        CustomOverlayImageGeometry.resizeFree(200, 100, 0, 0, 200, 100, 100, 100,
                500, 500, 0, -100, -20, out);
        assertArrayEquals(new int[]{150, 120, 1000, 1000}, out);
        CustomOverlayImageGeometry.resizeFree(200, 100, 0, 0, 200, 100, 100, 100,
                500, 500, 3, -100, -25, out);
        assertArrayEquals(new int[]{50, 75, 0, 0}, out);
    }

    @Test public void freeResizeClampsAndSupportsUndoRedo() {
        int[] out = new int[4];
        CustomOverlayImageGeometry.resizeFree(200, 100, 0, 0, 200, 100, 100, 100,
                500, 500, 3, -500, 5000, out);
        assertEquals(CustomOverlayLayout.IMAGE_FREE_MIN, out[0]);
        assertEquals(CustomOverlayLayout.IMAGE_FREE_MAX, out[1]);
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        l.importBackground("image");
        int id = CustomOverlayLayout.BACKGROUND;
        int mask = l.maskBits();
        CustomOverlayHistory history = new CustomOverlayHistory(l, id);
        l.elements[id].imageFit = CustomOverlayLayout.IMAGE_FREE;
        l.elements[id].imageWidthScale = 150;
        l.elements[id].imageHeightScale = 75;
        history.record(l, id);
        assertEquals(mask, l.maskBits());
        assertEquals(CustomOverlayLayout.IMAGE_FILL, history.undo().layout.elements[id].imageFit);
        assertTrue(l.sameContent(history.redo().layout));
        l.resetBackgroundCrop();
        assertEquals(100, l.elements[id].imageWidthScale);
        assertEquals(100, l.elements[id].imageHeightScale);
    }
}
