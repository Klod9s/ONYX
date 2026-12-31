package com.onyx.perfmonitor;

import android.content.SharedPreferences;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Default bypasses the override without erasing a saved set of metrics. */
final class PollingSettings {
    private static final int[] RATES = {0, 250, 500, 1000, 2000};
    private static final String[] RATE_LABELS = {"Default", "250 ms", "500 ms", "1 s", "2 s"};
    private static final String[] METRICS = {"FPS & frametime", "CPU load", "CPU frequency",
            "GPU load", "GPU frequency", "RAM usage"};
    private static final int[] FLAGS = {MetricMask.FPS, MetricMask.CPU_USAGE, MetricMask.CPU_FREQUENCY,
            MetricMask.GPU_USAGE, MetricMask.GPU_FREQUENCY, MetricMask.RAM};

    private final SharedPreferences prefs;
    private final TextView rate, metrics;
    private final LinearLayout metricsRow;

    PollingSettings(MainActivity activity, LinearLayout card) {
        prefs = activity.getSharedPreferences("app_settings", 0);
        rate = SettingsDropdown.picker(activity);
        metrics = SettingsDropdown.picker(activity);
        android.content.res.Configuration config = activity.getResources().getConfiguration();
        boolean compact = config.screenWidthDp < 360 || config.fontScale > 1.15f;
        addRow(activity, card, "Polling rate", R.drawable.ic_builder_clock, rate, compact);
        metricsRow = addRow(activity, card, "Apply to", R.drawable.ic_builder_frequency, metrics, compact);
        rate.setOnClickListener(v -> SettingsDropdown.show(activity, rate, RATE_LABELS,
                i -> i == rateIndex(), false, i -> {
                    SharedPreferences.Editor edit = prefs.edit().putBoolean(OverlayPolling.ENABLED, i != 0);
                    if (i != 0) edit.putInt(OverlayPolling.INTERVAL, RATES[i]);
                    edit.apply();
                    refresh();
                }));
        metrics.setOnClickListener(v -> SettingsDropdown.show(activity, metrics, METRICS,
                i -> (selected() & FLAGS[i]) != 0, true, i -> {
                    prefs.edit().putInt(OverlayPolling.METRICS, selected() ^ FLAGS[i]).apply();
                    refresh();
                }));
        refresh();
    }

    private static LinearLayout addRow(MainActivity activity, LinearLayout card, String label,
                                       int icon, TextView picker, boolean compact) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setOrientation(compact ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        TextView title = activity.text(label, 13, false, Color.WHITE);
        OverlayStylePickerBuilder.settingIcon(activity, title, icon);
        row.addView(title, compact ? new LinearLayout.LayoutParams(-1, -2)
                : new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(picker, OverlayStylePickerBuilder.pickerLayoutParams(activity, picker, compact));
        activity.add(card, row, 0, 8);
        return row;
    }

    private int rateIndex() {
        if (!prefs.getBoolean(OverlayPolling.ENABLED, false)) return 0;
        int ms = OverlayPolling.interval(prefs.getInt(OverlayPolling.INTERVAL, 500));
        return java.util.Arrays.binarySearch(RATES, ms);
    }

    private int selected() {
        return prefs.getInt(OverlayPolling.METRICS, 0) & OverlayPolling.ALLOWED;
    }

    private void refresh() {
        int index = rateIndex();
        rate.setText(RATE_LABELS[index]);
        rate.setContentDescription("Polling rate: " + rate.getText());
        metricsRow.setVisibility(index == 0 ? View.GONE : View.VISIBLE);
        int count = Integer.bitCount(selected());
        String label = count == 0 ? "None selected" : count == FLAGS.length
                ? "All metrics" : count + " selected";
        metrics.setText(label);
        metrics.setContentDescription("Apply to: " + label);
    }

    String summary() {
        int index = rateIndex();
        if (index == 0) return "Default intervals";
        int count = Integer.bitCount(selected());
        return RATE_LABELS[index] + " · " + (count == 0 ? "None selected"
                : count + (count == 1 ? " metric" : " metrics"));
    }
}
