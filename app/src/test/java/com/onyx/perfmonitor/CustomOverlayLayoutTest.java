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
}
