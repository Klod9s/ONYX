package com.onyx.perfmonitor;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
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
        ui.addAction(card, "Save preferences, layouts, profiles and optional sessions",
                R.drawable.ic_backup_export, "Export Backup", ui::chooseExport);
        android.view.View divider = new android.view.View(a);
        divider.setBackgroundColor(Color.rgb(43, 52, 65));
        LinearLayout.LayoutParams dividerLp = new LinearLayout.LayoutParams(-1, Math.max(1, a.dp(1)));
        dividerLp.topMargin = a.dp(10);
        dividerLp.bottomMargin = a.dp(12);
        card.addView(divider, dividerLp);
        ui.addAction(card, "Preview and restore an ONYX backup",
                R.drawable.ic_backup_import, "Import Backup", ui::chooseImport);
        return card;
    }

    private void addAction(LinearLayout card, String description, int icon, String title, Runnable action) {
        TextView note = a.text(description, 12, false, Color.rgb(166, 178, 193));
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
        boolean[] checked = {true, true, true, true, true, false};
        AlertDialog dialog = a.darkDialogBuilder().setTitle("Export backup")
                .setMultiChoiceItems(AppBackup.LABELS, checked, (d, which, on) -> checked[which] = on)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Export", null).create();
        new DialogStyleManager(a).show(dialog, false);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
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
    }

    private void export(boolean[] selected) {
        if (!idle()) return;
        String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
        a.pickOverlayLayout(true, "ONYX_Backup_" + stamp + ".onyxbackup", uri -> {
            if (!idle()) return;
            CustomOverlayStore.preserveReferencedLayouts(a, a.getPrefs());
            // Snapshot exclusions on the UI thread; enumerate every saved file on the worker.
            java.util.Set<String> pending = a.backupPendingDeletes();
            AlertDialog progress = progress("Exporting backup…");
            a.executeFileTask(() -> {
                String message;
                try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) {
                    if (out == null) throw new java.io.IOException("Cannot open output");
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
        String summary;
        try { summary = staged.summary(); }
        catch (Exception e) { staged.close(); toast("Invalid backup"); return; }
        AlertDialog dialog = a.darkDialogBuilder().setTitle("Restore backup?")
                .setMessage(summary + "\n\nIncluded preferences, layouts and profiles replace their current categories. Existing profiles using replaced layout slots may change. Fonts and sessions are merged; existing session files are not overwritten. ONYX will refresh after restoring.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Restore", null).create();
        final boolean[] restoring = {false};
        dialog.setOnDismissListener(d -> { if (!restoring[0]) staged.close(); });
        new DialogStyleManager(a).show(dialog, true);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            if (!idle()) { dialog.dismiss(); return; }
            restoring[0] = true; dialog.dismiss();
            AlertDialog progress = progress("Restoring backup…");
            a.executeFileTask(() -> {
                String message;
                try { int sessions = AppBackup.restore(a, staged); message = "Backup restored · " + sessions + " sessions added"; }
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
