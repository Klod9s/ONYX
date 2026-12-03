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
        assertTrue(e.y + e.height <= l.height);
        assertTrue(e.x + e.width <= l.width);
    }
}
