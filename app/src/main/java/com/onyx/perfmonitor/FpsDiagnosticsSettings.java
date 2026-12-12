package com.onyx.perfmonitor;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.SystemClock;
import android.view.Display;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/** One user-triggered diagnostic at a time; never runs on the sampler or UI thread. */
final class FpsDiagnosticsSettings {
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    // Keep the latest explicit report in memory across Settings view rebuilds.
    private static volatile String latestReport = "";
    private FpsDiagnosticsSettings() {}

    static LinearLayout build(MainActivity a) {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        a.add(card, a.text("Root, Shizuku or paired Wireless ADB required. Select a display, then return to your game within 5 seconds. Keep the game focused until the report is ready.", 12, false, 0xffa6b2c1), 0, 8);
        SettingsContentBuilder.ActionButton run = new SettingsContentBuilder.ActionButton(a,
                R.drawable.ic_diagnostic_report, "Generate FPS Diagnostic Report");
        a.add(card, run, 0, 4);
        TextView status = a.text("", 12, false, 0xffa6b2c1);
        a.add(card, status, 0, 4);
        SettingsContentBuilder.ActionButton view = new SettingsContentBuilder.ActionButton(a,
                R.drawable.ic_diagnostic_report, "View Latest FPS Report");
        a.add(card, view, 0, 0);
        view.setOnClickListener(v -> {
            String report = latestReport;
            if (report.isEmpty()) toast(a, RUNNING.get() ? "Report is still running" : "Generate a report first");
            else showReport(a, report);
        });
        if (RUNNING.get()) status.setText("FPS diagnostics running…");
        else if (!latestReport.isEmpty()) status.setText("Latest report available below.");
        run.setOnClickListener(v -> {
            if (RUNNING.get()) { toast(a, "FPS diagnostics already running"); return; }
            DisplayManager dm = (DisplayManager) a.getSystemService(Context.DISPLAY_SERVICE);
            ArrayList<Display> displays = new ArrayList<>();
            ArrayList<String> labels = new ArrayList<>();
            if (dm != null) for (Display d : dm.getDisplays()) {
                if (!OverlayDisplayTarget.usable(d)) continue;
                displays.add(d);
                labels.add(d.getDisplayId() + " — " + d.getName() + " (" + Math.round(d.getRefreshRate()) + " Hz)");
            }
            if (displays.isEmpty()) { toast(a, "No usable displays found"); return; }
            int initial = 0;
            for (int i = 0; i < displays.size(); i++)
                if (displays.get(i).getDisplayId() == OverlayMetricsStore.displayScope().id) initial = i;
            final int[] selected = {initial};
            AlertDialog picker = new AlertDialog.Builder(a).setTitle("FPS diagnostic target")
                    .setSingleChoiceItems(labels.toArray(new String[0]), initial, (d, which) -> selected[0] = which)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Start in 5 seconds", (d, which) -> start(a, displays.get(selected[0]), run, status))
                    .create();
            picker.show();
            picker.getButton(AlertDialog.BUTTON_POSITIVE).setTextColor(a.getAppAccentColor());
            picker.getButton(AlertDialog.BUTTON_NEGATIVE).setTextColor(a.getAppAccentColor());
        });
        return card;
    }

    private static void start(MainActivity a, Display display, SettingsContentBuilder.ActionButton run, TextView status) {
        // WADB diagnostics are independent of live external-display support.
        boolean wadb = android.os.Build.VERSION.SDK_INT >= 30 && a.wirelessAdbAccessSelected();
        if (android.os.Build.VERSION.SDK_INT >= 30 && wadb && !WirelessAdbBackend.requested(a)) {
            toast(a, "Connect Wireless ADB first, then retry.");
            return;
        }
        final String mode = wadb ? "WADB" : a.monitoringEngine == null ? ""
                : a.monitoringEngine.currentMonitoringMode();
        if (!"ROOT".equals(mode) && !"SHIZUKU".equals(mode) && !"WADB".equals(mode)) {
            toast(a, "Connect Root, Shizuku or Wireless ADB and retry.");
            return;
        }
        if (!RUNNING.compareAndSet(false, true)) return;
        int id = display.getDisplayId();
        String name = display.getName();
        String metadata = DisplayDiagnostics.collect(a) + "\n\nSelected FPS target: " + DisplayDiagnostics.describe(display)
                + "\nProbe access: " + mode + "\n";
        run.setEnabled(false);
        status.setText("Switch to the game now. Capturing in 5 seconds…");
        toast(a, "Switch to the game now");
        Thread worker = new Thread(() -> {
            String report;
            try {
                Thread.sleep(5000);
                if (!alive(a)) return;
                DisplayManager dm = (DisplayManager) a.getSystemService(Context.DISPLAY_SERVICE);
                Display current = dm == null ? null : dm.getDisplay(id);
                if (!OverlayDisplayTarget.usable(current) || !name.equals(current.getName()))
                    throw new IllegalStateException("Target display disconnected or changed");
                a.runOnUiThread(() -> { if (alive(a)) status.setText("Collecting read-only FPS snapshots…"); });
                long started = SystemClock.elapsedRealtime();
                if ("SHIZUKU".equals(mode)) {
                    IOnyxUserService service = a.shizukuService;
                    if (service == null || !service.asBinder().pingBinder())
                        throw new IllegalStateException("Shizuku not connected");
                    report = service.getFpsDiagnosticReport(id);
                } else if ("WADB".equals(mode) && android.os.Build.VERSION.SDK_INT >= 30) {
                    long epoch = WadbIdentityGate.INSTANCE.epoch();
                    java.util.function.BooleanSupplier cancelled = () -> !alive(a)
                            || android.os.Build.VERSION.SDK_INT < 30
                            || !WirelessAdbBackend.requested(a) || !WadbIdentityGate.INSTANCE.current(epoch);
                    WirelessAdbHelperChannel retained = WirelessAdbBackend.scanChannel(a);
                    if (retained != null) {
                        // Explicit read-only report on the existing bounded scan lane.
                        // No new ADB connection or sampling-owner takeover.
                        report = WirelessAdbBackend.scanRead(a, retained, "WFD\t" + id);
                        if (cancelled.getAsBoolean()) throw new IllegalStateException("Diagnostic owner changed");
                        report = "Diagnostic transport: retained WADB helper\n" + report;
                    } else {
                        int lastPort = a.getSharedPreferences(WirelessAdbBackend.PREFS, Context.MODE_PRIVATE)
                                .getInt(WirelessAdbBackend.PORT, -1);
                        try (WirelessAdbConnection connection = WirelessAdbConnection.discoverAndConnect(
                                a, lastPort, cancelled, ignored -> {}, new WirelessAdbDiscoveryBudget())) {
                            report = connection.fpsDiagnostic(a, id, cancelled);
                        }
                    }
                } else {
                    String command = FpsDiagnostics.launchCommand(a.getApplicationInfo().sourceDir, id);
                    report = FpsDiagnostics.decodeLaunch(ShizukuShellService.run(
                            new String[]{"su", "-c", command}, FpsDiagnostics.COMMAND_TIMEOUT_MS / 1000,
                            FpsDiagnostics.WIRE_LIMIT));
                }
                if (report == null || report.isEmpty()) report = "Probe returned no output (timeout, permission or output limit).";
                report = metadata + "\n" + report + "\nProbe elapsed ms: " + (SystemClock.elapsedRealtime() - started);
            } catch (Exception | LinkageError e) {
                report = metadata + "\nFPS diagnostic unavailable: " + e.getClass().getSimpleName()
                        + (e instanceof IllegalStateException || e instanceof java.io.IOException
                                ? ": " + e.getMessage() : "");
            } finally {
                RUNNING.set(false);
                a.runOnUiThread(() -> { if (alive(a)) run.setEnabled(true); });
            }
            latestReport = report;
            a.runOnUiThread(() -> {
                if (!alive(a)) return;
                status.setText("Report ready. Tap View Latest FPS Report to copy or save.");
                // Do not steal focus from the running game, particularly on DeX.
                toast(a, "FPS diagnostic report ready. Return to ONYX.");
            });
        }, "OnyxFpsDiagnostics");
        worker.setDaemon(true);
        worker.start();
    }

    private static void showReport(MainActivity a, String report) {
        ScrollView scroll = new ScrollView(a);
        TextView output = new TextView(a);
        output.setText(report);
        output.setTextSize(11);
        output.setTypeface(android.graphics.Typeface.MONOSPACE);
        output.setTextIsSelectable(true);
        output.setPadding(a.dp(16), a.dp(8), a.dp(16), a.dp(8));
        scroll.addView(output);
        AlertDialog dialog = new AlertDialog.Builder(a).setTitle("FPS diagnostics")
                .setView(scroll).setNegativeButton("Close", null)
                .setNeutralButton("Save TXT", null).setPositiveButton("Copy report", null).create();
        dialog.show();
        for (int button : new int[]{AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL, AlertDialog.BUTTON_POSITIVE})
            dialog.getButton(button).setTextColor(a.getAppAccentColor());
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            ClipboardManager clipboard = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("ONYX FPS diagnostics", report));
                toast(a, "FPS report copied");
            }
        });
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(v ->
                a.pickOverlayLayout(true, "ONYX_FPS_Diagnostics.txt", "text/plain", uri -> a.executeFileTask(() -> {
                    String message;
                    try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) {
                        if (out == null) throw new java.io.IOException("Cannot open report");
                        out.write(report.getBytes(StandardCharsets.UTF_8));
                        message = "FPS report saved";
                    } catch (Exception failure) { message = "Could not save FPS report"; }
                    String result = message;
                    a.runOnUiThread(() -> { if (alive(a)) toast(a, result); });
                })));
    }

    private static boolean alive(MainActivity a) { return !a.isFinishing() && !a.isDestroyed(); }
    private static void toast(MainActivity a, String text) { Toast.makeText(a, text, Toast.LENGTH_SHORT).show(); }
}
