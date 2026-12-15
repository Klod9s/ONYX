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
    private final int MUTED;

    private static final class PreviewEntry {
        final CustomOverlayView view;
        final CustomOverlayLayout model;
        boolean ready;
        PreviewEntry(CustomOverlayView view, CustomOverlayLayout model) {
            this.view = view;
            this.model = model;
        }
        void renderIfVisible(android.graphics.Rect visible) {
            if (ready || !view.isShown() || !view.getLocalVisibleRect(visible)) return;
            view.configure(model, model.accentColor, model.textColor, model.backgroundColor());
            view.edit(false, false, -1, null);
            ready = true;
        }
    }

    CustomOverlayChooser(MainActivity activity, Runnable saved) {
        this.activity = activity;
        this.saved = saved;
        MUTED = activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : activity.isMaterialUi() ? AppUiStyle.MUTED : 0xff919eaf;
    }

    void show() {
        CustomOverlayStore.preserveReferencedLayouts(activity, activity.getPrefs());
        LinearLayout list = column();
        list.setPadding(dp(12), dp(6), dp(12), dp(6));
        java.util.List<PreviewEntry> previews = new java.util.ArrayList<>();
        list.addView(activity.text("BUILT-IN STYLES", 11, true, MUTED));
        for (int style = 0; style < 2; style++) addCard(list, style, previews);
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
        TextView importLayout = action("Import layout", activity.getAppAccentColor());
        importLayout.setEnabled(available);
        importLayout.setAlpha(available ? 1f : .45f);
        importLayout.setOnClickListener(v -> importLayout());
        LinearLayout.LayoutParams importLp = new LinearLayout.LayoutParams(-1, dp(36));
        importLp.topMargin = dp(6);
        list.addView(importLayout, importLp);
        if (!available) {
            TextView full = activity.text("Free a layout slot to import another layout.", 11, false, MUTED);
            list.addView(full);
        }
        if (layouts.isEmpty()) {
            TextView empty = activity.text("No custom layouts yet", 12, false, MUTED);
            empty.setPadding(0, dp(10), 0, dp(10));
            list.addView(empty);
        }
        for (int style : layouts) addCard(list, style, previews);
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(list);
        dialog = activity.darkDialogBuilder().setTitle("Choose layout")
                .setView(scroll).setNegativeButton("Close", null).create();
        final AlertDialog gallery = dialog;
        final android.graphics.Rect visible = new android.graphics.Rect();
        Runnable renderVisible = () -> {
            if (!gallery.isShowing()) return;
            for (PreviewEntry entry : previews) entry.renderIfVisible(visible);
        };
        scroll.setOnScrollChangeListener((v, x, y, oldX, oldY) -> renderVisible.run());
        scroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> renderVisible.run());
        gallery.setOnDismissListener(d -> {
            scroll.removeCallbacks(renderVisible);
            scroll.setOnScrollChangeListener(null);
            for (PreviewEntry entry : previews) entry.view.releasePreviewResources();
            previews.clear();
        });
        new DialogStyleManager(activity).show(gallery, false);
        scroll.post(renderVisible);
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

    private void addCard(LinearLayout list, int style, java.util.List<PreviewEntry> previews) {
        boolean custom = CustomOverlayLayout.isCustom(style);
        CustomOverlayLayout model = layout(style);
        LinearLayout card = column();
        card.setPadding(dp(10), dp(8), dp(10), dp(8));
        card.setBackground(activity.isMinimalUi() ? AppUiStyle.minimalSurface(activity, dp(6), dp(1)) : activity.isMaterialUi() ? surface(AppUiStyle.SURFACE, 0, 20)
                : surface(0xff17212c, 0xff374658, 12));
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
        preview.setBackground(surface(activity.isMinimalUi() ? 0xff222222 : 0xff0d121a, 0, activity.isMinimalUi() ? 6 : 8));
        preview.setOverlayFont(OverlayFonts.resolve(activity,
                activity.getPrefs().getString(OverlayProfileStore.FONT, OverlayFonts.DEFAULT)));
        previews.add(new PreviewEntry(preview, model));
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(-1, dp(65));
        previewLp.topMargin = dp(6);
        card.addView(preview, previewLp);
        if (custom) {
            preview.setOnClickListener(view -> open(style, null));
            TextView export = action("Export layout", MUTED);
            LinearLayout.LayoutParams exportLp = new LinearLayout.LayoutParams(-1, dp(34));
            exportLp.topMargin = dp(6);
            card.addView(export, exportLp);
            export.setOnClickListener(v -> exportLayout(model));
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(6); lp.bottomMargin = dp(6);
        list.addView(card, lp);
    }

    private void exportLayout(CustomOverlayLayout model) {
        String font = activity.getPrefs().getString(OverlayProfileStore.FONT, OverlayFonts.DEFAULT);
        if (!OverlayFonts.isCustom(font)) {
            writeLayout(model, font, false);
            return;
        }
        new DialogStyleManager(activity).show(activity.darkDialogBuilder()
                .setTitle("Include custom font?")
                .setMessage("Include the currently selected font only if its license allows redistribution. Otherwise export the layout without the font.")
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Without font", (d, w) -> writeLayout(model, OverlayFonts.DEFAULT, false))
                .setPositiveButton("Include font", (d, w) -> writeLayout(model, font, true)), false);
    }

    private void writeLayout(CustomOverlayLayout model, String font, boolean includeFont) {
        CustomOverlayLayout snapshot = model.copy();
        String filename = model.name.replaceAll("[^a-zA-Z0-9._ -]", "_").trim();
        if (filename.isEmpty()) filename = "overlay";
        activity.pickOverlayLayout(true, filename + ".onyx", uri -> activity.executeFileTask(() -> {
            String message;
            try {
                byte[] archive = CustomOverlayArchive.exportLayout(activity, snapshot, font, includeFont);
                try (java.io.OutputStream output = activity.getContentResolver().openOutputStream(uri, "wt")) {
                    if (output == null) throw new java.io.IOException("Cannot open output");
                    output.write(archive);
                }
                message = "Layout exported";
            } catch (Exception e) { message = "Could not export layout"; }
            String result = message;
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed())
                    android.widget.Toast.makeText(activity, result, android.widget.Toast.LENGTH_SHORT).show();
            });
        }));
    }

    private void importLayout() {
        activity.pickOverlayLayout(false, null, uri -> activity.executeFileTask(() -> {
            CustomOverlayArchive.Imported imported = null;
            try (java.io.InputStream input = activity.getContentResolver().openInputStream(uri)) {
                if (input != null) imported = CustomOverlayArchive.read(activity, input);
            } catch (Exception ignored) {}
            CustomOverlayArchive.Imported result = imported;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (result == null) {
                    android.widget.Toast.makeText(activity, "Invalid or unsupported ONYX layout",
                            android.widget.Toast.LENGTH_LONG).show();
                } else previewImport(result);
            });
        }));
    }

    private void previewImport(CustomOverlayArchive.Imported imported) {
        LinearLayout content = column();
        content.setPadding(dp(16), dp(8), dp(16), dp(8));
        CustomOverlayLayout model = imported.layout;
        CustomOverlayView preview = new CustomOverlayView(activity);
        preview.setBackground(surface(activity.isMinimalUi() ? 0xff222222 : 0xff0d121a, 0, activity.isMinimalUi() ? 6 : 8));
        preview.setOverlayFont(imported.previewFont);
        preview.configure(model, model.accentColor, model.textColor, model.backgroundColor());
        preview.edit(false, false, -1, null);
        content.addView(preview, new LinearLayout.LayoutParams(-1, dp(140)));
        TextView details = activity.text(model.width + " × " + model.height + " dp"
                + "\nFont: " + imported.fontName
                + "\nThe layout is saved to a free slot. Select the font separately in Overlay Font.",
                12, false, MUTED);
        details.setPadding(0, dp(8), 0, 0);
        content.addView(details);
        AlertDialog importDialog = activity.darkDialogBuilder()
                .setTitle("Import " + model.name + "?").setView(WindowLayout.scroll(content))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save layout", (d, w) -> saveImport(imported)).create();
        importDialog.setOnDismissListener(d -> preview.releasePreviewResources());
        new DialogStyleManager(activity).show(importDialog, false);
    }

    private void saveImport(CustomOverlayArchive.Imported imported) {
        if (CustomOverlayStore.firstFreeStyle(activity.getPrefs()) < 0) {
            android.widget.Toast.makeText(activity, "No free layout slot", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        activity.executeFileTask(() -> {
            boolean success;
            try { CustomOverlayArchive.installFont(activity, imported); success = true; }
            catch (Exception e) { success = false; }
            boolean ready = success;
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) return;
                int free = ready ? CustomOverlayStore.saveNew(activity.getPrefs(), imported.layout) : -1;
                if (!ready || free < 0) {
                    android.widget.Toast.makeText(activity, ready ? "No free layout slot" : "Could not import font",
                            android.widget.Toast.LENGTH_LONG).show();
                    return;
                }
                if (saved != null) saved.run();
                if (dialog != null && dialog.isShowing()) { dialog.dismiss(); show(); }
                android.widget.Toast.makeText(activity, "Layout imported", android.widget.Toast.LENGTH_SHORT).show();
            });
        });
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
        button.setBackground(activity.isMinimalUi() ? AppUiStyle.minimalAction(activity, activity.getAppAccentColor(), false, dp(6), dp(1)) : new RippleDrawable(ColorStateList.valueOf(0x22ffffff),
                activity.isMaterialUi() ? surface(color == activity.getAppAccentColor()
                        ? AppUiStyle.accentContainer(color) : AppUiStyle.CONTAINER, 0, 20)
                        : surface(0xff17212c, 0xff465464, 8), null));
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
