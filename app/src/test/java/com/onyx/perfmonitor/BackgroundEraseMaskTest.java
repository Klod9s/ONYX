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

    @Test public void shapeCutoutsValidateAndCanCoexistWithLegacyStrokes() {
        String legacy = BackgroundEraseMask.segment(100,200,300,400,20,30);
        String square = BackgroundEraseMask.shape(BackgroundEraseMask.SQUARE, 500,600,100,200);
        String circle = BackgroundEraseMask.shape(BackgroundEraseMask.CIRCLE, 0,0,10000,10000);
        String diamond = BackgroundEraseMask.shape(BackgroundEraseMask.DIAMOND, 10,20,30,40);
        assertEquals("1,100,200,500,600;", square);
        assertTrue(BackgroundEraseMask.valid(legacy + square + circle + diamond));
        assertEquals(4, BackgroundEraseMask.count(legacy + square + circle + diamond));
        assertFalse(BackgroundEraseMask.valid("4,0,0,10,10;"));
        assertFalse(BackgroundEraseMask.valid("1,0,0,0,10;"));
        assertFalse(BackgroundEraseMask.valid("2,0,0,10,100000001;"));
    }

    @Test public void oneShapeIsOneUndoableEdit() {
        CustomOverlayLayout layout = new CustomOverlayLayout(0);
        int id = CustomOverlayLayout.BACKGROUND;
        CustomOverlayHistory history = new CustomOverlayHistory(layout, id);
        String square = BackgroundEraseMask.shape(BackgroundEraseMask.SQUARE, 10,20,300,400);
        String circle = BackgroundEraseMask.shape(BackgroundEraseMask.CIRCLE, 500,600,700,800);
        layout.elements[id].eraseMask = square;
        history.record(layout, id);
        layout.elements[id].eraseMask += circle;
        history.record(layout, id);
        assertEquals(square, history.undo().layout.elements[id].eraseMask);
        assertEquals(square + circle, history.redo().layout.elements[id].eraseMask);
    }

    @Test public void polygonCutoutsPreserveMixedFormatAndRejectInvalidGeometry() {
        String polygon = BackgroundEraseMask.polygon(new int[]{100,100, 900,100, 800,500, 200,700}, 4);
        assertEquals("P,100,100,900,100,800,500,200,700;", polygon);
        String mixed = BackgroundEraseMask.segment(100,200,300,400,20,30)
                + BackgroundEraseMask.shape(BackgroundEraseMask.SQUARE, 0,0,200,200) + polygon;
        assertTrue(BackgroundEraseMask.valid(mixed));
        assertEquals(3, BackgroundEraseMask.count(mixed));
        assertEquals("", BackgroundEraseMask.polygon(new int[]{0,0,100,100,200,200}, 3));
        assertEquals("", BackgroundEraseMask.polygon(new int[]{0,0,100,0,0,0}, 3));
        assertFalse(BackgroundEraseMask.valid("P,0,0,100000001,0,0,100;"));
        assertFalse(BackgroundEraseMask.valid("P,0,0,100,100;"));
        assertFalse(BackgroundEraseMask.valid("P,0,0,100,100,0,100,10;"));
        assertTrue(BackgroundEraseMask.valid("P,0,100,100,0,0,0;"));
    }

    @Test public void closedPolygonIsOneUndoableEdit() {
        CustomOverlayLayout layout = new CustomOverlayLayout(0);
        int id = CustomOverlayLayout.BACKGROUND;
        CustomOverlayHistory history = new CustomOverlayHistory(layout, id);
        String polygon = BackgroundEraseMask.polygon(new int[]{0,0,500,0,300,500}, 3);
        Object group = new Object();
        history.begin(group);
        layout.elements[id].eraseMask = polygon;
        history.record(layout, id);
        history.end(group);
        assertEquals("", history.undo().layout.elements[id].eraseMask);
        assertEquals(polygon, history.redo().layout.elements[id].eraseMask);
    }
    @Test public void cutoutCoordinatesCanExtendBeyondEveryBackgroundEdge() {
        assertEquals(-2500, BackgroundEraseMask.quantizeOutside(-.25f));
        assertEquals(12500, BackgroundEraseMask.quantizeOutside(1.25f));
        assertEquals(BackgroundEraseMask.MAX_COORDINATE, BackgroundEraseMask.quantizeOutside(Float.MAX_VALUE));
        String square = BackgroundEraseMask.shape(BackgroundEraseMask.SQUARE, -2000,-3000,12000,13000);
        String circle = BackgroundEraseMask.shape(BackgroundEraseMask.CIRCLE, -5000,-5000,5000,5000);
        String diamond = BackgroundEraseMask.shape(BackgroundEraseMask.DIAMOND, 5000,5000,15000,15000);
        String polygon = BackgroundEraseMask.polygon(new int[]{-2000,-3000,12000,-3000,12000,13000,-2000,13000},4);
        assertFalse(polygon.isEmpty());
        assertTrue(BackgroundEraseMask.valid(square + circle + diamond + polygon));
        assertFalse(BackgroundEraseMask.valid("1,-100000001,0,100,100;"));
        assertFalse(BackgroundEraseMask.valid("P,-100000001,0,100,0,100,100;"));
        // Legacy brush validation stays unchanged.
        assertFalse(BackgroundEraseMask.valid("-1,0,10,10,20,20;"));
    }
}
