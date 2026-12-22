package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public final class AppAccentColorTest {
    @Test public void arbitraryRgbAccentIsPreservedAndOpaque() {
        assertEquals(0xff123456, AppColors.opaqueAccent(0xff123456));
        assertEquals(0xff123456, AppColors.opaqueAccent(0x00123456));
        assertEquals(0xff123456, AppColors.opaqueAccent(0x80123456));
    }

    @Test public void violetIsCustomRatherThanASelectablePreset() {
        assertEquals("ONYX", AppAppearanceSettingsBuilder.accentName(0xff45a8f5));
        assertEquals("Emerald", AppAppearanceSettingsBuilder.accentName(0xff65d6a5));
        assertEquals("Crimson", AppAppearanceSettingsBuilder.accentName(0xfff16b75));
        assertEquals("Custom", AppAppearanceSettingsBuilder.accentName(0xffa78bfa));
        assertEquals("Custom", AppAppearanceSettingsBuilder.accentName(0xff123456));
    }
}
