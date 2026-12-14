package com.onyx.perfmonitor;

/** Per-recording battery percentage transition tracker, with no per-sample allocations. */
final class BatteryDrainTracker {
    private int previousPercent = -1;
    private long previousChangeMs = -1;
    private long lastObservationMs = -1;

    void reset() {
        previousPercent = -1;
        previousChangeMs = -1;
        lastObservationMs = -1;
    }

    double observe(int percent, long timeMs, double fallback) {
        if (percent < 0 || percent > 100 || timeMs < 0) return fallback;
        // A clock reset can land inside an unchanged battery plateau.
        boolean rolledBack = timeMs < lastObservationMs;
        lastObservationMs = timeMs;
        if (previousPercent < 0 || rolledBack) {
            previousPercent = percent;
            previousChangeMs = timeMs;
            return fallback;
        }
        if (percent == previousPercent) return fallback;
        int drop = previousPercent - percent;
        long elapsed = timeMs - previousChangeMs;
        previousPercent = percent;
        previousChangeMs = timeMs;
        return drop > 0 && elapsed > 0 ? elapsed / 1000.0 / drop : fallback;
    }
}
