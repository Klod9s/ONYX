package com.onyx.perfmonitor;

import android.content.Context;
import android.os.Build;
import android.view.Display;
import android.hardware.display.DisplayManager;
import java.util.LinkedHashMap;
import java.util.Map;

/** Captured once when recording starts; no additional telemetry sampling. */
final class SessionMetadata {
    private SessionMetadata() {}

    static String capture(Context context) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put("ONYX version", version(context));
        values.put("SoC", Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : "");
        values.put("ROM build", Build.DISPLAY);
        values.put("Build fingerprint", Build.FINGERPRINT);
        values.put("Kernel", System.getProperty("os.version", ""));
        try {
            DisplayManager manager = (DisplayManager) context.getSystemService(Context.DISPLAY_SERVICE);
            Display display = manager == null ? null : manager.getDisplay(Display.DEFAULT_DISPLAY);
            if (display != null) {
                Display.Mode mode = display.getMode();
                values.put("Display at start", mode.getPhysicalWidth() + " × " + mode.getPhysicalHeight()
                        + " @ " + String.format(java.util.Locale.US, "%.2f Hz", mode.getRefreshRate()));
            }
        } catch (RuntimeException ignored) { /* optional metadata */ }
        StringBuilder result = new StringBuilder();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            String value = entry.getValue();
            if (value == null || value.trim().isEmpty() || "unknown".equalsIgnoreCase(value)) continue;
            result.append("Meta ").append(entry.getKey()).append(',')
                    .append(SessionCsvFormatter.quoteSafeText(value.replace('\n', ' ').replace('\r', ' '))).append('\n');
        }
        return result.toString();
    }

    private static String version(Context context) {
        try { return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName; }
        catch (Exception ignored) { return ""; }
    }
}
