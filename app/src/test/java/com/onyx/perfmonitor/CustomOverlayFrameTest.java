package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class CustomOverlayFrameTest {
    @Test public void frameIsIndependentOfCanvasAndDoesNotRequestMetrics() {
        CustomOverlayLayout layout = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : layout.elements) e.enabled = false;
        layout.resize(240, 120);
        assertEquals(46, CustomOverlayLayout.CUSTOM_FRAME);
        assertTrue(layout.importFrame("frame-data"));
        CustomOverlayLayout.Element frame = layout.elements[CustomOverlayLayout.CUSTOM_FRAME];
        assertEquals(240, frame.width);
        assertEquals(120, frame.height);
        assertEquals(CustomOverlayLayout.IMAGE_STRETCH, frame.imageFit);
        frame.width = 100; frame.height = 50; frame.x = 20; frame.y = 10;
        layout.scaleElement(CustomOverlayLayout.CUSTOM_FRAME, 120);
        assertEquals(240, layout.width);
        assertEquals(120, layout.height);
        assertFalse(layout.elements[CustomOverlayLayout.BACKGROUND].enabled);
        assertEquals(0, layout.maskBits());
        assertTrue(layout.hasVisibleElement());
        assertTrue(layout.importFrame("replacement"));
        assertEquals(100, frame.width);
        assertEquals(20, frame.x);
        assertEquals(120, frame.scalePercent);
        assertEquals("replacement", frame.imageData);
        assertTrue(layout.sameContent(layout.copy()));
        layout.removeElement(CustomOverlayLayout.CUSTOM_FRAME);
        assertFalse(frame.enabled);
        assertEquals("", frame.imageData);
        assertFalse(layout.hasVisibleElement());
    }

    @Test public void outlineVisibilityAndRecordingStatusAreIndependent() {
        CustomOverlayLayout layout = new CustomOverlayLayout(0);
        assertEquals(0x64ffffff, layout.outlineColor(false));
        assertEquals(0xff800020, layout.outlineColor(true));
        layout.recordingStatusBorder = false;
        assertEquals(0x64ffffff, layout.outlineColor(true));
        layout.showDefaultOutline = false;
        assertEquals(0, layout.outlineColor(false));
        assertEquals(0, layout.outlineColor(true));
        assertTrue(layout.sameContent(layout.copy()));
        layout.showDefaultOutline = true;
        assertEquals(0x64ffffff, layout.outlineColor(true));
        layout.recordingStatusBorder = true;
        layout.removeElement(CustomOverlayLayout.BACKGROUND);
        assertEquals(0, layout.outlineColor(false));
        assertEquals(0xff800020, layout.outlineColor(true));
    }

    @Test public void frameGeometryRemainsBoundedAfterCanvasResize() {
        CustomOverlayLayout layout = new CustomOverlayLayout(0);
        assertTrue(layout.importFrame("frame-data"));
        layout.resize(36, 28);
        CustomOverlayLayout.Element frame = layout.elements[CustomOverlayLayout.CUSTOM_FRAME];
        assertTrue(frame.x + frame.scaledWidth() <= layout.width + .001f);
        assertTrue(frame.y + frame.scaledHeight() <= layout.height + .001f);
        assertEquals(180, frame.width);
        assertEquals(64, frame.height);
    }

    @Test public void freeResizeKeepsOppositeEdgesAndOtherAxisFixed() {
        int[] out = new int[4];
        CustomOverlayImageGeometry.resizeFrame(240, 120, 30, 20, 100, 60, 4, -15, 25, false, out);
        assertArrayEquals(new int[]{15,20,115,60}, out);
        CustomOverlayImageGeometry.resizeFrame(240, 120, 30, 20, 100, 60, 7, 30, 15, false, out);
        assertArrayEquals(new int[]{30,20,100,75}, out);
        CustomOverlayImageGeometry.resizeFrame(240, 120, 30, 20, 100, 60, 0, 15, 10, false, out);
        assertArrayEquals(new int[]{45,30,85,50}, out);
    }

    @Test public void freeResizeAndMoveStayWithinCanvas() {
        int[] out = new int[4];
        CustomOverlayImageGeometry.resizeFrame(240, 120, 30, 20, 100, 60, 3, 900, 900, false, out);
        assertArrayEquals(new int[]{30,20,210,100}, out);
        CustomOverlayImageGeometry.resizeFrame(240, 120, 30, 20, 100, 60, 0, 900, 900, false, out);
        assertArrayEquals(new int[]{129,79,1,1}, out);
        CustomOverlayImageGeometry.resizeFrame(240, 120, 30, 20, 100, 60, -1, 900, -900, false, out);
        assertArrayEquals(new int[]{140,0,100,60}, out);
    }

    @Test public void freeResizeModeSurvivesConstraintsAndCopy() {
        CustomOverlayLayout layout = new CustomOverlayLayout(0);
        assertTrue(layout.importFrame("frame-data"));
        CustomOverlayLayout.Element frame = layout.elements[CustomOverlayLayout.CUSTOM_FRAME];
        frame.imageFit = CustomOverlayLayout.IMAGE_FREE;
        layout.constrain(frame);
        assertEquals(CustomOverlayLayout.IMAGE_FREE, frame.imageFit);
        assertTrue(layout.sameContent(layout.copy()));
    }
}
