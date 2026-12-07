package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class OverlayFontChoicesTest {
    @Test public void explicitSystemFontCandidatesAreDistinct() {
        assertEquals(0, OverlayFonts.builtinFiles(OverlayFonts.DEFAULT).length);
        assertEquals(0, OverlayFonts.builtinFiles("sans-serif").length);
        assertEquals("NotoSerif-Regular.ttf", OverlayFonts.builtinFiles("serif")[0]);
        assertEquals("RobotoMono-Regular.ttf", OverlayFonts.builtinFiles("monospace")[0]);
        assertEquals("RobotoCondensed-Regular.ttf", OverlayFonts.builtinFiles("sans-serif-condensed")[0]);
    }

    @Test public void legacySansSerifRemainsValidButIsNotListedTwice() {
        assertTrue(Arrays.asList(OverlayFonts.IDS).contains("sans-serif"));
        assertFalse(Arrays.asList(OverlayFonts.SELECTABLE_IDS).contains("sans-serif"));
        assertArrayEquals(new String[]{OverlayFonts.DEFAULT, "serif", "monospace", "sans-serif-condensed"},
                OverlayFonts.SELECTABLE_IDS);
        assertEquals(OverlayFonts.DEFAULT, OverlayFonts.pickerId("sans-serif"));
        assertEquals(OverlayFonts.DEFAULT, OverlayFonts.pickerId(null));
        assertEquals(OverlayFonts.label(OverlayFonts.DEFAULT), OverlayFonts.label("sans-serif"));
        assertEquals("serif", OverlayFonts.pickerId("serif"));
        String imported = "custom-00000000-0000-0000-0000-000000000001";
        assertEquals(imported, OverlayFonts.pickerId(imported));
    }
}
