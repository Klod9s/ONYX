package com.onyx.perfmonitor;

import android.view.WindowManager;

/** Only change the touch flag and window alpha; leave layout and sampling untouched. */
final class OverlayInteractionPolicy {
    static final String FULL_OPACITY = "overlay_full_opacity";
    private OverlayInteractionPolicy() {}

    static boolean effectiveLock(boolean fullOpacity, boolean requested) { return !fullOpacity && requested; }
    static boolean separateTouch(boolean fullOpacity, boolean required) { return !fullOpacity && required; }

    static int flags(int previous, boolean locked) {
        return locked ? previous | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                : previous & ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
    }

    static int flags(int previous, boolean locked, boolean hidden) {
        return flags(previous, locked || hidden);
    }

    static float alpha(boolean locked, boolean hidden, float maximum) {
        return hidden ? 0f : alpha(locked, maximum);
    }

    static int compensateAlpha(int alpha, float windowAlpha) {
        if (windowAlpha <= 0f || !Float.isFinite(windowAlpha)) return alpha;
        return Math.max(0, Math.min(255, Math.round(alpha / windowAlpha)));
    }

    static float alpha(boolean locked, float maximum) {
        if (!locked) return 1f;
        return Float.isFinite(maximum) && maximum >= 0f && maximum <= 1f ? maximum : .8f;
    }
}
