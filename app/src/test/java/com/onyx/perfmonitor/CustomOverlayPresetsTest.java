package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class CustomOverlayPresetsTest {
    @Test public void builtInCopiesRespectEnabledMetricsAndThermalIcon() {
        int mask = MetricMask.FPS | MetricMask.BATTERY_TEMP | MetricMask.FRAME_PACING
                | MetricMask.CPU_FREQUENCY | MetricMask.GPU_USAGE;
        for (int style = 0; style <= 1; style++) {
            CustomOverlayLayout layout = CustomOverlayPresets.create(style, mask);
            assertEquals(mask | MetricMask.THERMAL, layout.maskBits());
            assertEquals(style == 0 ? "Classic" : "Strip", layout.name);
            assertTrue(layout.elements[CustomOverlayLayout.THERMAL_ICON].enabled);
            assertFalse(layout.elements[CustomOverlayLayout.CPU].enabled);
            assertFalse(layout.elements[CustomOverlayLayout.RAM].enabled);
            assertTrue(layout.elements[CustomOverlayLayout.FRAME].enabled);
            assertTrue(layout.elements[CustomOverlayLayout.GRAPH].enabled);
            for (CustomOverlayLayout.Element e : layout.elements) {
                assertTrue(e.x + e.scaledWidth() <= layout.width + 0.001f);
                assertTrue(e.y + e.scaledHeight() <= layout.height + 0.001f);
            }
        }
    }

    @Test public void stripAndClassicHaveDifferentProportions() {
        int mask = MetricMask.FPS | MetricMask.BATTERY_TEMP | MetricMask.FRAME_PACING
                | MetricMask.CPU_USAGE | MetricMask.GPU_USAGE | MetricMask.RAM
                | MetricMask.CPU_FREQUENCY | MetricMask.GPU_FREQUENCY;
        CustomOverlayLayout classic = CustomOverlayPresets.create(0, mask);
        CustomOverlayLayout strip = CustomOverlayPresets.create(1, mask);
        assertTrue(strip.width > classic.width);
        assertTrue(strip.height < classic.height);
        assertEquals(classic.maskBits(), strip.maskBits());
    }

    @Test public void duplicateKeepsImportedIconColorLabelAndScaleIndependent() {
        CustomOverlayLayout source = new CustomOverlayLayout(0);
        int label = source.addCustomLabel();
        source.elements[label].label = "My label";
        int icon = source.importIcon("image");
        source.elements[icon].customColor = 0xff123456;
        source.scaleElement(icon, 50);
        CustomOverlayLayout copy = source.copy();
        copy.name = "Duplicate";
        copy.elements[label].label = "Changed";
        copy.elements[icon].customColor = 0xffabcdef;
        copy.scaleElement(icon, 100);
        assertEquals("My label", source.elements[label].label);
        assertEquals(Integer.valueOf(0xff123456), source.elements[icon].customColor);
        assertEquals(50, source.elements[icon].scalePercent);
        assertEquals("image", copy.elements[icon].imageData);
        assertEquals("Layout 1", source.name);
    }
    @Test public void originalSeparatorAndGraphRulesArePreserved() {
        int mask = MetricMask.FPS | MetricMask.BATTERY_TEMP | MetricMask.FRAME_PACING
                | MetricMask.CPU_USAGE | MetricMask.GPU_USAGE | MetricMask.RAM
                | MetricMask.CPU_FREQUENCY | MetricMask.GPU_FREQUENCY;
        CustomOverlayLayout classic = CustomOverlayPresets.create(0, mask);
        CustomOverlayLayout strip = CustomOverlayPresets.create(1, mask);
        assertEquals(50, classic.elements[CustomOverlayLayout.GRAPH].graphRange);
        assertEquals(20, strip.elements[CustomOverlayLayout.GRAPH].graphRange);
        assertEquals(16, classic.elements[CustomOverlayLayout.FPS].size);
        assertFalse(classic.elements[CustomOverlayLayout.LABEL_START].enabled);
        assertEquals(17, strip.elements[CustomOverlayLayout.FPS].size);
        assertEquals("CPU ", classic.elements[CustomOverlayLayout.CPU].prefix);
        assertEquals("@ ", strip.elements[CustomOverlayLayout.GPU_FREQ].prefix);
        assertEquals(175, strip.elements[CustomOverlayLayout.GPU_FREQ].opacity);
        assertEquals(3, count(classic, CustomOverlayLayout.HORIZONTAL_LINE));
        assertEquals(2, count(classic, CustomOverlayLayout.VERTICAL_LINE));
        assertEquals(2, count(strip, CustomOverlayLayout.VERTICAL_LINE));
        assertEquals(2, count(strip, CustomOverlayLayout.DOT));
    }

    private static int count(CustomOverlayLayout layout, int kind) {
        int count = 0;
        for (int i = CustomOverlayLayout.DECOR_START; i < CustomOverlayLayout.COUNT; i++)
            if (layout.elements[i].enabled && layout.elements[i].decoration == kind) count++;
        return count;
    }

    @Test public void allMetricCombinationsRemainInsideCanvas() {
        int[] bits = {MetricMask.FPS, MetricMask.BATTERY_TEMP, MetricMask.FRAME_PACING,
                MetricMask.CPU_USAGE, MetricMask.GPU_USAGE, MetricMask.RAM,
                MetricMask.CPU_FREQUENCY, MetricMask.GPU_FREQUENCY};
        for (int combo = 1; combo < 256; combo++) {
            int mask = 0;
            for (int i = 0; i < bits.length; i++)
                if ((combo & (1 << i)) != 0) mask |= bits[i];
            for (int style = 0; style <= 1; style++) {
                CustomOverlayLayout l = CustomOverlayPresets.create(style, mask);
                int expected = mask | ((mask & MetricMask.BATTERY_TEMP) != 0 ? MetricMask.THERMAL : 0);
                assertEquals(expected, l.maskBits());
                for (CustomOverlayLayout.Element e : l.elements) {
                    assertTrue(e.x >= 0 && e.y >= 0);
                    assertTrue(e.x + e.scaledWidth() <= l.width + 0.001f);
                    assertTrue(e.y + e.scaledHeight() <= l.height + 0.001f);
                }
            }
        }
    }

    @Test public void multipleDecorationsAreIndependentAndNeedNoSampling() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        int dot = l.addDecoration(CustomOverlayLayout.DOT);
        int line = l.addDecoration(CustomOverlayLayout.HORIZONTAL_LINE);
        int another = l.addDecoration(CustomOverlayLayout.DOT);
        assertNotEquals(dot, another);
        assertEquals("Dot", l.elementName(dot));
        assertEquals("Horizontal line", l.elementName(line));
        assertEquals(0, l.maskBits());
        assertFalse(CustomOverlayLayout.isIcon(dot));
        assertFalse(l.usesIcon(line));
        CustomOverlayLayout copy = l.copy();
        copy.removeElement(dot);
        assertTrue(l.elements[dot].enabled);
        assertEquals(dot, copy.addDecoration(CustomOverlayLayout.VERTICAL_LINE));
        assertEquals("Vertical line", copy.elementName(dot));
        assertTrue(CustomOverlayLayout.isRedundantIcon(CustomOverlayLayout.ICON_START + CustomOverlayLayout.CPU_FREQ));
        assertTrue(CustomOverlayLayout.isRedundantIcon(CustomOverlayLayout.ICON_START + CustomOverlayLayout.GPU_FREQ));
        assertFalse(CustomOverlayLayout.isRedundantIcon(CustomOverlayLayout.ICON_START + CustomOverlayLayout.CPU));
    }

}
