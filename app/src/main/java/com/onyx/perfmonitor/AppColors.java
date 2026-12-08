package com.onyx.perfmonitor;

import android.content.Context;
import android.graphics.Color;

public final class AppColors {
    private AppColors() {}

    public static int accent(Context context) {
        if (AppUiStyle.MINIMAL.equals(context instanceof MainActivity
                ? ((MainActivity) context).activeUiStyle() : AppUiStyle.selected(context))) return AppUiStyle.foreground(context);
        int stored = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                .getInt("app_accent_color", Color.rgb(69, 168, 245));
        switch (stored) {
            case 0xff45a8f5: case 0xff65d6a5: case 0xffa78bfa: case 0xfff16b75: return stored;
            default: return 0xff45a8f5;
        }
    }

    /** B's colour: accent hue rotated by 240 degrees, kept vivid. */
    public static int compareB(Context context) {
        if (AppUiStyle.MINIMAL.equals(context instanceof MainActivity ? ((MainActivity) context).activeUiStyle() : AppUiStyle.selected(context))) return AppUiStyle.light(context) ? 0xff686868 : 0xffb0b0b0;
        float[] hsv = new float[3];
        Color.colorToHSV(accent(context), hsv);
        hsv[0] = (hsv[0] + 240f) % 360f;
        hsv[1] = Math.max(0.70f, hsv[1]);
        hsv[2] = Math.max(0.95f, hsv[2]);
        return Color.HSVToColor(hsv);
    }
}