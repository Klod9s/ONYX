package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class CustomOverlayRecordingStatusTest {
    @Test public void statusRequestsNoMetricsAndUsesIndependentColors() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        l.addElement(CustomOverlayLayout.RECORDING_STATUS);
        CustomOverlayLayout.Element e = l.elements[CustomOverlayLayout.RECORDING_STATUS];
        assertTrue(e.statusVisible(false));
        assertTrue(e.statusVisible(true));
        assertEquals(CustomOverlayLayout.DEFAULT_IDLE_COLOR, e.statusColor(false));
        assertEquals(CustomOverlayLayout.DEFAULT_RECORDING_COLOR, e.statusColor(true));
        e.idleColor = 0xff123456;
        e.recordingColor = 0xffabcdef;
        e.hideWhenIdle = true;
        assertFalse(e.statusVisible(false));
        assertTrue(e.statusVisible(true));
        assertEquals(0xff123456, e.statusColor(false));
        assertEquals(0xffabcdef, e.statusColor(true));
        assertEquals(0, l.maskBits());
        l.removeElement(CustomOverlayLayout.RECORDING_STATUS);
        assertFalse(e.statusVisible(false));
        assertFalse(e.statusVisible(true));
    }

    @Test public void customStatusIconAndPreferencesAreCopiedAndCompared() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        l.addElement(CustomOverlayLayout.RECORDING_STATUS);
        CustomOverlayLayout.Element e = l.elements[CustomOverlayLayout.RECORDING_STATUS];
        e.imageData = "custom-icon";
        e.hideWhenIdle = true;
        e.opacity = 160;
        e.recordingColor = 0xff44ccff;
        e.idleColor = 0xff222222;
        l.scaleElement(CustomOverlayLayout.RECORDING_STATUS, 150);
        CustomOverlayLayout copy = l.copy();
        assertTrue(l.sameContent(copy));
        copy.elements[CustomOverlayLayout.RECORDING_STATUS].idleColor = 0xff999999;
        assertFalse(l.sameContent(copy));
        l.removeElement(CustomOverlayLayout.RECORDING_STATUS);
        assertEquals("", e.imageData);
    }

    @Test public void hidingIndicatorDoesNotChangeOverlayBoundsOrRequestSampling() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        l.enableIndependentInteraction();
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        l.resize(24, 24);
        l.addElement(CustomOverlayLayout.RECORDING_STATUS);
        CustomOverlayLayout.Element e = l.elements[CustomOverlayLayout.RECORDING_STATUS];
        e.x = 90; e.y = 40;
        l.constrain(e);
        CustomOverlayLayout.Bounds before = l.visualBounds();
        e.hideWhenIdle = true;
        CustomOverlayLayout.Bounds after = l.visualBounds();
        assertEquals(before.right, after.right);
        assertEquals(before.bottom, after.bottom);
        assertTrue(l.needsSeparateTouch(after));
        assertEquals(0, l.maskBits());
        e.imageData = null;
        l.constrain(e);
        assertEquals("", e.imageData);
        assertTrue(e.enabled);
    }
}
