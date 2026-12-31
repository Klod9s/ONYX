package com.onyx.perfmonitor;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.TextView;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;

/** Shared anchored selectors for overlay style and polling settings. */
final class SettingsDropdown {
    private SettingsDropdown() {}

    static TextView picker(MainActivity activity) {
        TextView picker = activity.text("", 13, true, activity.getAppAccentColor());
        picker.setGravity(Gravity.CENTER);
        picker.setSingleLine(true);
        picker.setEllipsize(android.text.TextUtils.TruncateAt.END);
        picker.setMinHeight(activity.dp(40));
        picker.setCompoundDrawablePadding(activity.dp(6));
        picker.setFocusable(true);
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
        return picker;
    }

    static void show(MainActivity activity, TextView anchor, String[] labels,
                     IntPredicate selected, boolean multiple, IntConsumer onChoice) {
        int accent = activity.getAppAccentColor();
        GradientDrawable background = new GradientDrawable();
        background.setColor(activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : activity.isMaterialUi() ? AppUiStyle.CONTAINER : 0xff293440);
        background.setCornerRadius(activity.dp(activity.isMinimalUi() ? 6 : activity.isMaterialUi() ? 24 : 16));
        if (!multiple && !activity.isMaterialUi()) background.setStroke(activity.dp(1), activity.isMinimalUi()
                ? AppUiStyle.minimalLine(activity) : accent);

        android.graphics.Rect frame = new android.graphics.Rect();
        anchor.getWindowVisibleDisplayFrame(frame);
        int availableWidth = frame.width() > 0 ? frame.width()
                : activity.getResources().getDisplayMetrics().widthPixels;
        int padding = activity.dp(8);
        int height = android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
        int width = Math.min(activity.dp(220), Math.max(1, availableWidth - activity.dp(24)));

        LinearLayout menu = new LinearLayout(activity);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(activity.dp(5), padding, activity.dp(5), padding);
        PopupWindow popup = new PopupWindow(menu, width, height, true);
        popup.setBackgroundDrawable(background);
        popup.setOutsideTouchable(true);
        popup.setElevation(activity.dp(activity.isMinimalUi() ? 0 : 8));
        popup.setInputMethodMode(PopupWindow.INPUT_METHOD_NOT_NEEDED);
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            String name = labels[i];
            LinearLayout item = new LinearLayout(activity);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setMinimumHeight(activity.dp(44));
            item.setPadding(activity.dp(10), activity.dp(6), activity.dp(10), activity.dp(6));
            TextView title = activity.text(name, 13, false, Color.WHITE);
            if (!multiple) {
                title.setSingleLine(true);
                title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            }
            item.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView check = activity.text("", 14, true, multiple ? title.getCurrentTextColor() : accent);
            check.setGravity(Gravity.CENTER);
            item.addView(check, new LinearLayout.LayoutParams(activity.dp(22), -2));
            Runnable refresh = () -> {
                boolean checked = selected.test(index);
                if (!multiple && activity.isMinimalUi())
                    title.setTypeface(android.graphics.Typeface.DEFAULT, checked
                            ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
                item.setBackground(multiple
                        ? new RippleDrawable(ColorStateList.valueOf(0x22808080), null,
                                AppUiStyle.solid(Color.WHITE, activity.dp(6)))
                        : activity.isMinimalUi()
                        ? AppUiStyle.minimalChoice(activity, accent, checked, activity.dp(6), activity.dp(1))
                        : new RippleDrawable(
                                ColorStateList.valueOf((accent & 0x00ffffff) | 0x33000000),
                                activity.isMaterialUi() && checked
                                        ? AppUiStyle.solid(AppUiStyle.accentContainer(accent), activity.dp(10)) : null,
                                AppUiStyle.solid(Color.WHITE, activity.dp(10))));
                check.setText(checked ? "✓" : "");
                item.setContentDescription(name + (checked ? ", selected" : ""));
                item.setSelected(checked);
            };
            refresh.run();
            item.setFocusable(true);
            item.setOnClickListener(view -> {
                if (!multiple) popup.dismiss();
                onChoice.accept(index);
                if (multiple) refresh.run();
            });
            menu.addView(item, new LinearLayout.LayoutParams(-1, -2));
        }
        WindowLayout.showMenu(popup, anchor, activity.dp(4));
    }
}
