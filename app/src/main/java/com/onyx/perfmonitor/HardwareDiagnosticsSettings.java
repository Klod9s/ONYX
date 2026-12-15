package com.onyx.perfmonitor;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/** Terminal report with explicit copy and document export actions. */
final class HardwareDiagnosticsSettings {
    private static final AtomicBoolean RUNNING = new AtomicBoolean();
    private final MainActivity a;
    private final AtomicBoolean cancel = new AtomicBoolean();
    private String report = "";
    private boolean scanning;
    static boolean isRunning() { return RUNNING.get(); }
    HardwareDiagnosticsSettings(MainActivity a) { this.a = a; }

    LinearLayout build() {
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        a.add(card, a.text("CPU, GPU or battery metrics missing or incorrect? Generate a report and send it to the developer to help improve device compatibility.", 12, false, 0xffa6b2c1), 0, 8);
        SettingsContentBuilder.ActionButton run = new SettingsContentBuilder.ActionButton(a,
                R.drawable.ic_diagnostic_report, "Generate Diagnostic Report");
        a.add(card, run, 0, 10);
        LinearLayout terminal = new LinearLayout(a);
        terminal.setOrientation(LinearLayout.VERTICAL);
        terminal.setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xff080b0f); bg.setCornerRadius(a.dp(10)); bg.setStroke(a.dp(1), 0xff262e3a);
        terminal.setBackground(bg);
        terminal.setVisibility(View.GONE);
        card.addView(terminal, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout top = new LinearLayout(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = a.text("DIAGNOSTIC REPORT", 11, true, 0xff91a0b2);
        title.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageButton copy = icon(R.drawable.ic_diagnostic_copy, "Copy diagnostic report");
        ImageButton download = icon(R.drawable.ic_backup_import, "Download diagnostic report as TXT");
        top.addView(copy, new LinearLayout.LayoutParams(a.dp(44), a.dp(44)));
        top.addView(download, new LinearLayout.LayoutParams(a.dp(44), a.dp(44)));
        terminal.addView(top);
        View rule = new View(a); rule.setBackgroundColor(0xff262e3a);
        a.add(terminal, rule, 0, 6);
        rule.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, a.dp(1))));
        ScrollView scroll = new ScrollView(a);
        scroll.setNestedScrollingEnabled(true);
        TextView output = a.text("", 11, false, 0xffd2dce8);
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextIsSelectable(true);
        output.setPadding(0, a.dp(6), 0, a.dp(6));
        scroll.addView(output, new ScrollView.LayoutParams(-1, -2));
        terminal.addView(scroll, new LinearLayout.LayoutParams(-1, a.dp(250)));
        enabled(copy, false); enabled(download, false);
        copy.setOnClickListener(v -> {
            if (report.isEmpty()) return;
            ClipboardManager clipboard = (ClipboardManager) a.getSystemService(Context.CLIPBOARD_SERVICE);
            if (clipboard != null) {
                clipboard.setPrimaryClip(ClipData.newPlainText("ONYX hardware diagnostics", report));
                toast("Diagnostic report copied");
            }
        });
        download.setOnClickListener(v -> {
            String snapshot = report;
            if (snapshot.isEmpty()) return;
            a.pickOverlayLayout(true, "ONYX_Hardware_Diagnostics.txt", "text/plain", uri -> a.executeFileTask(() -> {
                String message;
                try (OutputStream out = a.getContentResolver().openOutputStream(uri, "wt")) {
                    if (out == null) throw new java.io.IOException("Cannot open output");
                    out.write(snapshot.getBytes(StandardCharsets.UTF_8));
                    message = "Diagnostic report saved";
                } catch (Exception e) { message = "Could not save report"; }
                String result = message;
                a.runOnUiThread(() -> { if (alive()) toast(result); });
            }));
        });
        run.setOnClickListener(v -> {
            if (scanning) {
                cancel.set(true);
                run.setText("Cancelling…"); run.setEnabled(false); return;
            }
            if (HardwareScanController.isScanning() || !RUNNING.compareAndSet(false, true)) {
                toast("A hardware scan is already running"); return;
            }
            cancel.set(false); report = ""; scanning = true;
            enabled(copy, false); enabled(download, false);
            terminal.setVisibility(View.VISIBLE);
            output.setText("Scanning battery, CPU, GPU and thermal nodes…\nThis may take up to a minute.");
            run.setText("Cancel diagnostics");
            Thread worker = new Thread(() -> {
                String result;
                PathReader reader = null;
                try {
                    String mode = a.monitoringEngine.awaitHardwareProfileMode(() -> cancel.get() || !alive());
                    if ("CHECKING".equals(mode))
                        throw new IllegalStateException("Access detection is still in progress");
                    if ("ROOT".equals(mode)) reader = new RootPathReader();
                    else if ("SHIZUKU".equals(mode)) {
                        IOnyxUserService service = a.shizukuService;
                        if (service == null || !service.asBinder().pingBinder()) {
                            a.runOnUiThread(a::startShizukuService);
                            long deadline = System.nanoTime() + 2_500_000_000L;
                            do {
                                Thread.sleep(100);
                                service = a.shizukuService;
                            } while (!cancel.get() && alive() && (service == null || !service.asBinder().pingBinder())
                                    && System.nanoTime() < deadline);
                        }
                        if (service == null || !service.asBinder().pingBinder())
                            throw new IllegalStateException("Shizuku is not connected");
                        reader = new ShizukuPathReader(service);
                    } else if ("WADB".equals(mode) && Build.VERSION.SDK_INT >= 30) {
                        reader = new WirelessAdbPathReader(a, () -> cancel.get() || !alive(),
                                HardwareDiagnostics.TIME_LIMIT_MS);
                    } else reader = new DirectPathReader();
                    String version = a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName;
                    String metadata = "ONYX: " + version + "\nDevice: " + Build.MANUFACTURER + " " + Build.MODEL
                            + "\nHardware: " + Build.HARDWARE + "\nBoard: " + Build.BOARD
                            + (Build.VERSION.SDK_INT >= 31 ? "\nSoC: " + Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL : "")
                            + "\nAndroid: " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")"
                            + "\nKernel: " + System.getProperty("os.version", "unknown")
                            + "\nAccess: " + HardwareScanSummary.modeLabel(mode)
                            + profileSnapshot(a, mode)
                            + batteryApiSnapshot(a)
                            + "\n" + a.monitoringEngine.batteryUnitDiagnostics();
                    result = HardwareDiagnostics.collect(reader, () -> cancel.get() || !alive(), metadata);
                } catch (Exception e) {
                    result = "ONYX HARDWARE DIAGNOSTICS\nScan unavailable: "
                            + (e instanceof IllegalStateException ? "Check Root/Shizuku/WADB access and retry." : "Could not read hardware.");
                } finally {
                    if (reader != null) reader.close();
                    RUNNING.set(false);
                }
                String finalReport = result;
                a.runOnUiThread(() -> {
                    if (!alive()) return;
                    scanning = false;
                    report = finalReport; output.setText(report);
                    scroll.scrollTo(0, 0); run.setText("Generate Diagnostic Report"); run.setEnabled(true);
                    enabled(copy, true); enabled(download, true);
                });
            }, "OnyxHardwareDiagnostics");
            worker.setDaemon(true); worker.start();
        });
        return card;
    }
    private static String profileSnapshot(Context context, String mode) {
        HardwarePathProfile profile = HardwarePathProfileManager.get(context).active(mode);
        if (profile == null) return "\nSensor paths: built-in defaults (no usable saved profile)";
        int[] totals = HardwareScanSummary.totals(profile);
        return "\nSensor paths: saved " + HardwareScanSummary.modeLabel(mode) + " profile"
                + "\nProfile scanned at (epoch ms): " + profile.scannedAt
                + "\nProfile counts: " + totals[0] + " valid, " + totals[1] + " pruned, "
                + totals[2] + " inconclusive";
    }

    private static String batteryApiSnapshot(Context context) {
        StringBuilder out = new StringBuilder("\n\n--- ANDROID BATTERY API ---");
        android.os.BatteryManager bm = (android.os.BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
        int[] properties = {android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_NOW,
                android.os.BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE,
                android.os.BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER,
                android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY};
        String[] names = {"CURRENT_NOW (raw; nominal uA)", "CURRENT_AVERAGE (raw; nominal uA)", "CHARGE_COUNTER (uAh)", "CAPACITY (%)"};
        for (int i = 0; i < properties.length; i++) {
            out.append('\n').append(names[i]).append(": ");
            try {
                long raw = bm == null ? Long.MIN_VALUE : bm.getLongProperty(properties[i]);
                out.append(raw == Long.MIN_VALUE ? "unsupported (Long.MIN_VALUE)" : Long.toString(raw));
            } catch (RuntimeException e) { out.append(e.getClass().getSimpleName()); }
        }
        try {
            android.content.Intent intent = context.registerReceiver(null,
                    new android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED));
            if (intent != null) {
                out.append("\nBroadcast voltage (mV): ").append(intent.getIntExtra(android.os.BatteryManager.EXTRA_VOLTAGE, -1))
                        .append("\nBroadcast temperature (tenths of °C): ").append(intent.getIntExtra(android.os.BatteryManager.EXTRA_TEMPERATURE, -1))
                        .append("\nBroadcast status: ").append(intent.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1))
                        .append("\nBroadcast plugged: ").append(intent.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, -1))
                        .append("\nBroadcast current_now extra (vendor unit): ")
                        .append(intent.hasExtra("current_now") ? Integer.toString(intent.getIntExtra("current_now", Integer.MIN_VALUE)) : "absent");
            }
        } catch (RuntimeException e) { out.append("\nBroadcast: ").append(e.getClass().getSimpleName()); }
        return out.toString();
    }

    private ImageButton icon(int res, String description) {
        ImageButton button = new ImageButton(a);
        button.setImageResource(res);
        button.setImageTintList(ColorStateList.valueOf(a.getAppAccentColor()));
        button.setContentDescription(description);
        GradientDrawable mask = new GradientDrawable();
        mask.setColor(0xffffffff); mask.setCornerRadius(a.dp(8));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff), null, mask));
        button.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        button.setPadding(a.dp(11), a.dp(11), a.dp(11), a.dp(11));
        return button;
    }
    private void enabled(View v, boolean enabled) { v.setEnabled(enabled); v.setAlpha(enabled ? 1f : .35f); }
    private boolean alive() { return !a.isFinishing() && !a.isDestroyed(); }
    private void toast(String message) { Toast.makeText(a, message, Toast.LENGTH_SHORT).show(); }
}
