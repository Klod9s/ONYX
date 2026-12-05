package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class OverlayPowerTest {
    @Test public void powerIsAnOptionalAppendedElement() {
        CustomOverlayLayout layout = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : layout.elements) e.enabled = false;
        assertEquals(44, CustomOverlayLayout.BATTERY_LEVEL);
        assertEquals(45, CustomOverlayLayout.POWER);
        assertFalse(layout.elements[CustomOverlayLayout.POWER].enabled);
        assertEquals(0, layout.maskBits());
        layout.addElement(CustomOverlayLayout.POWER);
        assertTrue(layout.hasVisibleElement());
        MetricMask mask = MetricMask.forOverlayLayout(layout.maskBits());
        assertEquals(MetricMask.BATTERY_POWER, mask.bits);
        assertTrue(mask.needsBatteryCurrent());
        assertTrue(mask.needsBatteryVoltage());
        assertFalse(mask.needsFrameData());
        assertEquals(OverlayMetricsStore.POWER_INDEX,
                CustomOverlayLayout.readingIndex(CustomOverlayLayout.POWER));
        assertEquals("3.82 W", CustomOverlayLayout.previewValue(CustomOverlayLayout.POWER));
        assertTrue(layout.copy().elements[CustomOverlayLayout.POWER].enabled);
        layout.removeElement(CustomOverlayLayout.POWER);
        assertEquals(0, layout.maskBits());
    }

    private static void publish(OverlayMetricsStore store, double power) {
        store.publish(-1, "", -1, -1, null, null, -1, -1, -1,
                -1, -1, -1, -1, -1, 85, power);
    }

    @Test public void publishesSignedPowerAndClearsUnavailableReadings() {
        OverlayMetricsStore store = new OverlayMetricsStore(null);
        double[] values = {3.82, -2.4, 0, -1, Double.NaN, Double.POSITIVE_INFINITY};
        String[] expected = {"3.82 W", "-2.40 W", "0.00 W", "-- W", "-- W", "-- W"};
        for (int i = 0; i < values.length; i++) {
            publish(store, values[i]);
            assertEquals(expected[i], OverlayMetricsStore.read()[OverlayMetricsStore.POWER_INDEX]);
            assertEquals("85%", OverlayMetricsStore.read()[OverlayMetricsStore.BATTERY_LEVEL_INDEX]);
        }
    }

    @Test public void explicitValidityDisplaysExactlyOneWattDischarge() {
        OverlayMetricsStore store = new OverlayMetricsStore(null);
        store.publish(-1, "", -1, -1, null, null, -1, -1, -1,
                -1, -1, -1, -1, -1, 85, -1, -1, true);
        assertEquals("-1.00 W", OverlayMetricsStore.read()[OverlayMetricsStore.POWER_INDEX]);
        publish(store, -1);
        assertEquals("-- W", OverlayMetricsStore.read()[OverlayMetricsStore.POWER_INDEX]);
    }

    @Test public void unchangedRoundedPowerReusesImmutableSnapshot() {
        OverlayMetricsStore store = new OverlayMetricsStore(null);
        publish(store, 3.821);
        String[] first = OverlayMetricsStore.renderSnapshot();
        publish(store, 3.824);
        assertSame(first, OverlayMetricsStore.renderSnapshot());
        publish(store, 3.83);
        assertNotSame(first, OverlayMetricsStore.renderSnapshot());
        assertEquals("3.82 W", first[OverlayMetricsStore.POWER_INDEX]);
        assertEquals("3.83 W", OverlayMetricsStore.renderSnapshot()[OverlayMetricsStore.POWER_INDEX]);
    }
}
