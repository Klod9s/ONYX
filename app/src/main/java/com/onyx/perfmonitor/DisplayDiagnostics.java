package com.onyx.perfmonitor;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.SystemClock;
import android.graphics.Point;
import android.view.Display;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.Locale;

/** Main-thread, bounded in-memory display diagnostics. No privileged reads or polling. */
final class DisplayDiagnostics {
    private static final int MAX_EVENTS = 48;
    private static final ArrayDeque<String> EVENTS = new ArrayDeque<>();
    private static WeakReference<View> root = new WeakReference<>(null);
    private static String binding = "No display binding attempted in this process";
    private static int requested = -1;
    private static int windowType = -1;

    private DisplayDiagnostics() {}

    static void event(String message) {
        if (EVENTS.size() >= MAX_EVENTS) EVENTS.removeFirst();
        EVENTS.addLast(SystemClock.elapsedRealtime() + "ms: " + clean(message, 480));
    }

    static void error(String stage, Throwable error) {
        event(stage + ": " + error.getClass().getSimpleName() + ": " + clean(error.getMessage(), 280));
    }

    private static String clean(String value, int limit) {
        if (value == null) return "(none)";
        String safe = value.replace('\n', ' ').replace('\r', ' ');
        return safe.substring(0, Math.min(safe.length(), limit));
    }

    static String describe(Display display) {
        if (display == null) return "unavailable";
        try {
            Point size = new Point();
            display.getRealSize(size);
            int flags = display.getFlags();
            return "id=" + display.getDisplayId() + ", name=" + clean(display.getName(), 100)
                    + ", valid=" + display.isValid() + ", state=" + display.getState()
                    + ", flags=0x" + Integer.toHexString(flags)
                    + ", private=" + ((flags & Display.FLAG_PRIVATE) != 0)
                    + ", presentation=" + ((flags & Display.FLAG_PRESENTATION) != 0)
                    + ", eligible=" + OverlayDisplayTarget.usable(display)
                    + ", size=" + size.x + "x" + size.y
                    + ", refresh=" + String.format(Locale.US, "%.2f", display.getRefreshRate());
        } catch (RuntimeException failure) {
            return "display query failed: " + failure.getClass().getSimpleName();
        }
    }

    private static String id(Display display) {
        return display == null ? "unavailable" : Integer.toString(display.getDisplayId());
    }

    @SuppressWarnings("deprecation")
    static void bound(int target, Context context, WindowManager wm, int width, int height, int density) {
        requested = target;
        String contextId = "unavailable";
        String managerId = "unavailable";
        try {
            if (context != null && Build.VERSION.SDK_INT >= 30) contextId = id(context.getDisplay());
        } catch (RuntimeException ignored) {}
        try { if (wm != null) managerId = id(wm.getDefaultDisplay()); }
        catch (RuntimeException ignored) {}
        binding = "Requested binding=" + target + ", context display=" + contextId
                + ", WindowManager display=" + managerId + ", bounds=" + width + "x" + height
                + ", densityDpi=" + density;
        event(binding);
    }

    static void attached(View view, int target, int type) {
        root = new WeakReference<>(view);
        requested = target;
        windowType = type;
        event("addView accepted: target=" + target + ", view display=" + id(view.getDisplay())
                + ", attached=" + view.isAttachedToWindow() + ", type=" + type);
        view.post(() -> {
            if (root.get() != view) return;
            event("After attach: view display=" + id(view.getDisplay()) + ", attached=" + view.isAttachedToWindow()
                    + ", size=" + view.getWidth() + "x" + view.getHeight());
        });
    }

    static void detached() {
        root.clear();
        event("Overlay detached");
    }

    static String collect(MainActivity activity) {
        String version = "unknown";
        try { version = activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0).versionName; }
        catch (Exception ignored) {}
        StringBuilder out = new StringBuilder("ONYX DISPLAY DIAGNOSTICS\n")
                .append("ONYX: ").append(version)
                .append("\nDevice: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL)
                .append("\nAndroid: ").append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(")")
                .append("\nAccess: ").append(activity.monitoringEngine == null ? "unavailable" : activity.monitoringEngine.currentMonitoringMode())
                .append("\nActivity display: ").append(id(activity.getWindow().getDecorView().getDisplay()))
                .append("\nOverlay selection: ").append(OverlayDisplayTarget.diagnosticSelection())
                .append("\nOverlay permission: ").append(Build.VERSION.SDK_INT < 23 || android.provider.Settings.canDrawOverlays(activity))
                .append("\nOverlay enabled: ").append(activity.getSharedPreferences("overlay_settings", Context.MODE_PRIVATE).getBoolean("overlay_enabled", false))
                .append("\nService reports attached: ").append(FloatingFpsService.isOverlayAttached)
                .append("\n\nDETECTED DISPLAYS\n");
        DisplayManager dm = (DisplayManager) activity.getSystemService(Context.DISPLAY_SERVICE);
        try {
            if (dm == null) out.append("DisplayManager unavailable\n");
            else for (Display display : dm.getDisplays()) out.append(describe(display)).append('\n');
        } catch (RuntimeException failure) {
            out.append("Enumeration failed: ").append(failure.getClass().getSimpleName()).append('\n');
        }
        out.append("\nLAST BINDING\n").append(binding).append("\nLast attempted display: ").append(requested)
                .append("\nWindow type: ").append(windowType);
        View view = root.get();
        out.append("\n\nCURRENT WINDOW\n");
        if (view == null) out.append("No tracked attached overlay\n");
        else {
            int[] position = new int[2];
            view.getLocationOnScreen(position);
            out.append("Actual view display: ").append(id(view.getDisplay()))
                    .append("\nAttached: ").append(view.isAttachedToWindow())
                    .append("\nShown: ").append(view.isShown())
                    .append("\nVisibility: ").append(view.getVisibility())
                    .append("\nPosition: ").append(position[0]).append(",").append(position[1])
                    .append("\nSize: ").append(view.getWidth()).append("x").append(view.getHeight()).append('\n');
            if (view.getLayoutParams() instanceof WindowManager.LayoutParams) {
                WindowManager.LayoutParams params = (WindowManager.LayoutParams) view.getLayoutParams();
                out.append("Requested position: ").append(params.x).append(",").append(params.y)
                        .append("\nWindow flags: 0x").append(Integer.toHexString(params.flags)).append('\n');
                if (Build.VERSION.SDK_INT >= 28)
                    out.append("Cutout mode: ").append(params.layoutInDisplayCutoutMode).append('\n');
                if (Build.VERSION.SDK_INT >= 30)
                    out.append("Fit inset types: 0x").append(Integer.toHexString(params.getFitInsetsTypes())).append('\n');
            }
            if (Build.VERSION.SDK_INT >= 30 && view.getRootWindowInsets() != null) {
                android.graphics.Insets bars = view.getRootWindowInsets().getInsetsIgnoringVisibility(
                        android.view.WindowInsets.Type.systemBars());
                out.append("Reported system bar insets L/T/R/B: ").append(bars.left).append("/")
                        .append(bars.top).append("/").append(bars.right).append("/").append(bars.bottom).append('\n');
            }
        }
        out.append("\nRECENT DISPLAY EVENTS (elapsed realtime)\n");
        if (EVENTS.isEmpty()) out.append("No events yet; reproduce the issue first.\n");
        else for (String e : EVENTS) out.append(e).append('\n');
        out.append("\nNote: public Android APIs only. Actual view display is framework-reported, not proof of visible composition. History resets when ONYX's process exits.");
        return out.toString();
    }

    static LinearLayout build(MainActivity activity) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        activity.add(card, activity.text("Reproduce the overlay positioning or display issue, keep the relevant display connected, then generate and copy this report.", 12, false, 0xffa6b2c1), 0, 8);
        SettingsContentBuilder.ActionButton generate = new SettingsContentBuilder.ActionButton(activity,
                R.drawable.ic_diagnostic_report, "Generate Display Report");
        activity.add(card, generate, 0, 0);
        generate.setOnClickListener(v -> {
            String report = collect(activity);
            ScrollView scroll = new ScrollView(activity);
            TextView output = new TextView(activity);
            output.setText(report);
            output.setTextSize(11);
            output.setTypeface(android.graphics.Typeface.MONOSPACE);
            output.setTextIsSelectable(true);
            output.setPadding(activity.dp(16), activity.dp(8), activity.dp(16), activity.dp(8));
            scroll.addView(output);
            android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(activity)
                    .setTitle("Display diagnostics")
                    .setView(scroll)
                    .setNegativeButton("Close", null)
                    .setPositiveButton("Copy report", (d, which) -> {
                        ClipboardManager clipboard = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
                        if (clipboard != null) {
                            clipboard.setPrimaryClip(ClipData.newPlainText("ONYX display diagnostics", report));
                            Toast.makeText(activity, "Display report copied", Toast.LENGTH_SHORT).show();
                        }
                    }).create();
            dialog.show();
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setTextColor(activity.getAppAccentColor());
            dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setTextColor(activity.getAppAccentColor());
        });
        return card;
    }
}
