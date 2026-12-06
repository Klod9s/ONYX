package com.onyx.perfmonitor;

import android.os.Build;
import android.view.Gravity;
import android.view.WindowManager;

/** Identical screen coordinates for the visual window and optional input window. */
final class OverlayWindowLayout {
    private OverlayWindowLayout() {}

    @android.annotation.SuppressLint("RtlHardcoded")
    @SuppressWarnings("deprecation")
    static void apply(WindowManager.LayoutParams params) {
        // Positions are physical x/y offsets from the upper-left display corner,
        // not start/end offsets (which would reverse dragging on RTL devices).
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.flags |= WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN;
        // Never request an unbounded window; our position/scale policy also
        // constrains the whole measured visual rectangle to the target display.
        params.flags &= ~WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS;
        if (Build.VERSION.SDK_INT >= 30) {
            params.setFitInsetsTypes(0);
            params.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        } else {
            // Legacy window policy: request the full screen without taking
            // focus. OEMs may still reserve navigation/cutout regions.
            params.flags |= WindowManager.LayoutParams.FLAG_FULLSCREEN;
            if (Build.VERSION.SDK_INT >= 28) {
                params.layoutInDisplayCutoutMode =
                        WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            }
        }
    }
}
