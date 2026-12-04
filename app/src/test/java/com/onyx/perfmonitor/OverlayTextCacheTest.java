package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class OverlayTextCacheTest {
    @Test public void unchangedLabelsReuseStringAndPrefixChangesAreRespected() {
        OverlayTextCache c = new OverlayTextCache();
        String first = c.display("CPU ", "20%");
        assertEquals("CPU 20%", first);
        assertSame(first, c.display("CPU ", new String("20%")));
        assertEquals("CPU", c.display("", "CPU"));
        assertEquals("GPU 20%", c.display("GPU ", "20%"));
        assertEquals("GPU 21%", c.display("GPU ", "21%"));
    }

    @Test public void textFitIsScopedToTextFontAndGeometry() {
        OverlayTextCache c = new OverlayTextCache();
        Object font = new Object();
        assertTrue(c.needsFit("60", font, 12, 30, 20));
        c.fitApplied("60", font, 12, 30, 20, 10, 2, -8);
        assertFalse(c.needsFit(new String("60"), font, 12, 30, 20));
        assertEquals(10f, c.fittedSize(), 0f);
        assertEquals(2f, c.descent(), 0f);
        assertEquals(-8f, c.ascent(), 0f);
        assertTrue(c.needsFit("120", font, 12, 30, 20));
        assertTrue(c.needsFit("60", new Object(), 12, 30, 20));
        assertTrue(c.needsFit("60", font, 13, 30, 20));
        assertTrue(c.needsFit("60", font, 12, 31, 20));
        assertTrue(c.needsFit("60", font, 12, 30, 21));
    }

    @Test public void replacingFitCannotReusePreviousGeometry() {
        OverlayTextCache c = new OverlayTextCache();
        Object font = new Object();
        c.fitApplied("60", font, 12, 30, 20, 10, 2, -8);
        c.fitApplied("60", font, 12, 20, 20, 7, 1, -5);
        assertTrue(c.needsFit("60", font, 12, 30, 20));
        assertFalse(c.needsFit("60", font, 12, 20, 20));
        assertEquals(7f, c.fittedSize(), 0f);
    }
}
