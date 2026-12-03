package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class OverlayBatteryLevelTest {
    @Test public void batteryElementIsAppendedAndOnlyRequestsBatteryLevel() {
        CustomOverlayLayout layout = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : layout.elements) e.enabled = false;
        assertEquals(43, CustomOverlayLayout.BACKGROUND);
        assertFalse(layout.elements[CustomOverlayLayout.BATTERY_LEVEL].enabled);
        assertEquals(0, layout.maskBits());
        layout.addElement(CustomOverlayLayout.BATTERY_LEVEL);
        assertTrue(layout.hasVisibleElement());
        assertEquals(MetricMask.BATTERY_LEVEL, layout.maskBits());
        assertEquals("85%", CustomOverlayLayout.previewValue(CustomOverlayLayout.BATTERY_LEVEL));
        assertTrue(layout.copy().elements[CustomOverlayLayout.BATTERY_LEVEL].enabled);
        layout.removeElement(CustomOverlayLayout.BATTERY_LEVEL);
        assertFalse(layout.hasVisibleElement());
        assertEquals(0, layout.maskBits());
    }

    @Test public void batteryOnlyChangesArePublishedAndInvalidValuesAreUnavailable() {
        OverlayMetricsStore store = new OverlayMetricsStore(null);
        for (int battery : new int[]{85, 84, 0, 100, -1, 101}) {
            store.publish(-1, "", -1, -1, null, null, -1, -1, -1,
                    -1, -1, -1, -1, -1, battery);
            assertEquals(battery >= 0 && battery <= 100 ? battery + "%" : "--%",
                    OverlayMetricsStore.read()[OverlayMetricsStore.BATTERY_LEVEL_INDEX]);
        }
    }
}
