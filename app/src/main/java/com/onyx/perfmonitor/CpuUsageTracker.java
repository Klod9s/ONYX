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
    private static final java.util.regex.Pattern WHITESPACE = java.util.regex.Pattern.compile("\\s+");

    void reset() {
        haveBaseline = false;
        Arrays.fill(previousTotal, 0);
        Arrays.fill(previousIdle, 0);
        Arrays.fill(previousFound, false);
    }

    double[] parse(String raw) {
        double[] loads = new double[CORES];
        Arrays.fill(found, false);
        Arrays.fill(loads, -1);

        if (raw != null) {
            for (String line : raw.split("\\n")) {
                if (!line.startsWith("cpu")) continue;
                String[] fields = WHITESPACE.split(line.trim());
                if (fields.length < 5) continue;

                final int id;
                try {
                    // Parse the complete suffix so cpu10 cannot be mistaken for cpu1.
                    id = Integer.parseInt(fields[0].substring(3));
                } catch (NumberFormatException | IndexOutOfBoundsException ignored) {
                    continue;
                }
                if (id < 0 || id >= CORES) continue;

                try {
                    long total = 0;
                    // Linux already includes guest and guest_nice in user and nice.
                    // Count only the first eight CPU time fields to avoid double-counting.
                    int nonGuestFieldCount = Math.min(fields.length, 9);
                    for (int j = 1; j < nonGuestFieldCount; j++) {
                        total += Long.parseLong(fields[j]);
                    }
                    long idle = Long.parseLong(fields[4]);
                    if (fields.length > 5) idle += Long.parseLong(fields[5]);
                    currentTotal[id] = total;
                    currentIdle[id] = idle;
                    found[id] = true;
                } catch (Exception ignored) {
                    // Ignore malformed core rows; other cores can still be used.
                }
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
        return loads;
    }
}
