package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Activity-only appearance controls. Theme selection is applied on the next reopen. */
final class AppAppearanceSettingsBuilder {
    private static final String[] NAMES = {"ONYX", "Emerald", "Crimson"};
    private static final int[] COLORS = {0xff45a8f5, 0xff65d6a5, 0xfff16b75};
    private final MainActivity activity;
    private final SharedPreferences prefs;
    private final int muted, surface, outline;

    AppAppearanceSettingsBuilder(MainActivity activity) {
        this.activity = activity;
        prefs = activity.getSharedPreferences("app_settings", Context.MODE_PRIVATE);
        boolean material = activity.isMaterialUi();
        muted = activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : material ? AppUiStyle.MUTED : 0xff9baec2;
        surface = activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : material ? 0xff1e1c23 : 0xff19212d;
        outline = activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : material ? 0xff39353f : 0xff374658;
    }

    static String accentName(int color) {
        for (int i = 0; i < COLORS.length; i++) {
            if (color == COLORS[i]) return NAMES[i];
        }
        return "Custom";
    }

    View build() {
        LinearLayout body = column();
        LinearLayout stylePanel = panel();
        sectionHeading(stylePanel, "App UI style", R.drawable.ic_profile_classic);
        TextView hint = activity.text("", 12, false, muted);
        activity.add(stylePanel, hint, 0, 10);
        LinearLayout choices = row();
        choices.setPadding(dp(3), dp(3), dp(3), dp(3));
        choices.setBackground(AppUiStyle.solid(surface, dp(activity.isMinimalUi() ? 6 : 24)));
        LinearLayout onyx = styleCard(AppUiStyle.ONYX);
        LinearLayout material = styleCard(AppUiStyle.MATERIAL);
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(0, -2, 1f);
        first.setMarginEnd(dp(3));
        choices.addView(onyx, first);
        choices.addView(material, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout minimal = styleCard(AppUiStyle.MINIMAL);
        choices.addView(minimal, new LinearLayout.LayoutParams(0, -2, 1f));
        activity.add(stylePanel, choices, 0, 0);
        activity.add(body, stylePanel, 0, 10);
        Runnable refreshStyles = () -> {
            String selected = AppUiStyle.selected(activity);
            updateStyle(onyx, AppUiStyle.ONYX.equals(selected));
            updateStyle(material, AppUiStyle.MATERIAL.equals(selected));
            updateStyle(minimal, AppUiStyle.MINIMAL.equals(selected));
            boolean pending = !selected.equals(activity.activeUiStyle());
            hint.setText(pending
                    ? "Style saved. Reopen ONYX after finishing any recording to apply."
                    : "Changes app appearance only.");
        };
        onyx.setOnClickListener(v -> selectStyle(AppUiStyle.ONYX, refreshStyles));
        material.setOnClickListener(v -> selectStyle(AppUiStyle.MATERIAL, refreshStyles));
        minimal.setOnClickListener(v -> selectStyle(AppUiStyle.MINIMAL, refreshStyles));
        activity.appAccentRefreshers.add(refreshStyles);
        refreshStyles.run();

        if (activity.isMinimalUi()) {
            LinearLayout themePanel = panel();
            sectionHeading(themePanel, "Theme", R.drawable.ic_builder_palette);
            LinearLayout themes = row();
            LinearLayout dark = styleCard(AppUiStyle.MINIMAL);
            LinearLayout light = styleCard(AppUiStyle.MINIMAL);
            ((TextView) dark.getChildAt(0)).setText("Dark mode");
            ((TextView) light.getChildAt(0)).setText("Light mode");
            dark.setContentDescription("Dark mode"); light.setContentDescription("Light mode");
            themes.addView(dark, new LinearLayout.LayoutParams(0, -2, 1f));
            LinearLayout.LayoutParams lightParams = new LinearLayout.LayoutParams(0, -2, 1f);
            lightParams.setMarginStart(dp(6)); themes.addView(light, lightParams);
            activity.add(themePanel, themes, 0, 6);
            TextView modeHint = activity.text("", 12, false, muted);
            activity.add(themePanel, modeHint, 0, 0);
            Runnable refreshTheme = () -> {
                boolean lightSelected = AppUiStyle.lightSelected(activity);
                updateStyle(dark, !lightSelected); updateStyle(light, lightSelected);
                modeHint.setText(lightSelected != activity.isMinimalLightUi() ? "Theme saved. Reopen ONYX after finishing any recording to apply." : "Monochrome app appearance. Overlay colors are unchanged.");
            };
            dark.setOnClickListener(v -> { prefs.edit().putBoolean(AppUiStyle.MINIMAL_LIGHT, false).apply(); refreshTheme.run(); });
            light.setOnClickListener(v -> { prefs.edit().putBoolean(AppUiStyle.MINIMAL_LIGHT, true).apply(); refreshTheme.run(); });
            refreshTheme.run(); activity.add(body, themePanel, 0, 0);
            return body;
        }

        LinearLayout accentPanel = panel();
        sectionHeading(accentPanel, "App accent color", R.drawable.ic_builder_palette);
        LinearLayout swatches = row();
        for (int i = 0; i < COLORS.length; i++) {
            final int color = COLORS[i];
            final String name = NAMES[i];
            LinearLayout item = column();
            item.setGravity(Gravity.CENTER);
            item.setMinimumHeight(dp(66));
            item.setFocusable(true);
            FrameLayout ring = new FrameLayout(activity);
            GradientDrawable rim = circle(Color.TRANSPARENT);
            ring.setBackground(rim);
            TextView dot = activity.text("✓", 18, true,
                    androidx.core.graphics.ColorUtils.calculateLuminance(color) > .45 ? Color.BLACK : Color.WHITE);
            dot.setGravity(Gravity.CENTER);
            dot.setBackground(circle(color));
            ring.addView(dot, new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
            item.addView(ring, new LinearLayout.LayoutParams(dp(44), dp(44)));
            TextView label = activity.text(name, 11, false, muted);
            label.setGravity(Gravity.CENTER);
            item.addView(label, new LinearLayout.LayoutParams(-1, -2));
            Runnable refresh = () -> {
                boolean selected = activity.getAppAccentColor() == color;
                rim.setStroke(dp(2), selected ? color : Color.TRANSPARENT);
                dot.setText(selected ? "✓" : "");
                label.setTextColor(selected ? Color.WHITE : muted);
                item.setSelected(selected);
                item.setContentDescription(name + " accent" + (selected ? ", selected" : ""));
                item.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff), null,
                        AppUiStyle.solid(Color.WHITE, dp(14))));
            };
            activity.appAccentRefreshers.add(refresh);
            refresh.run();
            item.setOnClickListener(v -> {
                prefs.edit().putInt("app_accent_color", color).apply();
                activity.updateAppAccentColor();
            });
            swatches.addView(item, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        LinearLayout custom = column();
        custom.setGravity(Gravity.CENTER);
        custom.setMinimumHeight(dp(66));
        custom.setFocusable(true);
        FrameLayout customRing = new FrameLayout(activity);
        GradientDrawable customRim = circle(Color.TRANSPARENT);
        customRing.setBackground(customRim);
        TextView customDot = activity.text("+", 18, true, Color.WHITE);
        customDot.setGravity(Gravity.CENTER);
        GradientDrawable customFill = circle(surface);
        customDot.setBackground(customFill);
        customRing.addView(customDot, new FrameLayout.LayoutParams(dp(32), dp(32), Gravity.CENTER));
        custom.addView(customRing, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView customLabel = activity.text("Custom", 11, false, muted);
        customLabel.setGravity(Gravity.CENTER);
        custom.addView(customLabel, new LinearLayout.LayoutParams(-1, -2));
        custom.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff), null,
                AppUiStyle.solid(Color.WHITE, dp(14))));
        Runnable refreshCustom = () -> {
            int color = activity.getAppAccentColor();
            boolean selected = "Custom".equals(accentName(color));
            customRim.setStroke(dp(2), selected ? color : Color.TRANSPARENT);
            customFill.setColor(selected ? color : surface);
            customFill.setStroke(dp(1), selected ? color : outline);
            customDot.setText(selected ? "✓" : "+");
            customDot.setTextColor(selected && androidx.core.graphics.ColorUtils.calculateLuminance(color) > .45
                    ? Color.BLACK : Color.WHITE);
            customLabel.setTextColor(selected ? Color.WHITE : muted);
            custom.setSelected(selected);
            custom.setContentDescription("Custom accent" + (selected ? ", selected" : ""));
        };
        activity.appAccentRefreshers.add(refreshCustom);
        refreshCustom.run();
        custom.setOnClickListener(v -> activity.showCustomColorPicker("App accent color",
                activity.getAppAccentColor(), color -> {
                    prefs.edit().putInt("app_accent_color", AppColors.opaqueAccent(color)).apply();
                    activity.updateAppAccentColor();
                }));
        swatches.addView(custom, new LinearLayout.LayoutParams(0, -2, 1f));
        activity.add(accentPanel, swatches, 0, 8);
        activity.add(body, accentPanel, 0, 0);

        return body;
    }

    View buildMotionRow() {
        LinearLayout motion = row();
        motion.setMinimumHeight(dp(48));
        LinearLayout motionCopy = column();
        motionCopy.addView(activity.text("Allow animations", 14, true, Color.WHITE));
        addDescription(motionCopy, activity.text("Enable visual animations in the app.", 12, false, muted), 2);
        motion.addView(motionCopy, new LinearLayout.LayoutParams(0, -2, 1f));
        SettingsToggle toggle = new SettingsToggle(activity);
        toggle.setShowText(false);
        toggle.setContentDescription("Allow animations");
        toggle.setChecked(prefs.getBoolean("allow_animations", true));
        LinearLayout.LayoutParams toggleParams = new LinearLayout.LayoutParams(-2, -2);
        toggleParams.setMarginStart(dp(12));
        motion.addView(toggle, toggleParams);
        activity.styleToggle(toggle);
        toggle.setOnCheckedChangeListener((button, enabled) -> {
            prefs.edit().putBoolean("allow_animations", enabled).apply();
            activity.setAnimationsEnabled(enabled);
        });
        motion.setOnClickListener(v -> toggle.toggle());
        return motion;
    }

    private LinearLayout styleCard(String style) {
        LinearLayout card = row();
        card.setMinimumHeight(dp(42));
        card.setPadding(dp(8), dp(6), dp(8), dp(6));
        card.setFocusable(true);
        TextView title = activity.text(AppUiStyle.label(style), 13, true, Color.WHITE);
        title.setGravity(Gravity.CENTER);
        card.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        card.setContentDescription(AppUiStyle.label(style));
        return card;
    }

    private void updateStyle(LinearLayout card, boolean selected) {
        int accent = activity.getAppAccentColor();
        GradientDrawable bg = AppUiStyle.solid(
                selected ? GlassStyle.mix(surface, accent, .16f) : surface, dp(activity.isMinimalUi() ? 6 : 21));
        if (selected) bg.setStroke(dp(1), accent);
        card.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff), bg, null));
        card.setSelected(selected);

    }

    private void selectStyle(String style, Runnable refresh) {
        prefs.edit().putString(AppUiStyle.PREF, style).apply();
        refresh.run();
    }

    private GradientDrawable circle(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    /** Descriptions take the full available width; spacing is a top margin, not a width. */
    private void addDescription(LinearLayout parent, TextView description, int topMarginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(topMarginDp);
        parent.addView(description, lp);
    }

    LinearLayout panel() {
        LinearLayout panel = column();
        GradientDrawable bg = AppUiStyle.solid(activity.isMaterialUi() ? 0xff201e24 : 0xff141c26,
                dp(activity.isMaterialUi() ? 18 : 12));
        bg.setStroke(dp(1), outline);
        panel.setBackground(activity.isMinimalUi() ? AppUiStyle.minimalSurface(activity, dp(6), dp(1)) : bg);
        panel.setPadding(dp(12), dp(12), dp(12), dp(12));
        return panel;
    }

    LinearLayout sectionHeading(String label, int icon) {
        LinearLayout heading = row();
        android.widget.ImageView image = new android.widget.ImageView(activity);
        image.setImageResource(icon);
        Runnable refresh = () -> image.setColorFilter(activity.getAppAccentColor());
        activity.appAccentRefreshers.add(refresh);
        refresh.run();
        if (!activity.isMinimalUi()) heading.addView(image, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView title = activity.text(label, 14, true, Color.WHITE);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
        params.setMarginStart(dp(activity.isMinimalUi() ? 0 : 9));
        heading.addView(title, params);
        return heading;
    }

    private void sectionHeading(LinearLayout body, String label, int icon) {
        activity.add(body, sectionHeading(label, icon), 0, 8);
    }

    private LinearLayout column() {
        LinearLayout view = new LinearLayout(activity);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private LinearLayout row() {
        LinearLayout view = new LinearLayout(activity);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private int dp(int n) { return activity.dp(n); }
}
