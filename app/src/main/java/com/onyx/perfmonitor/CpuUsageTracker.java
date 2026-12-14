package com.onyx.perfmonitor;

import java.util.Arrays;

/** Calculates per-core CPU utilization from consecutive /proc/stat snapshots. */
final class CpuUsageTracker {
    private static final int CORES = CpuTopology.MAX_CORES;

    private boolean haveBaseline;
    private final long[] previousTotal = new long[CORES];
    private final long[] previousIdle = new long[CORES];
    private final boolean[] previousFound = new boolean[CORES];
    private final long[] currentTotal = new long[CORES];
    private final long[] currentIdle = new long[CORES];
    private final boolean[] found = new boolean[CORES];

    synchronized void reset() {
        haveBaseline = false;
        Arrays.fill(previousTotal, 0);
        Arrays.fill(previousIdle, 0);
        Arrays.fill(previousFound, false);
    }

    double[] parse(String raw) {
        double[] loads = new double[CORES];
        parseInto(raw, loads);
        return loads;
    }

    /** Reuse the sample's destination; no split arrays, per-field strings or regex. */
    synchronized void parseInto(String raw, double[] loads) {
        if (loads.length != CORES) throw new IllegalArgumentException("CPU array size");
        Arrays.fill(found, false);
        Arrays.fill(loads, -1);
        if (raw != null) {
            int length = raw.length();
            for (int start = 0; start < length; ) {
                int end = raw.indexOf('\n', start);
                if (end < 0) end = length;
                if (end - start > 3 && raw.startsWith("cpu", start)) {
                    parseRow(raw, start + 3, end);
                }
                start = end + 1;
            }
        }

        if (haveBaseline) {
            for (int i = 0; i < CORES; i++) {
                if (found[i] && previousFound[i]) {
                    long totalDiff = currentTotal[i] - previousTotal[i];
                    long idleDiff = currentIdle[i] - previousIdle[i];
                    loads[i] = totalDiff > 0
                            ? Math.max(0, Math.min(100,
                            100.0 * (totalDiff - idleDiff) / totalDiff))
                            : -1;
                }
            }
        }

        for (int i = 0; i < CORES; i++) {
            if (found[i]) {
                previousTotal[i] = currentTotal[i];
                previousIdle[i] = currentIdle[i];
                previousFound[i] = true;
            } else {
                // Do not calculate across a gap when a core is offline or unreadable.
                previousFound[i] = false;
            }
        }

        haveBaseline = true;
    }

    private void parseRow(String raw, int pos, int end) {
        int first = pos, id = 0;
        while (pos < end && digit(raw.charAt(pos))) {
            id = id * 10 + raw.charAt(pos++) - '0';
            if (id >= CORES) return;
        }
        // Ignore the aggregate cpu row and malformed core suffixes.
        if (pos == first || pos == end || !space(raw.charAt(pos))) return;
        long total = 0, idle = 0;
        int fields = 0;
        while (fields < 8) {
            while (pos < end && space(raw.charAt(pos))) pos++;
            if (pos == end) break;
            int token = pos;
            while (pos < end && !space(raw.charAt(pos))) pos++;
            // Kernel counters are unsigned decimal. Reject malformed/overflowing fields.
            long value = counter(raw, token, pos);
            if (value < 0 || total > Long.MAX_VALUE - value) return;
            total += value;
            if (fields == 3 || fields == 4) idle += value;
            fields++;
        }
        if (fields < 4) return;
        currentTotal[id] = total;
        currentIdle[id] = idle;
        found[id] = true;
    }

    private static boolean digit(char c) { return c >= '0' && c <= '9'; }

    private static boolean space(char c) { return c == ' ' || c == '\t' || c == '\r' || c == '\f' || c == 11; }

    private static long counter(String raw, int start, int end) {
        long value = 0;
        if (start == end) return -1;
        for (int i = start; i < end; i++) {
            char c = raw.charAt(i);
            if (!digit(c)) return -1;
            int d = c - '0';
            if (value > (Long.MAX_VALUE - d) / 10) return -1;
            value = value * 10 + d;
        }
        return value;
    }
}

