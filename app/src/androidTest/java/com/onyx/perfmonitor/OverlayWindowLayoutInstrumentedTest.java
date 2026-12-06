package com.onyx.perfmonitor;

import android.os.Build;
import android.view.Gravity;
import android.view.WindowManager;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class OverlayWindowLayoutInstrumentedTest {
    @android.annotation.SuppressLint("RtlHardcoded")
    @SuppressWarnings("deprecation")
    @Test public void visualAndInputWindowsShareBoundedPhysicalCoordinates() {
        WindowManager.LayoutParams visual = new WindowManager.LayoutParams();
        visual.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        WindowManager.LayoutParams input = new WindowManager.LayoutParams();
        input.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL;
        OverlayWindowLayout.apply(visual);
        OverlayWindowLayout.apply(input);
        for (WindowManager.LayoutParams p : new WindowManager.LayoutParams[]{visual, input}) {
            assertEquals(Gravity.TOP | Gravity.LEFT, p.gravity);
            assertTrue((p.flags & WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) != 0);
            assertTrue((p.flags & WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0);
            assertEquals(0, p.flags & WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            if (Build.VERSION.SDK_INT >= 30) {
                assertEquals(0, p.getFitInsetsTypes());
                assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS,
                        p.layoutInDisplayCutoutMode);
                assertEquals(0, p.flags & WindowManager.LayoutParams.FLAG_FULLSCREEN);
            } else {
                assertTrue((p.flags & WindowManager.LayoutParams.FLAG_FULLSCREEN) != 0);
                if (Build.VERSION.SDK_INT >= 28) {
                    assertEquals(WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES,
                            p.layoutInDisplayCutoutMode);
                }
            }
        }
        assertTrue((visual.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0);
        assertEquals(0, input.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        assertTrue((input.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0);
        int unlocked = OverlayInteractionPolicy.flags(visual.flags, false);
        assertTrue((unlocked & WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) != 0);
        assertEquals(0, unlocked & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
    }
}
