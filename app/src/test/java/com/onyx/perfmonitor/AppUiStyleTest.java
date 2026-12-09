package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class AppUiStyleTest {
    @Test public void freshInstallDefaultsToMinimalLight() {
        assertEquals(AppUiStyle.MINIMAL, AppUiStyle.defaultStyle(false));
        assertEquals(true, AppUiStyle.defaultLight(false));
        assertEquals(AppUiStyle.ONYX, AppUiStyle.defaultStyle(true));
        assertEquals(false, AppUiStyle.defaultLight(true));
    }
    @Test public void invalidStylesStillFallBackToOnyx() {
        assertEquals(AppUiStyle.ONYX, AppUiStyle.normalize(null));
        assertEquals(AppUiStyle.ONYX, AppUiStyle.normalize("unknown"));
        assertEquals(AppUiStyle.ONYX, AppUiStyle.normalize(AppUiStyle.ONYX));
    }

    @Test public void materialStyleIsExplicitOptIn() {
        assertEquals(AppUiStyle.MATERIAL, AppUiStyle.normalize(AppUiStyle.MATERIAL));
        assertEquals("Material 3", AppUiStyle.label(AppUiStyle.MATERIAL));
    }
    @Test public void minimalStyleIsRecognized() {
        assertEquals(AppUiStyle.MINIMAL, AppUiStyle.normalize(AppUiStyle.MINIMAL));
        assertEquals("Minimal", AppUiStyle.label(AppUiStyle.MINIMAL));
        assertEquals(AppUiStyle.ONYX, AppUiStyle.normalize("Minimal"));
    }
}
