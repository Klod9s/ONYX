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
    @Test public void hiddenWindowIsTransparentAndUntouchableRegardlessOfLock() {
        int base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        for (boolean locked : new boolean[]{false, true}) {
            int hidden = OverlayInteractionPolicy.flags(base, locked, true);
            assertEquals(base | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, hidden);
            assertEquals(0f, OverlayInteractionPolicy.alpha(locked, true, .8f), 0f);
            assertEquals(OverlayInteractionPolicy.flags(base, locked),
                    OverlayInteractionPolicy.flags(hidden, locked, false));
            assertEquals(OverlayInteractionPolicy.alpha(locked, .8f),
                    OverlayInteractionPolicy.alpha(locked, false, .8f), 0f);
        }
    }

    @org.junit.Test public void compensationPreservesOpacityWithinWindowLimit() {
        org.junit.Assert.assertEquals(128, OverlayInteractionPolicy.compensateAlpha(102, .8f));
        org.junit.Assert.assertEquals(255, OverlayInteractionPolicy.compensateAlpha(255, .8f));
        org.junit.Assert.assertEquals(102, OverlayInteractionPolicy.compensateAlpha(102, 1f));
    }

    @Test public void fullOpacityIgnoresSavedLocksAndSeparateTouchWithoutChangingAutoHide() {
        int base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        for (boolean savedLock : new boolean[]{false, true}) {
            for (boolean needsSeparateTouch : new boolean[]{false, true}) {
                boolean touchThrough = OverlayInteractionPolicy.effectiveLock(true, savedLock)
                        || OverlayInteractionPolicy.separateTouch(true, needsSeparateTouch);
                assertFalse(touchThrough);
                assertEquals(base, OverlayInteractionPolicy.flags(base, touchThrough, false));
                assertEquals(1f, OverlayInteractionPolicy.alpha(touchThrough, false, .8f), 0f);
                assertEquals(0f, OverlayInteractionPolicy.alpha(touchThrough, true, .8f), 0f);
                assertEquals(base | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                        OverlayInteractionPolicy.flags(base, touchThrough, true));
                assertEquals(savedLock, OverlayInteractionPolicy.effectiveLock(false, savedLock));
                assertEquals(needsSeparateTouch, OverlayInteractionPolicy.separateTouch(false, needsSeparateTouch));
            }
        }
    }
}
