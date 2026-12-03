package com.onyx.perfmonitor;

import java.util.Locale;

/** Locale-independent fixed decimal output for hot CSV and overlay paths. */
final class FastDecimal {
    private static final long[] POW10 = {1, 10, 100, 1000, 10000, 100000, 1000000};

    private FastDecimal() {}

    static void append(StringBuilder out, double value, int places) {
        double scaled = Math.abs(value) * POW10[places];
        // Preserve Formatter semantics for special values, huge numbers and
        // rounding ties (binary multiplication can move a decimal tie).
        if (!Double.isFinite(scaled) || scaled >= 1e15
                || Math.abs((scaled - Math.floor(scaled)) - 0.5) <= Math.ulp(scaled) * 2) {
            out.append(String.format(Locale.US, "%." + places + "f", value));
            return;
        }
        long rounded = Math.round(scaled);
        if (Double.doubleToRawLongBits(value) < 0) out.append('-');
        long divisor = POW10[places];
        out.append(rounded / divisor);
        if (places > 0) {
            out.append('.');
            long remainder = rounded % divisor;
            for (long digit = divisor / 10; digit > 0; digit /= 10) {
                out.append((char) ('0' + remainder / digit));
                remainder %= digit;
            }
        }
    }

    static String format(double value, int places, String suffix) {
        StringBuilder out = new StringBuilder(24);
        append(out, value, places);
        return out.append(suffix).toString();
    }
}
