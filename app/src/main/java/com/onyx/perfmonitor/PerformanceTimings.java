package com.onyx.perfmonitor;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Bounded aggregate timings. Callers skip clocks and recording when disabled. */
final class PerformanceTimings {
    static final String PREF = "performance_timing_logs";
    private static final int BATCH = 30;
    private final Map<String, Window> windows = new HashMap<>();
    static final class Window {
        int n;
        long sum, max;
        String add(long ns) {
            ns = Math.max(0, ns);
            sum += ns;
            max = Math.max(max, ns);
            if (++n < BATCH) return null;
            String report = String.format(Locale.US, "n=%d avg=%.3fms max=%.3fms",
                    n, sum / (n * 1_000_000.0), max / 1_000_000.0);
            n = 0;
            sum = max = 0;
            return report;
        }
    }

    synchronized void clear() { windows.clear(); }

    synchronized void record(String tag, String stage, long ns) {
        String key = tag + "/" + stage;
        Window w = windows.get(key);
        if (w == null) {
            if (windows.size() >= 64) return;
            w = new Window();
            windows.put(key, w);
        }
        String report = w.add(ns);
        if (report != null) android.util.Log.d(tag, stage + " " + report);
    }
}
