package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WindowLayoutTest {
    @Test public void columnsUseUsableWidthAfterInsets() {
        assertTrue(WindowLayout.sideBySide(1800, 940, 3f, 600));
        assertFalse(WindowLayout.sideBySide(1799, 940, 3f, 600));
        assertFalse(WindowLayout.sideBySide(1200, 1920, 1.5f, 600));
        assertFalse(WindowLayout.sideBySide(1024, 1024, 1f, 560));
        assertTrue(WindowLayout.sideBySide(1120, 600, 2f, 560));
        assertFalse(WindowLayout.sideBySide(1119, 600, 2f, 560));
    }

    @Test public void shortStackSharesSpaceEvenDuringImageEditing() {
        for (float density : new float[]{1f, 1.5f, 2.625f, 3.5f}) {
            for (int height = 240; height <= 900; height++) {
                int px = Math.round(height * density);
                int normal = WindowLayout.canvasHeight(px, density, false);
                int image = WindowLayout.canvasHeight(px, density, true);
                assertTrue(normal <= image);
                assertTrue(normal >= Math.round(120 * density) - 1);
                assertTrue(px - image >= Math.min(px / 2, Math.round(200 * density)));
                if (height <= 399) assertEquals(px / 2, image);
            }
        }
    }

    @Test public void tallPortraitKeepsOriginalPreviewSizesAndToolbarSpace() {
        assertEquals(296, WindowLayout.canvasHeight(720, 1, false));
        assertEquals(396, WindowLayout.canvasHeight(720, 1, true));
        assertEquals(0, WindowLayout.canvasHeight(0, 1, false));
    }
}
