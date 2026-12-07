package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class PerCoreOverlayTest {
    @Test public void selectedMetricsAreIndependentAndAligned() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        l.enableIndependentInteraction();
        int bits = l.maskBits();
        int x = l.elements[CustomOverlayLayout.FPS].x;
        boolean[] usage = {true, false, true}, freq = {true, true, false};
        assertEquals(CustomOverlayLayout.CORE_USAGE_START, l.addCoreMetrics(usage, freq));
        CustomOverlayLayout.Element u0 = l.elements[CustomOverlayLayout.CORE_USAGE_START];
        CustomOverlayLayout.Element f0 = l.elements[CustomOverlayLayout.CORE_FREQ_START];
        CustomOverlayLayout.Element f1 = l.elements[CustomOverlayLayout.CORE_FREQ_START + 1];
        CustomOverlayLayout.Element u2 = l.elements[CustomOverlayLayout.CORE_USAGE_START + 2];
        assertTrue(u0.enabled && f0.enabled && f1.enabled && u2.enabled);
        assertFalse(l.elements[CustomOverlayLayout.CORE_USAGE_START + 1].enabled);
        CustomOverlayLayout.Element label0 = l.elements[CustomOverlayLayout.CORE_LABEL_START];
        assertTrue(label0.enabled);
        assertEquals("C0", label0.label);
        assertEquals("", u0.prefix);
        assertEquals("", f0.prefix);
        assertEquals(label0.y, u0.y);
        assertTrue(label0.x < u0.x && u0.x < f0.x);
        assertEquals(u0.y, f0.y);
        assertEquals(u0.y + 16, f1.y);
        assertEquals(u0.y + 32, u2.y);
        assertEquals(f0.x, f1.x);
        assertEquals(x, l.elements[CustomOverlayLayout.FPS].x);
        u0.x += 2;
        assertNotEquals(u0.x, f0.x);
        assertEquals(-1, l.addCoreMetrics(usage, freq));
        assertEquals(bits | MetricMask.CPU_USAGE | MetricMask.CPU_FREQUENCY, l.maskBits());
        assertTrue(l.sameContent(l.copy()));
    }

    @Test public void coreSlotsHaveStableReadingIndices() {
        for (int i = 0; i < CpuTopology.MAX_CORES; i++) {
            assertEquals(OverlayMetricsStore.CORE_USAGE_INDEX + i,
                    CustomOverlayLayout.readingIndex(CustomOverlayLayout.CORE_USAGE_START + i));
            assertEquals(OverlayMetricsStore.CORE_FREQ_INDEX + i,
                    CustomOverlayLayout.readingIndex(CustomOverlayLayout.CORE_FREQ_START + i));
        }
    }
}
