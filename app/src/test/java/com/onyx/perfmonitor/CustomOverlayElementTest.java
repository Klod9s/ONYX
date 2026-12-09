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
    @Test public void importedSlotsAreIndependentAndDoNotEnableSampling() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        for (int i = CustomOverlayLayout.IMPORT_START; i < CustomOverlayLayout.IMPORT_END; i++) {
            assertEquals(i, l.importIcon("data" + i));
            assertTrue(l.usesIcon(i));
            assertEquals("data" + i, l.elements[i].imageData);
        }
        assertEquals(-1, l.importIcon("extra"));
        assertEquals(0, l.maskBits());
        int first = CustomOverlayLayout.IMPORT_START;
        CustomOverlayLayout copy = l.copy();
        copy.removeElement(first);
        assertTrue(l.elements[first].enabled);
        assertEquals("", copy.elements[first].imageData);
        assertEquals(first, copy.importIcon("new"));
        assertEquals(0, copy.maskBits());
    }

    @Test public void individualColorsOverrideLegacyDefaultsAndSurviveCopy() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        CustomOverlayLayout.Element e = l.elements[CustomOverlayLayout.FPS];
        assertEquals(0xff45a8f5, e.color(0xff45a8f5, 0xffffffff));
        e.customColor = 0xffff6600;
        assertEquals(0xffff6600, e.color(0xff000000, 0xffffffff));
        assertEquals(0xffff6600, l.copy().elements[CustomOverlayLayout.FPS].color(0, 0));
        e.customColor = null;
        e.accent = false;
        assertEquals(0xffffffff, e.color(0xff45a8f5, 0xffffffff));
    }

    @Test public void genericLabelsUseFreeSlotsAndKeepLegacyPositions() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        int existing = CustomOverlayLayout.LABEL_START;
        assertEquals("FPS", l.elements[existing].label);
        int first = l.addCustomLabel(), second = l.addCustomLabel();
        assertTrue(CustomOverlayLayout.isLabel(first));
        assertTrue(CustomOverlayLayout.isLabel(second));
        assertNotEquals(first, second);
        l.elements[first].label = "Custom";
        assertEquals("Label · Custom", l.elementName(first));
        assertEquals("Label", l.elements[second].label);
        assertEquals("FPS", l.elements[existing].label);
        l.removeElement(first);
        assertEquals(first, l.addCustomLabel());
        assertEquals("Label", l.elements[first].label);
        assertFalse(l.elements[first].icon);
    }

    @Test public void customLabelsAndThermalIconRequestOnlyRequiredMetrics() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element item : l.elements) item.enabled = false;
        for (int i = CustomOverlayLayout.LABEL_START; i < CustomOverlayLayout.ICON_START; i++)
            assertEquals(i, l.addCustomLabel());
        assertEquals(-1, l.addCustomLabel());
        assertEquals(0, l.maskBits());
        l.addElement(CustomOverlayLayout.THERMAL_ICON);
        assertTrue(l.usesIcon(CustomOverlayLayout.THERMAL_ICON));
        assertFalse(CustomOverlayLayout.isImportedIcon(CustomOverlayLayout.THERMAL_ICON));
        assertEquals(MetricMask.THERMAL, l.maskBits());
        l.removeElement(CustomOverlayLayout.THERMAL_ICON);
        assertEquals(0, l.maskBits());
    }


    @Test public void batteryCurrentIsAnIndependentOptInMetric() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        int id = CustomOverlayLayout.BATTERY_CURRENT;
        l.addElement(id);
        assertEquals("Battery current", l.elementName(id));
        assertEquals("-850 mA", CustomOverlayLayout.previewValue(id));
        assertEquals(OverlayMetricsStore.BATTERY_CURRENT_INDEX, CustomOverlayLayout.readingIndex(id));
        assertEquals(MetricMask.BATTERY_CURRENT, l.maskBits());
        assertTrue(l.copy().elements[id].enabled);
        l.removeElement(id);
        assertEquals(0, l.maskBits());
    }
    @Test public void displayRefreshRateIsIndependentAndDoesNotDemandSampling() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        int id = CustomOverlayLayout.SCREEN_REFRESH_RATE;
        assertEquals(CustomOverlayLayout.BATTERY_CURRENT + 1, id);
        assertFalse(l.elements[id].enabled);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        l.addElement(id);
        assertTrue(l.elements[id].enabled);
        assertEquals("Screen refresh rate", l.elementName(id));
        assertEquals("120 Hz", CustomOverlayLayout.previewValue(id));
        assertEquals(0, l.maskBits());
        l.elements[id].prefix = "Hz: ";
        assertTrue(l.copy().sameContent(l));
    }
}
