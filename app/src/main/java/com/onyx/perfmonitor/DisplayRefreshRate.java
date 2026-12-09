package com.onyx.perfmonitor;

/** Display refresh rate reported by Android, independent of foreground-app FPS. */
final class DisplayRefreshRate {
    private DisplayRefreshRate() {}
    static String format(float hz) {
        if (!Float.isFinite(hz) || hz <= 0f) return "-- Hz";
        int rounded = Math.round(hz);
        return rounded > 0 ? rounded + " Hz" : "-- Hz";
    }
}
