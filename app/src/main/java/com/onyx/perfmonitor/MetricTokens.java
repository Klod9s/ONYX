package com.onyx.perfmonitor;

/** Cursor over the original trim().split("\\s+") wire format, without regex or arrays.
 * Token substrings are produced only when requested. Numeric fast path is limited
 * to short ASCII integers; all other formats retain Double.parseDouble semantics.
 */
final class MetricTokens {
    private final String raw;
    private final int limit;
    private int next, start, end;

    MetricTokens(String raw) {
        this.raw = raw == null ? "" : raw;
        int lo = 0, hi = this.raw.length();
        while (lo < hi && this.raw.charAt(lo) <= ' ') lo++;
        while (hi > lo && this.raw.charAt(hi - 1) <= ' ') hi--;
        next = lo;
        limit = hi;
    }

    static boolean space(char c) {
        return c == ' ' || (c >= '\t' && c <= '\r');
    }

    boolean advance() {
        while (next < limit && space(raw.charAt(next))) next++;
        start = next;
        while (next < limit && !space(raw.charAt(next))) next++;
        end = next;
        return start < end;
    }

    // limit excludes all trailing whitespace, so a separator implies a next token.
    boolean hasMore() { return next < limit; }

    boolean endsWithPercent() { return end > start && raw.charAt(end - 1) == '%'; }

    String value() { return raw.substring(start, end); }

    boolean is(String value) {
        return end - start == value.length() && raw.startsWith(value, start);
    }

    double number() {
        int i = start;
        if (i == end) return Double.NaN;
        // Normal sysfs kHz/milli-C values fit exactly into this range.
        if (end - i <= 9) {
            int value = 0;
            while (i < end) {
                char c = raw.charAt(i++);
                if (c < '0' || c > '9') break;
                value = value * 10 + c - '0';
                if (i == end) return value;
            }
        }
        try { return Double.parseDouble(value()); }
        catch (NumberFormatException invalid) { return Double.NaN; }
    }
}
