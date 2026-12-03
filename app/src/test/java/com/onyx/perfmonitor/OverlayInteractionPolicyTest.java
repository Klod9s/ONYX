package com.onyx.perfmonitor;

import android.view.WindowManager;
import org.junit.Test;
import static org.junit.Assert.*;

public class OverlayInteractionPolicyTest {
    @Test public void togglingPreservesOtherWindowFlags() {
        int base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        int locked = OverlayInteractionPolicy.flags(base, true);
        assertEquals(base | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, locked);
        assertEquals(base, OverlayInteractionPolicy.flags(locked, false));
        assertEquals(locked, OverlayInteractionPolicy.flags(locked, true));
    }

    @Test public void lockedUsesSystemMaximumAndUnlockRestoresFullAlpha() {
        assertEquals(.8f, OverlayInteractionPolicy.alpha(true, .8f), 0f);
        assertEquals(.6f, OverlayInteractionPolicy.alpha(true, .6f), 0f);
        assertEquals(1f, OverlayInteractionPolicy.alpha(true, 1f), 0f);
        assertEquals(1f, OverlayInteractionPolicy.alpha(false, .8f), 0f);
        assertEquals(.8f, OverlayInteractionPolicy.alpha(true, Float.NaN), 0f);
    }
    @org.junit.Test public void compensationPreservesOpacityWithinWindowLimit() {
        org.junit.Assert.assertEquals(128, OverlayInteractionPolicy.compensateAlpha(102, .8f));
        org.junit.Assert.assertEquals(255, OverlayInteractionPolicy.compensateAlpha(255, .8f));
        org.junit.Assert.assertEquals(102, OverlayInteractionPolicy.compensateAlpha(102, 1f));
    }
}
