package com.onyx.perfmonitor;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.ScrollView;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import java.io.InputStream;
import java.io.OutputStream;

/** Settings-only backup actions. File processing is kept off the UI thread. */
final class AppBackupSettings {
    private final MainActivity a;
    private AppBackupSettings(MainActivity a) { this.a = a; }

    static LinearLayout build(MainActivity a) {
        AppBackupSettings ui = new AppBackupSettings(a);
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(a.dp(16), a.dp(12), a.dp(16), a.dp(12));
        card.setBackground(a.cardBg(16));
        AppAppearanceSettingsBuilder appearance = new AppAppearanceSettingsBuilder(a);
        LinearLayout exportPanel = appearance.panel();
        a.add(exportPanel, appearance.sectionHeading("Export configuration", R.drawable.ic_backup_export), 0, 6);
        ui.addAction(exportPanel, "Save preferences, layouts, profiles and optional sessions",
                R.drawable.ic_backup_export, "Export Backup", ui::chooseExport);
        a.add(card, exportPanel, 0, 10);
        LinearLayout importPanel = appearance.panel();
        a.add(importPanel, appearance.sectionHeading("Restore configuration", R.drawable.ic_backup_import), 0, 6);
        ui.addAction(importPanel, "Preview and restore an ONYX backup",
                R.drawable.ic_backup_import, "Import Backup", ui::chooseImport);
        a.add(card, importPanel, 0, 0);
        return card;
    }

    private void addAction(LinearLayout card, String description, int icon, String title, Runnable action) {
        TextView note = a.text(description, 12, false, mutedColor());
        a.add(card, note, 0, 6);
        SettingsContentBuilder.ActionButton button = new SettingsContentBuilder.ActionButton(a, icon, title);
        button.setOnClickListener(v -> action.run());
        a.add(card, button, 0, 0);
    }

    private boolean idle() {
        if (a.running || a.isOverlaySession() || OverlaySessionRecorder.isRecordingInProcess()
                || a.getSharedPreferences("session_state", Context.MODE_PRIVATE).getBoolean("recording", false)
                || a.isOverlayEnabled()) {
            toast("Stop recording and turn off the overlay before using backups.");
            return false;
        }
        return true;
    }

    private void chooseExport() {
        if (!idle()) return;
        boolean[] checked = AppBackup.defaultSelection();
        BackupDialog panel = new BackupDialog("EXPORT BACKUP", "Export");
        for (int i = 0; i < AppBackup.LABELS.length; i++) {
            final int index = i;
            CheckBox box = new CheckBox(a);
            box.setText(AppBackup.LABELS[i]);
            box.setTextSize(14);
            box.setTextColor(AppUiStyle.foreground(a));
            box.setButtonTintList(new ColorStateList(
                    new int[][]{{android.R.attr.state_checked}, {}},
                    new int[]{a.getAppAccentColor(), mutedColor()}));
            box.setGravity(Gravity.CENTER_VERTICAL);
            box.setMinHeight(a.dp(40));
            box.setPadding(0, a.dp(5), 0, a.dp(5));
            box.setChecked(checked[i]);
            box.setOnCheckedChangeListener((view, on) -> checked[index] = on);
            panel.body.addView(box, new LinearLayout.LayoutParams(-1, -2));
            if (i + 1 < AppBackup.LABELS.length) addDivider(panel.body);
        }
        AlertDialog dialog = panel.dialog;
        panel.positive.setOnClickListener(v -> {
            boolean[] selected = AppBackup.dependencies(checked);
            boolean any = false; for (boolean b : selected) any |= b;
            if (!any) { toast("Select at least one category."); return; }
            dialog.dismiss();
            Runnable next = () -> export(selected);
            if ((!checked[1] || !checked[2]) && (checked[0] || checked[3])) {
                a.showDarkDialog(a.darkDialogBuilder().setTitle("Include dependencies")
                        .setMessage("Appearance and profiles reference layouts and fonts. Both will be included so they can be restored correctly.")
                        .setNegativeButton("Cancel", null).setPositiveButton("Continue", (d,w) -> next.run()), false);
            } else next.run();
        });
        panel.show();
    }

    private void export(boolean[] selected) {
        if (!idle()) return;
        String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
        a.pickOverlayLayout(true, "ONYX_Backup_" + stamp + ".onyxbackup", uri -> {
            if (!idle()) return;
            // Snapshot exclusions on the UI thread; enumerate every saved file on the worker.
            java.util.Set<String> pending = a.backupPendingDeletes();
            AlertDialog progress = progress("Exporting backup…");
            a.executeFileTask(() -> {
                String message;
                try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) {
                    if (out == null) throw new java.io.IOException("Cannot open output");
                    CustomOverlayStore.preserveReferencedLayouts(a, a.getPrefs());
                    java.util.List<String> sessions = selected[5]
                            ? SessionFileManager.listVisibleSessionNames(a.getFilesDir(), pending)
                            : java.util.Collections.emptyList();
                    AppBackup.export(a, out, selected, sessions);
                    message = "Backup exported";
                } catch (Exception e) { message = "Export failed. Check available storage and backup size."; }
                String result = message;
                a.runOnUiThread(() -> finish(progress, result));
            });
        });
    }

    private void chooseImport() {
        if (!idle()) return;
        a.pickOverlayLayout(false, null, uri -> {
            if (!idle()) return;
            AlertDialog progress = progress("Checking backup…");
            a.executeFileTask(() -> {
                AppBackup.Staged staged = null;
                try (InputStream input = a.getContentResolver().openInputStream(uri)) {
                    if (input != null) staged = AppBackup.read(a, input);
                } catch (Exception ignored) {}
                AppBackup.Staged result = staged;
                a.runOnUiThread(() -> {
                    if (!alive()) { if (result != null) result.close(); return; }
                    progress.dismiss();
                    if (result == null) toast("Invalid, unsupported or oversized ONYX backup.");
                    else confirm(result);
                });
            });
        });
    }

    private void confirm(AppBackup.Staged staged) {
        BackupDialog panel = new BackupDialog("RESTORE BACKUP?", "Restore");
        boolean[] selected = new boolean[AppBackup.KEYS.length];
        try {
            for (int i = 0; i < AppBackup.KEYS.length; i++) {
                String key = AppBackup.KEYS[i];
                if (!staged.manifest.has(key)) continue;
                String label = AppBackup.LABELS[i];
                selected[i] = true;
                if (i == AppBackup.EXPERIMENTAL || i == AppBackup.UPDATES) {
                    final int index = i;
                    CheckBox box = new CheckBox(a);
                    box.setText(label);
                    box.setTextSize(14);
                    box.setTextColor(AppUiStyle.foreground(a));
                    box.setButtonTintList(new ColorStateList(
                            new int[][]{{android.R.attr.state_checked}, {}},
                            new int[]{a.getAppAccentColor(), mutedColor()}));
                    box.setGravity(Gravity.CENTER_VERTICAL);
                    box.setMinHeight(a.dp(40));
                    box.setChecked(true);
                    box.setOnCheckedChangeListener((view, on) -> selected[index] = on);
                    panel.body.addView(box, new LinearLayout.LayoutParams(-1, -2));
                    addDivider(panel.body);
                    continue;
                }
                TextView row = a.text(label, 14, false, AppUiStyle.foreground(a));
                if (i == 1 || i == 2 || i == 3 || i == 5) {
                    String count = " (" + staged.manifest.getJSONObject(key).length() + ")";
                    SpannableString value = new SpannableString(label + count);
                    value.setSpan(new ForegroundColorSpan(a.getAppAccentColor()), label.length(),
                            value.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    row.setText(value);
                }
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setMinHeight(a.dp(36));
                row.setPadding(0, a.dp(7), 0, a.dp(7));
                panel.body.addView(row, new LinearLayout.LayoutParams(-1, -2));
                addDivider(panel.body);
            }
            TextView note = a.text("Uncheck monitoring compatibility or update preferences to keep your current settings. "
                    + "Included preferences, layouts and profiles replace their current categories. "
                    + "Existing profiles using replaced layout slots may change. Fonts and sessions are merged; "
                    + "existing session files are not overwritten. ONYX will refresh after restoring.",
                    12, false, mutedColor());
            note.setPadding(0, a.dp(12), 0, a.dp(2));
            panel.body.addView(note, new LinearLayout.LayoutParams(-1, -2));
        } catch (Exception e) {
            staged.close();
            toast("Invalid backup");
            return;
        }
        AlertDialog dialog = panel.dialog;
        final boolean[] restoring = {false};
        dialog.setOnDismissListener(d -> { if (!restoring[0]) staged.close(); });
        panel.positive.setOnClickListener(v -> {
            if (!idle()) { dialog.dismiss(); return; }
            boolean any = false;
            for (boolean item : selected) any |= item;
            if (!any) { toast("Select at least one category."); return; }
            final boolean experimental = selected[AppBackup.EXPERIMENTAL], updates = selected[AppBackup.UPDATES];
            restoring[0] = true; dialog.dismiss();
            AlertDialog progress = progress("Restoring backup…");
            a.executeFileTask(() -> {
                String message;
                try { int sessions = AppBackup.restore(a, staged, experimental, updates); message = "Backup restored · " + sessions + " sessions added"; }
                catch (Exception e) { message = "Restore interrupted. Some items may have been restored."; }
                finally { staged.close(); }
                String result = message;
                a.runOnUiThread(() -> {
                    if (!alive()) return;
                    finish(progress, result);
                    // Recreate even after an interrupted restore so controls reflect persisted settings.
                    a.recreate();
                });
            });
        });
        panel.show();
    }

    private int mutedColor() {
        return a.isMinimalUi() ? AppUiStyle.minimalMuted(a)
                : a.isMaterialUi() ? AppUiStyle.MUTED : 0xffa6b2c1;
    }

    private void addDivider(LinearLayout parent) {
        View divider = new View(a);
        divider.setBackgroundColor(a.isMinimalUi() ? AppUiStyle.minimalLine(a)
                : a.isMaterialUi() ? AppUiStyle.OUTLINE : 0xff2b3441);
        parent.addView(divider, new LinearLayout.LayoutParams(-1, Math.max(1, a.dp(1))));
    }

    /** Custom rows and equal-width outlined actions; scrolling keeps the footer accessible. */
    private final class BackupDialog {
        final LinearLayout body;
        final TextView positive;
        final AlertDialog dialog;

        BackupDialog(String title, String action) {
            LinearLayout shell = new LinearLayout(a);
            shell.setOrientation(LinearLayout.VERTICAL);
            shell.setPadding(a.dp(16), a.dp(18), a.dp(16), a.dp(14));

            int accent = a.getAppAccentColor();
            TextView heading = a.text(title, 15, true, accent);
            if (!a.isMinimalUi()) {
                heading.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_section_mark, 0, 0, 0);
                heading.setCompoundDrawablePadding(a.dp(8));
                heading.setCompoundDrawableTintList(ColorStateList.valueOf(accent));
            }
            a.add(shell, heading, 0, 12);

            ScrollView scroll = new ScrollView(a) {
                @Override protected void onMeasure(int widthSpec, int heightSpec) {
                    android.graphics.Rect visible = new android.graphics.Rect();
                    a.getWindow().getDecorView().getWindowVisibleDisplayFrame(visible);
                    int available = visible.height() > 0 ? visible.height()
                            : a.getResources().getDisplayMetrics().heightPixels;
                    int cap = Math.max(a.dp(64), available - a.dp(160));
                    int mode = View.MeasureSpec.getMode(heightSpec);
                    if (mode != View.MeasureSpec.UNSPECIFIED)
                        cap = Math.min(cap, View.MeasureSpec.getSize(heightSpec));
                    super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST));
                }
            };
            scroll.setFillViewport(false);
            body = new LinearLayout(a);
            body.setOrientation(LinearLayout.VERTICAL);
            scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
            a.add(shell, scroll, 0, 14);

            LinearLayout footer = new LinearLayout(a);
            footer.setGravity(Gravity.CENTER_VERTICAL);
            TextView cancel = dialogAction("Cancel", false);
            positive = dialogAction(action, true);
            footer.addView(cancel, new LinearLayout.LayoutParams(0, a.dp(40), 1f));
            LinearLayout.LayoutParams positiveLp = new LinearLayout.LayoutParams(0, a.dp(40), 1f);
            positiveLp.setMarginStart(a.dp(10));
            footer.addView(positive, positiveLp);
            shell.addView(footer, new LinearLayout.LayoutParams(-1, -2));

            dialog = a.darkDialogBuilder().setView(shell).create();
            cancel.setOnClickListener(v -> dialog.dismiss());
        }

        void show() { new DialogStyleManager(a).show(dialog, false); }
    }

    private TextView dialogAction(String title, boolean primary) {
        int accent = a.getAppAccentColor();
        int textColor = primary ? accent : mutedColor();
        TextView button = a.text(title, 14, true, textColor);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
        button.setFocusable(true);
        if (a.isMinimalUi()) {
            button.setTextColor(primary ? AppUiStyle.foreground(a) : AppUiStyle.minimalMuted(a));
            button.setBackground(AppUiStyle.minimalAction(a, AppUiStyle.foreground(a),
                    primary, a.dp(6), a.dp(1)));
            return button;
        }
        if (a.isMaterialUi()) {
            int radius = a.dp(24);
            button.setTextColor(primary ? Color.WHITE : AppUiStyle.MUTED);
            button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff),
                    primary ? AppUiStyle.solid(AppUiStyle.actionColor(accent), radius) : null,
                    AppUiStyle.solid(Color.WHITE, radius)));
            return button;
        }
        int stroke = primary ? accent : 0xff465464;
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xff202a38);
        background.setCornerRadius(a.dp(12));
        background.setStroke(a.dp(1), stroke);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadius(a.dp(12));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff), background, mask));
        return button;
    }

    private AlertDialog progress(String title) {
        AlertDialog dialog = a.darkDialogBuilder().setTitle(title)
                .setMessage("Keep ONYX open.").setCancelable(false).create();
        new DialogStyleManager(a).show(dialog, false);
        return dialog;
    }

    private boolean alive() { return !a.isFinishing() && !a.isDestroyed(); }
    private void finish(AlertDialog dialog, String message) {
        if (alive()) { dialog.dismiss(); toast(message); }
    }
    private void toast(String s) { Toast.makeText(a, s, Toast.LENGTH_LONG).show(); }
}
