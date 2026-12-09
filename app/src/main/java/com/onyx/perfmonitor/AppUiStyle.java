package com.onyx.perfmonitor;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;

/** Activity-only visual style; never used to select a monitoring or overlay mode. */
final class AppUiStyle {
    static final String PREF = "app_ui_style";
    static final String ONYX = "onyx";
    static final String MATERIAL = "material3";
    static final String MINIMAL = "minimal";
    static final String MINIMAL_LIGHT = "minimal_light";
    static final int MINIMAL_BG = 0xff101010, MINIMAL_SURFACE = 0xff191919,
            MINIMAL_LINE = 0xff353535, MINIMAL_MUTED = 0xffb0b0b0;
    static final int BACKGROUND = 0xff141218;
    static final int SURFACE = 0xff211f26;
    static final int CONTAINER = 0xff2b2930;
    static final int OUTLINE = 0xff49454f;
    static final int MUTED = 0xffcac4d0;

    private AppUiStyle() {}

    static String normalize(String value) {
        return MINIMAL.equals(value) ? MINIMAL : MATERIAL.equals(value) ? MATERIAL : ONYX;
    }

    // Persist missing defaults once, preserving the appearance of installations
    // upgraded from versions where ONYX and Minimal Dark were implicit defaults.
    static void initializeDefaults(Context context) {
        android.content.SharedPreferences prefs = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE);
        if (prefs.contains(PREF) && prefs.contains(MINIMAL_LIGHT)) return;
        boolean legacy = prefs.contains(PREF) || prefs.contains(MINIMAL_LIGHT);
        try {
            android.content.pm.PackageInfo info = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            legacy |= info.lastUpdateTime > info.firstInstallTime;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) { }
        android.content.SharedPreferences.Editor editor = prefs.edit();
        if (!prefs.contains(PREF)) editor.putString(PREF, defaultStyle(legacy));
        if (!prefs.contains(MINIMAL_LIGHT)) editor.putBoolean(MINIMAL_LIGHT, defaultLight(legacy));
        editor.apply();
    }

    static String defaultStyle(boolean legacy) { return legacy ? ONYX : MINIMAL; }
    static boolean defaultLight(boolean legacy) { return !legacy; }

    static String selected(Context context) {
        return normalize(context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                .getString(PREF, MINIMAL));
    }

    static String label(String value) {
        return MINIMAL.equals(value) ? "Minimal" : MATERIAL.equals(value) ? "Material 3" : "ONYX";
    }

    static boolean lightSelected(Context context) {
        return context.getSharedPreferences("app_settings", Context.MODE_PRIVATE).getBoolean(MINIMAL_LIGHT, true);
    }

    static boolean light(Context context) {
        if (context instanceof MainActivity) return ((MainActivity) context).isMinimalLightUi();
        return MINIMAL.equals(selected(context)) && lightSelected(context);
    }

    static int minimalBg(Context c) { return light(c) ? Color.WHITE : MINIMAL_BG; }
    static int minimalSurfaceColor(Context c) { return light(c) ? 0xfffafafa : MINIMAL_SURFACE; }
    static int minimalLine(Context c) { return light(c) ? 0xffd4d4d4 : MINIMAL_LINE; }
    static int minimalMuted(Context c) { return light(c) ? 0xff595959 : MINIMAL_MUTED; }
    static int foreground(Context c) { return light(c) ? Color.BLACK : Color.WHITE; }

    static int textColor(Context c, int color) {
        if (!light(c)) return color;
        if (color == Color.WHITE || color == Color.LTGRAY) return Color.BLACK;
        if (Color.alpha(color) == 255 && androidx.core.graphics.ColorUtils.calculateLuminance(color) > .37)
            return GlassStyle.mix(color, Color.BLACK, .53f);
        return color;
    }

    static void applySystemBars(android.app.Activity a) {
        if (!MINIMAL.equals(selected(a))) return;
        a.getWindow().setStatusBarColor(minimalBg(a));
        a.getWindow().setNavigationBarColor(minimalBg(a));
        android.view.View decor = a.getWindow().getDecorView();
        int flags = decor.getSystemUiVisibility();
        int lightFlags = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
        if (android.os.Build.VERSION.SDK_INT >= 26) lightFlags |= android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        decor.setSystemUiVisibility(light(a) ? flags | lightFlags : flags & ~lightFlags);
    }

    static GradientDrawable minimalSurface(Context c, float radius, int strokePx) {
        GradientDrawable bg = solid(minimalSurfaceColor(c), radius);
        bg.setStroke(strokePx, minimalLine(c));
        return bg;
    }

    static RippleDrawable minimalAction(Context c, int accent, boolean selected, float radius, int strokePx) {
        GradientDrawable bg = solid(selected ? GlassStyle.mix(minimalBg(c), accent, .10f) : minimalSurfaceColor(c), radius);
        bg.setStroke(strokePx, selected ? accent : minimalLine(c));
        return new RippleDrawable(ColorStateList.valueOf(light(c) ? 0x18000000 : 0x22ffffff), bg, null);
    }

    /** Minimal menu choices share one appearance; only selection has a persistent outline. */
    static RippleDrawable minimalChoice(Context c, int accent, boolean selected, float radius, int strokePx) {
        if (selected) return minimalAction(c, accent, true, radius, strokePx);
        return new RippleDrawable(ColorStateList.valueOf(light(c) ? 0x18000000 : 0x22ffffff),
                null, solid(Color.WHITE, radius));
    }

    static GradientDrawable minimalSurface(float radius, int strokePx) {
        GradientDrawable bg = solid(MINIMAL_SURFACE, radius);
        bg.setStroke(strokePx, MINIMAL_LINE);
        return bg;
    }

    static RippleDrawable minimalAction(int accent, boolean selected, float radius, int strokePx) {
        GradientDrawable bg = solid(selected ? GlassStyle.mix(MINIMAL_BG, accent, .16f)
                : MINIMAL_SURFACE, radius);
        bg.setStroke(strokePx, selected ? accent : MINIMAL_LINE);
        return new RippleDrawable(ColorStateList.valueOf(0x22ffffff), bg, null);
    }

    static GradientDrawable solid(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }

    /** Static tonal surface: subtle top highlight and outline, no animated shaders. */
    static GradientDrawable raisedSurface(float radius, int tint, boolean featured, int strokePx) {
        int top = GlassStyle.mix(0xff292630, tint, featured ? .10f : .015f);
        int bottom = GlassStyle.mix(0xff1e1c23, tint, featured ? .035f : .005f);
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, bottom});
        d.setCornerRadius(radius);
        d.setStroke(strokePx, GlassStyle.mix(0xff39353f, tint, featured ? .17f : .015f));
        return d;
    }

    static RippleDrawable actionRipple(int color, float radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x28ffffff),
                solid(color, radius), solid(Color.WHITE, radius));
    }

    /** Static raised tonal action for the three Monitor buttons. */
    static RippleDrawable monitorAction(int tint, boolean primary, float radius, int strokePx) {
        int top = GlassStyle.mix(BACKGROUND, tint, primary ? .40f : .22f);
        int bottom = GlassStyle.mix(BACKGROUND, tint, primary ? .25f : .11f);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{top, bottom});
        bg.setCornerRadius(radius);
        bg.setStroke(strokePx, GlassStyle.mix(OUTLINE, tint, primary ? .62f : .37f));
        return new RippleDrawable(ColorStateList.valueOf(0x28ffffff), bg, solid(Color.WHITE, radius));
    }

    static int accentContainer(int accent) {
        return GlassStyle.mix(CONTAINER, accent, .24f);
    }

    static int actionColor(int accent) {
        // A dark tonal fill keeps the existing white action labels legible.
        return GlassStyle.mix(0xff141218, accent, .36f);
    }
}
