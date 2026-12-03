package com.onyx.perfmonitor;

import android.view.WindowManager;

/** Only change the touch flag and window alpha; leave layout and sampling untouched. */
final class OverlayInteractionPolicy {
    private OverlayInteractionPolicy() {}

    static int flags(int previous, boolean locked) {
        return locked ? previous | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                : previous & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
    }

    static float alpha(boolean locked, float maximum) {
        if (!locked) return 1f;
        return Float.isFinite(maximum) && maximum >= 0f && maximum <= 1f ? maximum : .8f;
    }
}
