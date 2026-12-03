package com.onyx.perfmonitor;

import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Layout gallery with copy-to-slot workflow. Copying never alters the source. */
final class CustomOverlayChooser {
    private final MainActivity activity;
    private final Runnable saved;
    private AlertDialog dialog;
    private static final int MUTED = 0xff919eaf;

    CustomOverlayChooser(MainActivity activity, Runnable saved) {
        this.activity = activity;
        this.saved = saved;
    }

    void show() {
        CustomOverlayStore.preserveReferencedLayouts(activity, activity.getPrefs());
        LinearLayout list = column();
        list.setPadding(dp(12), dp(6), dp(12), dp(6));
        list.addView(activity.text("BUILT-IN STYLES", 11, true, MUTED));
        for (int style = 0; style < 2; style++) addCard(list, style);
        java.util.List<Integer> layouts = CustomOverlayStore.savedStyles(activity.getPrefs());
        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(activity.text("YOUR LAYOUTS  ·  " + layouts.size() + "/"
                + CustomOverlayLayout.SLOT_COUNT, 11, true, MUTED),
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView addLayout = action("+ Add layout", activity.getAppAccentColor());
        header.addView(addLayout, new LinearLayout.LayoutParams(-2, dp(36)));
        boolean available = CustomOverlayStore.firstFreeStyle(activity.getPrefs()) >= 0;
        addLayout.setEnabled(available);
        addLayout.setAlpha(available ? 1f : .45f);
        addLayout.setOnClickListener(view -> {
            int slot = CustomOverlayStore.firstFreeStyle(activity.getPrefs());
            if (slot >= 0) {
                CustomOverlayLayout model = new CustomOverlayLayout(slot - CustomOverlayLayout.FIRST_STYLE);
                CustomOverlayStore.applyInitialAppearance(activity.getPrefs(), model);
                open(slot, model);
            }
        });
        list.addView(header);
        if (layouts.isEmpty()) {
            TextView empty = activity.text("No custom layouts yet", 12, false, MUTED);
            empty.setPadding(0, dp(10), 0, dp(10));
            list.addView(empty);
        }
        for (int style : layouts) addCard(list, style);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(list);
        dialog = activity.darkDialogBuilder().setTitle("Choose layout")
                .setView(scroll).setNegativeButton("Close", null).create();
        new DialogStyleManager(activity).show(dialog, false);
    }

    private CustomOverlayLayout layout(int style) {
        if (CustomOverlayLayout.isCustom(style)) return CustomOverlayStore.load(activity.getPrefs(), style);
        // The built-in picker uses the global switches even when a custom style is active.
        int mask = 0;
        String[] keys = {"show_fps", "show_temperature", "show_frame_time_graph", "show_cpu",
                "show_gpu", "show_ram", "show_cpu_freq", "show_gpu_freq"};
        int[] bits = {MetricMask.FPS, MetricMask.BATTERY_TEMP, MetricMask.FRAME_PACING,
                MetricMask.CPU_USAGE, MetricMask.GPU_USAGE, MetricMask.RAM,
                MetricMask.CPU_FREQUENCY, MetricMask.GPU_FREQUENCY};
        for (int i = 0; i < keys.length; i++) if (activity.getPrefs().getBoolean(keys[i], true)) mask |= bits[i];
        String mode = activity.monitoringEngine == null ? "ANDROID" : activity.monitoringEngine.getMonitoringMode();
        HardwarePathProfileManager hardware = HardwarePathProfileManager.get(activity);
        String[] metricKeys = {
                HardwarePathProfile.CPU_USAGE,
                HardwarePathProfile.GPU_LOAD,
                HardwarePathProfile.CPU_FREQUENCY,
                HardwarePathProfile.GPU_FREQUENCY
        };
        int[] metricBits = {MetricMask.CPU_USAGE, MetricMask.GPU_USAGE,
                MetricMask.CPU_FREQUENCY, MetricMask.GPU_FREQUENCY};
        for (int i = 0; i < metricKeys.length; i++) {
            if (hardware.support(mode, metricKeys[i]) == HardwarePathProfile.Support.UNSUPPORTED)
                mask &= ~metricBits[i];
        }
        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        CustomOverlayLayout model = CustomOverlayPresets.create(style, mask, (value, size) -> {
            paint.setTextSize(size);
            return (int) Math.ceil(paint.measureText(value));
        });
        CustomOverlayStore.applyInitialAppearance(activity.getPrefs(), model);
        return model;
    }

    private void addCard(LinearLayout list, int style) {
        boolean custom = CustomOverlayLayout.isCustom(style);
        CustomOverlayLayout model = layout(style);
        LinearLayout card = column();
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        card.setBackground(surface(0xff17212c, 0xff374658, 12));
        LinearLayout line = new LinearLayout(activity);
        line.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout names = column();
        names.addView(activity.text(model.name, 14, true, Color.WHITE));
        names.addView(activity.text(custom ? "Saved layout"
                : "Built-in · Duplicate to edit", 11, false, MUTED));
        line.addView(names, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView duplicate = action("Duplicate", MUTED);
        line.addView(duplicate, new LinearLayout.LayoutParams(-2, dp(36)));
        duplicate.setContentDescription("Duplicate " + model.name);
        duplicate.setOnClickListener(view -> duplicate(style, model));
        if (custom) {
            TextView edit = action("Edit", activity.getAppAccentColor());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(36));
            lp.leftMargin = dp(5);
            line.addView(edit, lp);
            edit.setOnClickListener(view -> open(style, null));
            TextView delete = action("×", 0xffed8888);
            delete.setContentDescription("Delete " + model.name);
            LinearLayout.LayoutParams deleteLp = new LinearLayout.LayoutParams(dp(32), dp(36));
            deleteLp.leftMargin = dp(5);
            line.addView(delete, deleteLp);
            delete.setOnClickListener(view -> confirmDelete(style, model.name));
        }
        card.addView(line);
        CustomOverlayView preview = new CustomOverlayView(activity);
        preview.setBackground(surface(0xff0d121a, 0, 8));
        preview.configure(model, model.accentColor, model.textColor, model.backgroundColor());
        preview.edit(false, false, -1, null);
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(-1, dp(65));
        previewLp.topMargin = dp(6);
        card.addView(preview, previewLp);
        if (custom) preview.setOnClickListener(view -> open(style, null));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6); lp.bottomMargin = dp(6);
        list.addView(card, lp);
    }

    private void confirmDelete(int style, String name) {
        new DialogStyleManager(activity).show(activity.darkDialogBuilder()
                .setTitle("Delete " + name + "?")
                .setMessage("Any global or per-app assignment using this layout will switch to Classic. Other settings are preserved.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (d, w) -> {
                    CustomOverlayStore.delete(activity, activity.getPrefs(), style);
                    if (saved != null) saved.run();
                    dialog.dismiss();
                    show();
                }), true);
    }

    private void duplicate(int sourceStyle, CustomOverlayLayout source) {
        int free = CustomOverlayStore.firstFreeStyle(activity.getPrefs());
        if (free >= 0) {
            open(free, duplicateDraft(source));
            return;
        }
        // Keep the existing overwrite workflow at the five-layout limit.
        java.util.ArrayList<Integer> ids = new java.util.ArrayList<>();
        java.util.ArrayList<String> names = new java.util.ArrayList<>();
        for (int style : CustomOverlayStore.savedStyles(activity.getPrefs())) {
            if (style == sourceStyle) continue;
            ids.add(style);
            names.add(CustomOverlayStore.styleName(activity.getPrefs(), style));
        }
        new DialogStyleManager(activity).show(activity.darkDialogBuilder()
                .setTitle("Replace a layout")
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    int target = ids.get(which);
                    new DialogStyleManager(activity).show(activity.darkDialogBuilder()
                            .setTitle("Replace saved layout?")
                            .setMessage("All five layout slots are in use. The destination layout (including apps using it) changes only when you press Save. The source stays unchanged.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Continue", (a, w) -> open(target, duplicateDraft(source))), true);
                }).setNegativeButton("Cancel", null), false);
    }

    private CustomOverlayLayout duplicateDraft(CustomOverlayLayout source) {
        CustomOverlayLayout draft = source.copy();
        draft.name = CustomOverlayLayout.clean(source.name, 35) + " copy";
        return draft;
    }

    private void open(int style, CustomOverlayLayout model) {
        dialog.dismiss();
        CustomOverlayEditor.open(activity, style, model, saved);
    }

    private TextView action(String title, int color) {
        TextView button = activity.text(title, 12, true, color);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(8), 0, dp(8), 0);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff),
                surface(0xff17212c, 0xff465464, 8), null));
        button.setFocusable(true);
        return button;
    }

    private GradientDrawable surface(int fill, int border, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(fill);
        bg.setCornerRadius(dp(radius));
        if (border != 0) bg.setStroke(dp(1), border);
        return bg;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(activity);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private int dp(int value) { return activity.dp(value); }
}
