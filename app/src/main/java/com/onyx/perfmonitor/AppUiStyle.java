package com.onyx.perfmonitor;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

/** Activity-only visual style; never used to select a monitoring or overlay mode. */
final class AppUiStyle {
    static final String PREF = "app_ui_style";
    static final String ONYX = "onyx";
    static final String MATERIAL = "material3";
    static final int BACKGROUND = 0xff141218;
    static final int SURFACE = 0xff211f26;
    static final int CONTAINER = 0xff2b2930;
    static final int OUTLINE = 0xff49454f;
    static final int MUTED = 0xffcac4d0;

    private AppUiStyle() {}

    static String normalize(String value) {
        return MATERIAL.equals(value) ? MATERIAL : ONYX;
    }

    static String selected(Context context) {
        return normalize(context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                .getString(PREF, ONYX));
    }

    static String label(String value) {
        return MATERIAL.equals(value) ? "Material 3" : "ONYX";
    }

    static GradientDrawable solid(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    static int accentContainer(int accent) {
        return GlassStyle.mix(CONTAINER, accent, .24f);
    }

    static int actionColor(int accent) {
        // A dark tonal fill keeps the existing white action labels legible.
        return GlassStyle.mix(0xff141218, accent, .36f);
    }
}
