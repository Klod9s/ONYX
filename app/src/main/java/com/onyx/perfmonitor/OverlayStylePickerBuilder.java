package com.onyx.perfmonitor;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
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
        TextView picker = activity.text("", 13, true, activity.getAppAccentColor());
        picker.setGravity(Gravity.CENTER);
        picker.setSingleLine(true);
        picker.setEllipsize(android.text.TextUtils.TruncateAt.END);
        picker.setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8));
        picker.setMinHeight(activity.dp(40));
        picker.setCompoundDrawablePadding(activity.dp(6));
        picker.setFocusable(true);
        LinearLayout.LayoutParams pickerLp = pickerLayoutParams(activity, picker, compact);
        row.addView(picker, pickerLp);

        Runnable refresh = () -> {
            int style = global ? activity.getPrefs().getInt("overlay_style", 0) : selected[0];
            selected[0] = style == 1 || CustomOverlayLayout.isCustom(style) ? style : 0;
            picker.setText(CustomOverlayStore.styleName(activity.getPrefs(), selected[0]));
            picker.setContentDescription("Overlay Style: " + picker.getText());
            picker.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_overlay_dropdown, 0);
            picker.setCompoundDrawableTintList(ColorStateList.valueOf(activity.isMinimalUi()
                    ? AppUiStyle.minimalMuted(activity) : 0xff919eaf));
            GradientDrawable neutral = new GradientDrawable();
            neutral.setColor(activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : activity.isMaterialUi() ? AppUiStyle.CONTAINER : 0xff19212d);
            neutral.setCornerRadius(activity.dp(activity.isMinimalUi() ? 6 : activity.isMaterialUi() ? 24 : 12));
            if (!activity.isMaterialUi()) neutral.setStroke(activity.dp(1), activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : 0xff374658);
            picker.setBackground(activity.isMinimalUi()
                    ? AppUiStyle.minimalAction(activity, activity.getAppAccentColor(), false, activity.dp(6), activity.dp(1))
                    : new RippleDrawable(ColorStateList.valueOf(0x22ffffff), neutral, null));
            picker.setPadding(activity.dp(10), 0, activity.dp(10), 0);
            picker.setTextColor(activity.isMinimalUi() ? activity.getAppAccentColor() : 0xffd2dce8);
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

        int accent = activity.getAppAccentColor();
        GradientDrawable background = new GradientDrawable();
        background.setColor(activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : activity.isMaterialUi() ? AppUiStyle.CONTAINER : 0xff293440);
        background.setCornerRadius(activity.dp(activity.isMinimalUi() ? 6 : activity.isMaterialUi() ? 24 : 16));
        if (!activity.isMaterialUi()) background.setStroke(activity.dp(1), activity.isMinimalUi()
                ? AppUiStyle.minimalLine(activity) : accent);

        android.graphics.Rect frame = new android.graphics.Rect();
        anchor.getWindowVisibleDisplayFrame(frame);
        int availableHeight = frame.height() > 0 ? frame.height()
                : activity.getResources().getDisplayMetrics().heightPixels;
        int availableWidth = frame.width() > 0 ? frame.width()
                : activity.getResources().getDisplayMetrics().widthPixels;
        // All rows are visible without a ListView or ScrollView. On a short
        // window, reduce row height uniformly rather than introducing scrolling.
        int padding = Math.min(activity.dp(8), Math.max(1, availableHeight / 20));
        int rowHeight = Math.max(1, Math.min(activity.dp(activity.isMinimalUi() ? 44 : 40),
                (availableHeight - 2 * padding - activity.dp(8)) / styles.size()));
        int height = rowHeight * styles.size() + 2 * padding;
        int width = Math.min(activity.dp(220), Math.max(1, availableWidth - activity.dp(24)));

        LinearLayout menu = new LinearLayout(activity);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(activity.dp(5), padding, activity.dp(5), padding);
        PopupWindow popup = new PopupWindow(menu, width, height, true);
        popup.setBackgroundDrawable(background);
        popup.setOutsideTouchable(true);
        popup.setElevation(activity.dp(activity.isMinimalUi() ? 0 : 8));
        popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
        for (int style : styles) {
            LinearLayout item = new LinearLayout(activity);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(activity.dp(10), 0, activity.dp(10), 0);
            GradientDrawable highlight = new GradientDrawable();
            highlight.setColor(Color.WHITE);
            highlight.setCornerRadius(activity.dp(10));
            item.setBackground(activity.isMinimalUi()
                    ? AppUiStyle.minimalChoice(activity, accent, style == selected, activity.dp(6), activity.dp(1))
                    : new RippleDrawable(
                            ColorStateList.valueOf((accent & 0x00ffffff) | 0x33000000),
                            activity.isMaterialUi() && style == selected
                                    ? AppUiStyle.solid(AppUiStyle.accentContainer(accent), activity.dp(10)) : null,
                            highlight));
            String name = CustomOverlayStore.styleName(activity.getPrefs(), style);
            TextView title = activity.text(name, 13, activity.isMinimalUi() && style == selected, Color.WHITE);
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            item.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView check = activity.text(style == selected ? "✓" : "", 14, true, accent);
            check.setGravity(Gravity.CENTER);
            item.addView(check, new LinearLayout.LayoutParams(activity.dp(22), -2));
            item.setContentDescription(name + (style == selected ? ", selected" : ""));
            item.setSelected(style == selected);
            item.setFocusable(true);
            item.setOnClickListener(view -> {
                popup.dismiss();
                onChange.accept(style);
            });
            menu.addView(item, new LinearLayout.LayoutParams(-1, rowHeight));
        }

        int[] position = new int[2];
        anchor.getLocationOnScreen(position);
        int gap = activity.dp(4);
        int above = position[1] - frame.top;
        int below = frame.bottom - position[1] - anchor.getHeight();
        if (below >= height + gap || above >= height + gap) {
            // Platform positions the dropdown above the anchor if needed.
            popup.showAsDropDown(anchor, 0, gap, Gravity.END);
        } else {
            // No room on either side of the anchor: center the complete menu
            // instead of clipping options or turning them into a scrolling list.
            popup.showAtLocation(anchor, Gravity.CENTER, 0, 0);
        }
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
