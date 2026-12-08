package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class AppUiStyleTest {
    @Test public void defaultAndUnknownStylesRemainOnyx() {
        assertEquals(AppUiStyle.ONYX, AppUiStyle.normalize(null));
        assertEquals(AppUiStyle.ONYX, AppUiStyle.normalize("unknown"));
        assertEquals(AppUiStyle.ONYX, AppUiStyle.normalize(AppUiStyle.ONYX));
    }

    @Test public void materialStyleIsExplicitOptIn() {
        assertEquals(AppUiStyle.MATERIAL, AppUiStyle.normalize(AppUiStyle.MATERIAL));
        assertEquals("Material 3", AppUiStyle.label(AppUiStyle.MATERIAL));
    }
    @Test public void minimalStyleIsExplicitOptIn() {
        assertEquals(AppUiStyle.MINIMAL, AppUiStyle.normalize(AppUiStyle.MINIMAL));
        assertEquals("Minimal", AppUiStyle.label(AppUiStyle.MINIMAL));
        assertEquals(AppUiStyle.ONYX, AppUiStyle.normalize("Minimal"));
    }
}
