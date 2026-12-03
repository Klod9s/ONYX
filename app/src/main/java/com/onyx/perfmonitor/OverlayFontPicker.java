package com.onyx.perfmonitor;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.function.Consumer;

/** Reuses the overlay style selector's surface and the builder's choice dialog. */
final class OverlayFontPicker {
    static void add(MainActivity activity, LinearLayout parent, String initial, Consumer<String> onChange) {
        String[] selected = {initial};
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(activity.text("Overlay Font", 13, false, Color.WHITE),
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView button = activity.text("", 13, true, 0xffd2dce8);
        button.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        button.setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8));
        button.setMinHeight(activity.dp(40));
        button.setFocusable(true);
        button.setCompoundDrawablePadding(activity.dp(6));
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_overlay_dropdown, 0);
        button.setCompoundDrawableTintList(ColorStateList.valueOf(0xff919eaf));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xff19212d);
        bg.setCornerRadius(activity.dp(12));
        bg.setStroke(activity.dp(1), 0xff374658);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff), bg, null));
        Runnable refresh = () -> {
            button.setText(OverlayFonts.label(selected[0]));
            button.setContentDescription("Overlay Font: " + button.getText());
        };
        Consumer<String> choose = id -> {
            selected[0] = id;
            onChange.accept(id);
            refresh.run();
        };
        button.setOnClickListener(v -> {
            ArrayList<BuilderDetailDialog.Item> items = new ArrayList<>();
            for (int i = 0; i < OverlayFonts.IDS.length; i++)
                items.add(new BuilderDetailDialog.Item(i, "", "All", OverlayFonts.LABELS[i],
                        selected[0].equals(OverlayFonts.IDS[i]) ? "Selected" : "", "123 FPS",
                        R.drawable.ic_builder_frequency, activity.getAppAccentColor(), false,
                        android.graphics.Typeface.create(OverlayFonts.resolve(activity, OverlayFonts.IDS[i]),
                                android.graphics.Typeface.BOLD)));
            items.add(new BuilderDetailDialog.Item(OverlayFonts.IDS.length, "", "All", "Import custom font",
                    "Choose a TTF or OTF file (up to 4 MB)", "", R.drawable.ic_builder_frequency,
                    activity.getAppAccentColor(), false));
            BuilderDetailDialog.choose(activity, "Overlay Font", items, false, which -> {
                if (which == OverlayFonts.IDS.length) activity.pickOverlayFont(choose);
                else choose.accept(OverlayFonts.IDS[which]);
            });
        });
        row.addView(button, new LinearLayout.LayoutParams(-2, -2));
        activity.add(parent, row, 0, 8);
        refresh.run();
    }
}
