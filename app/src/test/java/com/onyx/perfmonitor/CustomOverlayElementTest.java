package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class CustomOverlayElementTest {
    @Test public void iconsAndLabelsAreIndependentAndDoNotRequestMetrics() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        int icon = CustomOverlayLayout.ICON_START + CustomOverlayLayout.CPU;
        int label = CustomOverlayLayout.LABEL_START + CustomOverlayLayout.CPU;
        l.addElement(icon);
        l.addElement(label);
        assertTrue(l.elements[icon].enabled);
        assertTrue(l.elements[label].enabled);
        assertFalse(l.usesIcon(label));
        assertTrue(l.usesIcon(icon));
        assertEquals(0, l.maskBits());
        l.elements[icon].enabled = false;
        assertTrue(l.elements[label].enabled);
        assertEquals(0, l.maskBits());
    }

    @Test public void iconScaleExpandsBoundsAndClampsToCanvas() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        int id = CustomOverlayLayout.ICON_START;
        l.addElement(id);
        l.resizeIcon(id, 8);
        assertEquals(20, l.elements[id].size);
        assertTrue(l.elements[id].width >= 20);
        assertTrue(l.elements[id].height >= 20);
        l.resizeIcon(id, 1000);
        assertEquals(64, l.elements[id].size);
        assertTrue(l.elements[id].y + l.elements[id].height <= l.height);
    }

    @Test public void addingElementUsesFreeSpaceWhenAvailable() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        int a = CustomOverlayLayout.ICON_START, b = a + 1;
        l.addElement(a);
        l.addElement(b);
        assertTrue(l.elements[b].x >= l.elements[a].width
                || l.elements[b].y >= l.elements[a].height);
    }

    @Test public void oldLabelIconModeRemainsCompatible() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        int id = CustomOverlayLayout.LABEL_START;
        l.elements[id].icon = true;
        assertTrue(l.usesIcon(id));
        assertTrue(l.copy().usesIcon(id));
    }
}
