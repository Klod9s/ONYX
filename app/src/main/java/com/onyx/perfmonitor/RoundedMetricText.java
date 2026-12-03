package com.onyx.perfmonitor;

import java.util.Locale;

/** Reuses display strings when the displayed precision has not changed. */
final class RoundedMetricText {
    private long key;
    private boolean rawKey;
    private int places = -1;
    private String suffix, text;
    private static final double[] SCALES = {1, 10, 100};

    String get(double value, int digits, String unit) {
        double scaled = Math.abs(value) * SCALES[digits];
        boolean raw = !Double.isFinite(scaled) || scaled >= 1e15
                || Math.abs((scaled - Math.floor(scaled)) - .5) <= Math.ulp(scaled) * 2;
        long next = raw ? Double.doubleToLongBits(value)
                : Double.doubleToLongBits(Math.copySign((double) Math.round(scaled), value));
        if (text == null || key != next || rawKey != raw || places != digits || !unit.equals(suffix)) {
            key = next; rawKey = raw; places = digits; suffix = unit;
            text = String.format(Locale.US, "%." + digits + "f", value) + unit;
        }
        return text;
    }
}
