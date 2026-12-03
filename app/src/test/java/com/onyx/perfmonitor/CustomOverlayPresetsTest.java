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
}
