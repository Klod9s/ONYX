package com.onyx.perfmonitor;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import android.graphics.Typeface;
import android.widget.Toast;
import android.app.AlertDialog;
import java.util.function.Consumer;

/** Reuses the overlay style selector's surface and the builder's choice dialog. */
final class OverlayFontPicker {
    static void add(MainActivity activity, LinearLayout parent, String initial, Consumer<String> onChange) {
        add(activity, parent, initial, onChange, false);
    }

    static void add(MainActivity activity, LinearLayout parent, String initial, Consumer<String> onChange, boolean compact) {
        String[] selected = {OverlayFonts.pickerId(initial)};
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(compact ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = activity.text("Overlay Font", 13, false, Color.WHITE);
        if (!compact)
            OverlayStylePickerBuilder.settingIcon(activity, label, R.drawable.ic_builder_text);
        row.addView(label, compact ? new LinearLayout.LayoutParams(-1, -2)
                        : new LinearLayout.LayoutParams(0, -2, 1f));
        TextView button = activity.text("", 13, true, 0xffd2dce8);
        button.setGravity(Gravity.CENTER);
        button.setPadding(activity.dp(10), activity.dp(8), activity.dp(10), activity.dp(8));
        button.setMinHeight(activity.dp(40));
        button.setSingleLine(true);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        button.setFocusable(true);
        button.setCompoundDrawablePadding(activity.dp(6));
        button.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_overlay_dropdown, 0);
        button.setCompoundDrawableTintList(ColorStateList.valueOf(activity.isMinimalUi()
                ? AppUiStyle.minimalMuted(activity) : 0xff919eaf));
        if (activity.isMinimalUi()) button.setTextColor(AppUiStyle.foreground(activity));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : activity.isMaterialUi() ? AppUiStyle.CONTAINER : 0xff19212d);
        bg.setCornerRadius(activity.dp(activity.isMinimalUi() ? 6 : activity.isMaterialUi() ? 24 : 12));
        if (!activity.isMaterialUi()) bg.setStroke(activity.dp(1), activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : 0xff374658);
        button.setBackground(activity.isMinimalUi()
                ? AppUiStyle.minimalAction(activity, activity.getAppAccentColor(), false, activity.dp(6), activity.dp(1))
                : new RippleDrawable(ColorStateList.valueOf(0x22ffffff), bg, null));
        button.setPadding(activity.dp(10), 0, activity.dp(10), 0);
        Runnable refresh = () -> {
            button.setText(OverlayFonts.label(activity, selected[0]));
            button.setContentDescription("Overlay Font: " + button.getText());
        };
        Consumer<String> choose = id -> {
            selected[0] = id;
            onChange.accept(id);
            refresh.run();
        };
        button.setOnClickListener(v -> showLibrary(activity, selected, choose));
        LinearLayout.LayoutParams buttonLp = OverlayStylePickerBuilder.pickerLayoutParams(activity, button, compact);
        row.addView(button, buttonLp);
        activity.add(parent, row, 0, 8);
        refresh.run();
    }

    private static BuilderDetailDialog.Item fontItem(MainActivity activity, int index,
            String group, String id, String description) {
        return new BuilderDetailDialog.Item(index, group, "All", OverlayFonts.label(activity, id),
                description, "123 FPS", R.drawable.ic_builder_frequency, activity.getAppAccentColor(), false,
                Typeface.create(OverlayFonts.resolve(activity, id), Typeface.BOLD));
    }

    private static void showLibrary(MainActivity activity, String[] selected, Consumer<String> choose) {
        List<String> ids = new ArrayList<>(java.util.Arrays.asList(OverlayFonts.SELECTABLE_IDS));
        ids.addAll(OverlayFonts.imported(activity));
        ArrayList<BuilderDetailDialog.Item> items = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            items.add(fontItem(activity, i, i < OverlayFonts.SELECTABLE_IDS.length ? "Built-in fonts" : "Imported fonts",
                    id, id.equals(selected[0]) ? "Selected" : ""));
        }
        int importId = ids.size(), manageId = importId + 1;
        items.add(new BuilderDetailDialog.Item(importId, "Font library", "All", "Import custom font",
                "Choose a TTF or OTF file (up to 4 MB)", "", R.drawable.ic_builder_text,
                activity.getAppAccentColor(), false));
        if (ids.size() > OverlayFonts.SELECTABLE_IDS.length)
            items.add(new BuilderDetailDialog.Item(manageId, "Font library", "All", "Manage imported fonts",
                    "Delete unused fonts", "", R.drawable.ic_builder_text, activity.getAppAccentColor(), false));
        BuilderDetailDialog.choose(activity, "Overlay Font", items, false, which -> {
            if (which == importId) activity.pickOverlayFont(choose);
            else if (which == manageId) manage(activity, selected, choose);
            else choose.accept(ids.get(which));
        });
    }

    private static void manage(MainActivity activity, String[] selected, Consumer<String> choose) {
        List<String> ids = OverlayFonts.imported(activity);
        if (ids.isEmpty()) { showLibrary(activity, selected, choose); return; }
        ArrayList<BuilderDetailDialog.Item> items = new ArrayList<>();
        for (int i = 0; i < ids.size(); i++) {
            String id = ids.get(i);
            boolean used = id.equals(selected[0]) || OverlayFonts.inUse(activity, id);
            items.add(fontItem(activity, i, "", id, used ? "In use · protected" : "Tap to delete"));
        }
        BuilderDetailDialog.choose(activity, "Manage imported fonts", items, false, which -> {
            String id = ids.get(which);
            if (id.equals(selected[0]) || OverlayFonts.inUse(activity, id)) {
                Toast.makeText(activity, "This font is in use. Select another font first.", Toast.LENGTH_SHORT).show();
                manage(activity, selected, choose);
                return;
            }
            activity.showDarkDialog(activity.darkDialogBuilder()
                    .setTitle("Delete " + OverlayFonts.label(activity, id) + "?")
                    .setMessage("You can import this font again later.")
                    .setNegativeButton("Cancel", (dialog, button) -> manage(activity, selected, choose))
                    .setPositiveButton("Delete", (dialog, button) -> {
                        if (!OverlayFonts.delete(activity, id))
                            Toast.makeText(activity, "Could not delete font", Toast.LENGTH_SHORT).show();
                        manage(activity, selected, choose);
                    }), true);
        });
    }
}
