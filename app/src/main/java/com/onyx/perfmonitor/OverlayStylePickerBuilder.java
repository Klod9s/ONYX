package com.onyx.perfmonitor;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;
import java.util.function.IntConsumer;

/** Single dropdown for both built-in styles and the five named custom slots. */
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
        final int[] selected = {saved == 1 || CustomOverlayLayout.isCustom(saved) ? saved : 0};
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = activity.text("Overlay Style", 13, false, Color.WHITE);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView picker = activity.text("", 13, true, activity.getAppAccentColor());
        picker.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        picker.setSingleLine(true);
        picker.setEllipsize(android.text.TextUtils.TruncateAt.END);
        picker.setMaxWidth(activity.dp(180));
        picker.setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8));
        picker.setMinHeight(activity.dp(40));
        picker.setCompoundDrawablePadding(activity.dp(6));
        picker.setFocusable(true);
        row.addView(picker, new LinearLayout.LayoutParams(-2, -2));

        Runnable refresh = () -> {
            int style = global ? activity.getPrefs().getInt("overlay_style", 0) : selected[0];
            selected[0] = style == 1 || CustomOverlayLayout.isCustom(style) ? style : 0;
            picker.setText(CustomOverlayStore.styleName(activity.getPrefs(), selected[0]));
            picker.setContentDescription("Overlay Style: " + picker.getText());
            picker.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_overlay_dropdown, 0);
            picker.setCompoundDrawableTintList(ColorStateList.valueOf(0xff919eaf));
            GradientDrawable neutral = new GradientDrawable();
            neutral.setColor(0xff293440);
            neutral.setCornerRadius(activity.dp(16));
            neutral.setStroke(activity.dp(1), activity.getAppAccentColor());
            picker.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff), neutral, null));
            picker.setTextColor(0xffd2dce8);
            boolean custom = CustomOverlayLayout.isCustom(selected[0]);
            if (global && activity.settingsContentBuilder != null) {
                activity.settingsContentBuilder.refreshHardwareProfileUi();
            } else {
                // Initial global construction and the per-app editor use the same dimmed state.
                for (int i = 0; i < card.getChildCount(); i++) {
                    View child = card.getChildAt(i);
                    if (child instanceof android.widget.CheckBox) {
                        child.setEnabled(!custom);
                        child.setAlpha(custom ? 0.45f : 1f);
                    }
                }
            }
        };

        picker.setOnClickListener(anchor -> {
            PopupMenu menu = new PopupMenu(new ContextThemeWrapper(activity,
                    android.R.style.Theme_DeviceDefault), picker, Gravity.END);
            for (int style = 0; style < CustomOverlayLayout.FIRST_STYLE + CustomOverlayLayout.SLOT_COUNT; style++) {
                menu.getMenu().add(1, style, style,
                        CustomOverlayStore.styleName(activity.getPrefs(), style))
                        .setCheckable(true).setChecked(style == selected[0]);
            }
            menu.getMenu().setGroupCheckable(1, true, true);
            menu.setOnMenuItemClickListener(item -> {
                selected[0] = item.getItemId();
                onChange.accept(selected[0]);
                refresh.run();
                return true;
            });
            menu.show();
        });
        activity.add(card, row, 0, 8);
        if (global) {
            activity.appAccentRefreshers.add(refresh);
            TextView editor = activity.text("Open Overlay Builder", 13, true, activity.getAppAccentColor());
            editor.setGravity(Gravity.CENTER);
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

    private void accentSurface(TextView view) {
        int accent = activity.getAppAccentColor();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor((accent & 0x00ffffff) | 0x14000000);
        bg.setCornerRadius(activity.dp(12));
        bg.setStroke(activity.dp(1), accent);
        view.setBackground(new RippleDrawable(
                ColorStateList.valueOf((accent & 0x00ffffff) | 0x28000000), bg, null));
        view.setTextColor(accent);
    }
}
