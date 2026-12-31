package com.onyx.perfmonitor;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.function.IntConsumer;

/** Non-scrolling dropdown for built-in styles and user-created layouts. */
final class OverlayStylePickerBuilder {
    private final MainActivity activity;

    OverlayStylePickerBuilder(MainActivity activity) {
        this.activity = activity;
    }

    void build(LinearLayout card) {
        build(card, activity.getPrefs().getInt("overlay_style", 0),
                value -> activity.getPrefs().edit().putInt("overlay_style", value).apply(), true);
    }

    void build(LinearLayout card, int saved, IntConsumer onChange, boolean global) {
        build(card, saved, onChange, global, false);
    }

    void build(LinearLayout card, int saved, IntConsumer onChange, boolean global, boolean compact) {
        final int[] selected = {saved == 1 || CustomOverlayLayout.isCustom(saved) ? saved : 0};
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(compact ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = activity.text("Overlay Style", 13, false, Color.WHITE);
        if (global) settingIcon(activity, label, R.drawable.ic_profile_classic);
        row.addView(label, compact ? new LinearLayout.LayoutParams(-1, -2)
                : new LinearLayout.LayoutParams(0, -2, 1f));
        TextView picker = SettingsDropdown.picker(activity);
        LinearLayout.LayoutParams pickerLp = pickerLayoutParams(activity, picker, compact);
        row.addView(picker, pickerLp);

        Runnable refresh = () -> {
            int style = global ? activity.getPrefs().getInt("overlay_style", 0) : selected[0];
            selected[0] = style == 1 || CustomOverlayLayout.isCustom(style) ? style : 0;
            picker.setText(CustomOverlayStore.styleName(activity.getPrefs(), selected[0]));
            picker.setContentDescription("Overlay Style: " + picker.getText());
            boolean custom = CustomOverlayLayout.isCustom(selected[0]);
            if (global && activity.settingsContentBuilder != null) {
                activity.settingsContentBuilder.refreshHardwareProfileUi();
            } else {
                // Initial global construction and the per-app editor use the same dimmed state.
                for (int i = 0; i < card.getChildCount(); i++) {
                    View child = card.getChildAt(i);
                    if (child instanceof SettingsToggle && child != activity.overlayLockBox
                            && child != activity.overlayFullOpacityBox) {
                        child.setEnabled(!custom);
                        child.setAlpha(custom ? 0.45f : 1f);
                    }
                }
            }
        };

        picker.setOnClickListener(anchor -> showStyleMenu(picker, selected[0], style -> {
            selected[0] = style;
            onChange.accept(style);
            refresh.run();
        }));
        activity.add(card, row, 0, 8);
        if (global) {
            OverlayFontPicker.add(activity, card,
                    activity.getPrefs().getString(OverlayProfileStore.FONT, OverlayFonts.DEFAULT),
                    value -> activity.getPrefs().edit().putString(OverlayProfileStore.FONT, value).apply());
            activity.appAccentRefreshers.add(refresh);
            TextView editor = activity.text("Open Overlay Builder", 13, true, activity.getAppAccentColor());
            editor.setGravity(Gravity.CENTER);
            settingIcon(activity, editor, R.drawable.ic_profile_edit);
            editor.setPadding(activity.dp(8), activity.dp(12), activity.dp(8), activity.dp(12));
            Runnable styleEditor = () -> accentSurface(editor);
            activity.appAccentRefreshers.add(styleEditor);
            styleEditor.run();
            editor.setOnClickListener(view -> CustomOverlayEditor.choose(activity, refresh));
            editor.setFocusable(true);
            activity.add(card, editor, 0, 8);
            activity.add(card, activity.text("Custom layouts use their own element visibility; the switches above apply to Classic and Strip.",
                    11, false, 0xff919eaf), 0, 6);
        }
        refresh.run();
    }

    static void settingIcon(MainActivity activity, TextView view, int resource) {
        if (activity.isMinimalUi()) return;
        android.graphics.drawable.Drawable icon = activity.getDrawable(resource).mutate();
        icon.setBounds(0, 0, activity.dp(18), activity.dp(18));
        view.setCompoundDrawablesRelative(icon, null, null, null);
        view.setCompoundDrawablePadding(activity.dp(8));
        Runnable refresh = () -> icon.setTint(activity.getAppAccentColor());
        activity.appAccentRefreshers.add(refresh);
        refresh.run();
    }

    // Match both selectors at every available width and font scale.
    static LinearLayout.LayoutParams pickerLayoutParams(MainActivity activity, TextView view, boolean compact) {
        LinearLayout.LayoutParams lp = compact
                ? new LinearLayout.LayoutParams(-1, compactPickerHeight(activity, view))
                : new LinearLayout.LayoutParams(0, compactPickerHeight(activity, view), 1f);
        if (compact) lp.topMargin = activity.dp(4);
        else lp.setMarginStart(activity.dp(8));
        return lp;
    }

    // Both selectors use identical dimensions, including at larger font scales.
    static int compactPickerHeight(MainActivity activity, TextView view) {
        return Math.max(activity.dp(40),
                (int) Math.ceil(view.getPaint().getFontSpacing()) + activity.dp(12));
    }

    private void showStyleMenu(TextView anchor, int selected, IntConsumer onChange) {
        CustomOverlayStore.preserveReferencedLayouts(activity, activity.getPrefs());
        // Also preserve an old style supplied by an open per-app editor.
        CustomOverlayStore.preserveReferencedStyle(activity.getPrefs(), selected);
        java.util.List<Integer> styles = new java.util.ArrayList<>();
        styles.add(0);
        styles.add(1);
        styles.addAll(CustomOverlayStore.savedStyles(activity.getPrefs()));

        String[] labels = new String[styles.size()];
        for (int i = 0; i < labels.length; i++)
            labels[i] = CustomOverlayStore.styleName(activity.getPrefs(), styles.get(i));
        SettingsDropdown.show(activity, anchor, labels, i -> styles.get(i) == selected,
                false, i -> onChange.accept(styles.get(i)));
    }

    private void accentSurface(TextView view) {
        int accent = activity.getAppAccentColor();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : activity.isMaterialUi() ? AppUiStyle.accentContainer(accent) : (accent & 0x00ffffff) | 0x14000000);
        bg.setCornerRadius(activity.dp(activity.isMinimalUi() ? 6 : activity.isMaterialUi() ? 24 : 12));
        if (!activity.isMaterialUi()) bg.setStroke(activity.dp(1), accent);
        view.setBackground(new RippleDrawable(
                ColorStateList.valueOf((accent & 0x00ffffff) | 0x28000000), bg, null));
        view.setTextColor(accent);
    }
}
