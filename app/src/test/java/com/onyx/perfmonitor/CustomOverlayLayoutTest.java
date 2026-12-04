package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class CustomOverlayLayoutTest {
    @Test public void frameTimeAndGraphCanBeEnabledIndependently() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        l.elements[CustomOverlayLayout.FRAME].enabled = true;
        assertEquals(MetricMask.FRAME_PACING, l.maskBits());
        l.elements[CustomOverlayLayout.GRAPH].enabled = true;
        assertEquals(MetricMask.FRAME_PACING, l.maskBits());
        l.elements[CustomOverlayLayout.FRAME].enabled = false;
        assertEquals(MetricMask.FRAME_PACING, l.maskBits());
        l.elements[CustomOverlayLayout.GRAPH].enabled = false;
        assertEquals(0, l.maskBits());
    }

    @Test public void labelsDoNotRequestHardwareReads() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        l.elements[CustomOverlayLayout.LABEL_START].enabled = true;
        assertEquals(0, l.maskBits());
        l.elements[CustomOverlayLayout.FPS].enabled = true;
        assertEquals(MetricMask.FPS, l.maskBits());
        l.elements[CustomOverlayLayout.CPU_FREQ].enabled = true;
        assertEquals(MetricMask.FPS | MetricMask.CPU_FREQUENCY, l.maskBits());
    }

    @Test public void draftCopyDoesNotChangeStoredElements() {
        CustomOverlayLayout saved = new CustomOverlayLayout(0);
        CustomOverlayLayout copy = saved.copy();
        copy.elements[0].x = 50;
        copy.name = "Game";
        assertEquals(0, saved.elements[0].x);
        assertEquals("Layout 1", saved.name);
    }

    @Test public void canvasHasNoRequiredInsetAndClampsElementsToBounds() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        l.resize(40, 24);
        CustomOverlayLayout.Element e = l.elements[0];
        e.x = -4; e.y = 80;
        l.constrain(e);
        assertEquals(0, e.x);
        assertTrue(e.y + e.scaledHeight() <= l.height + 0.0001f);
        assertTrue(e.x + e.scaledWidth() <= l.width + 0.0001f);
        assertEquals(50, e.width); // original aspect ratio is retained
        assertEquals(29, e.height);
    }
    @Test public void elementScaleTransformsBothAxesAndContentEqually() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        CustomOverlayLayout.Element e = l.elements[CustomOverlayLayout.FPS];
        l.scaleElement(CustomOverlayLayout.FPS, 150);
        assertEquals(75f, e.scaledWidth(), 0.001f);
        assertEquals(43.5f, e.scaledHeight(), 0.001f);
        assertEquals(36f, e.size * e.scale(), 0.001f);
        assertEquals(50, e.width);
        assertEquals(150, l.copy().elements[CustomOverlayLayout.FPS].scalePercent);
        l.scaleElement(CustomOverlayLayout.FPS, 50);
        assertEquals(25f, e.scaledWidth(), 0.001f);
        assertEquals(14.5f, e.scaledHeight(), 0.001f);
        assertEquals(12f, e.size * e.scale(), 0.001f);
    }

    @Test public void scaleFitsCanvasAndPreservesGraphAspectRatio() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        CustomOverlayLayout.Element e = l.elements[CustomOverlayLayout.GRAPH];
        l.scaleElement(CustomOverlayLayout.GRAPH, 400);
        assertEquals(100, e.scalePercent);
        l.resize(90, 40);
        assertEquals(50, e.scalePercent);
        assertEquals(90f, e.scaledWidth(), 0.001f);
        assertEquals(11f, e.scaledHeight(), 0.001f);
        assertEquals(180, e.width);
        assertEquals(22, e.height);
    }

    @Test public void iconScaleUsesSameTransformAsText() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        int id = CustomOverlayLayout.ICON_START;
        l.scaleElement(id, 200);
        CustomOverlayLayout.Element e = l.elements[id];
        assertEquals(24f, e.scaledWidth(), 0.001f);
        assertEquals(24f, e.scaledHeight(), 0.001f);
        assertEquals(24f, e.size * e.scale(), 0.001f);
    }

    @Test public void graphWidthAndHeightCanChangeIndependentlyAtCurrentScale() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        l.resize(240, 120);
        CustomOverlayLayout.Element e = l.elements[CustomOverlayLayout.GRAPH];
        l.scaleElement(CustomOverlayLayout.GRAPH, 125);
        int originalHeight = e.height;
        int mask = l.maskBits();
        l.resizeGraph(true, 80);
        assertEquals(80, e.width);
        assertEquals(originalHeight, e.height);
        assertEquals(125, e.scalePercent);
        l.resizeGraph(false, 36);
        assertEquals(80, e.width);
        assertEquals(36, e.height);
        assertEquals(125, e.scalePercent);
        assertEquals(100f, e.scaledWidth(), .001f);
        assertEquals(45f, e.scaledHeight(), .001f);
        assertEquals(mask, l.maskBits());
        assertTrue(l.sameContent(l.copy()));
    }

    @Test public void graphDimensionsFitCanvasWithoutReducingScale() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        l.resize(240, 120);
        l.scaleElement(CustomOverlayLayout.GRAPH, 125);
        CustomOverlayLayout.Element e = l.elements[CustomOverlayLayout.GRAPH];
        l.resizeGraph(true, 1000);
        assertEquals(192, e.width);
        l.resizeGraph(false, 1000);
        assertEquals(96, e.height);
        assertEquals(125, e.scalePercent);
        assertTrue(e.x + e.scaledWidth() <= l.width);
        assertTrue(e.y + e.scaledHeight() <= l.height);
        l.resizeGraph(true, -5);
        assertEquals(1, e.width);
        assertEquals(96, e.height);
        assertEquals(125, e.scalePercent);
    }
}
