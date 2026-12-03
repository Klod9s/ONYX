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
        LinearLayout list = column();
        list.setPadding(dp(12), dp(6), dp(12), dp(6));
        list.addView(activity.text("BUILT-IN STYLES", 11, true, MUTED));
        for (int style = 0; style < 2; style++) addCard(list, style);
        list.addView(activity.text("YOUR LAYOUTS  ·  5 SLOTS", 11, true, MUTED));
        for (int style = CustomOverlayLayout.FIRST_STYLE;
                style < CustomOverlayLayout.FIRST_STYLE + CustomOverlayLayout.SLOT_COUNT; style++)
            addCard(list, style);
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
        return CustomOverlayPresets.create(style, mask, (value, size) -> {
            paint.setTextSize(size);
            return (int) Math.ceil(paint.measureText(value));
        });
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
        names.addView(activity.text(custom ? "Slot " + (style - CustomOverlayLayout.FIRST_STYLE + 1)
                + (CustomOverlayStore.isSaved(activity.getPrefs(), style) ? " · Saved layout" : " · Default layout")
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
        }
        card.addView(line);
        CustomOverlayView preview = new CustomOverlayView(activity);
        preview.setBackground(surface(0xff0d121a, 0, 8));
        preview.configure(model, activity.getPrefs().getInt("overlay_accent_color", 0xff45a8f5),
                activity.getPrefs().getInt("overlay_text_color", Color.WHITE),
                activity.getPrefs().getInt("overlay_background_color", 0xff141920));
        preview.edit(false, false, -1, null);
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(-1, dp(65));
        previewLp.topMargin = dp(6);
        card.addView(preview, previewLp);
        if (custom) preview.setOnClickListener(view -> open(style, null));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6); lp.bottomMargin = dp(6);
        list.addView(card, lp);
    }

    private void duplicate(int sourceStyle, CustomOverlayLayout source) {
        java.util.ArrayList<Integer> ids = new java.util.ArrayList<>();
        java.util.ArrayList<String> names = new java.util.ArrayList<>();
        for (boolean occupied : new boolean[]{false, true}) {
            for (int i = 0; i < CustomOverlayLayout.SLOT_COUNT; i++) {
                int style = CustomOverlayLayout.FIRST_STYLE + i;
                if (style == sourceStyle || CustomOverlayStore.isSaved(activity.getPrefs(), style) != occupied) continue;
                ids.add(style);
                names.add((i + 1) + ". " + CustomOverlayStore.styleName(activity.getPrefs(), style)
                        + (occupied ? " · Saved" : " · Default"));
            }
        }
        new DialogStyleManager(activity).show(activity.darkDialogBuilder()
                .setTitle("Duplicate into slot")
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    int target = ids.get(which);
                    Runnable copy = () -> {
                        CustomOverlayLayout draft = source.copy();
                        draft.name = CustomOverlayLayout.clean(source.name, 35) + " copy";
                        open(target, draft);
                    };
                    if (CustomOverlayStore.isSaved(activity.getPrefs(), target)
                            || activity.getPrefs().getInt("overlay_style", 0) == target) {
                        new DialogStyleManager(activity).show(activity.darkDialogBuilder()
                                .setTitle("Replace saved layout?")
                                .setMessage("The destination layout (including apps using that slot) changes only when you press Save. The source stays unchanged.")
                                .setNegativeButton("Cancel", null).setPositiveButton("Continue", (a, w) -> copy.run()), true);
                    } else copy.run();
                }).setNegativeButton("Cancel", null), false);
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
