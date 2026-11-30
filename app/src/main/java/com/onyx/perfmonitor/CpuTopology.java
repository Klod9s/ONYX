package com.onyx.perfmonitor;

import java.io.BufferedReader;
import java.io.FileReader;

/**
 * How many CPU core slots the app collects, records and shows.
 *
 * <p>In-memory collection arrays are always {@link #MAX_CORES} long; slots a
 * device does not have stay at -1. CSV files always carry {@link #LEGACY_CORES}
 * columns per metric in their original positions, because older files and app
 * versions read those by position. Cores beyond that are appended at the end of
 * each row and located by header name ("CPU 8 (%)", "CPU 8 Frequency (MHz)").
 *
 * <p>To support more cores, raise {@link #MAX_CORES}; everything else is sized
 * from it or from the device.
 */
final class CpuTopology {

    /** Core columns every CSV carries in their original positions. Never shrink. */
    static final int LEGACY_CORES = 8;

    /** Highest core count supported. */
    static final int MAX_CORES = 10;

    private static final String POSSIBLE_PATH = "/sys/devices/system/cpu/possible";

    private static volatile int detectedCount = -1;

    private CpuTopology() {
    }

    /** Test hook: pins the detected core count; 0 or less restores real detection. */
    static void setCoreCountForTesting(int count) {
        detectedCount = count > 0 ? Math.min(MAX_CORES, count) : -1;
    }

    /**
     * Cores on this device, limited to {@link #MAX_CORES}. Read once from the
     * kernel's "possible" mask (not "online"), so cores that are currently
     * offline keep their slot.
     */
    static int coreCount() {
        int count = detectedCount;
        if (count > 0) return count;

        count = parsePossible(readFirstLine(POSSIBLE_PATH));
        if (count <= 0) {
            // Never worse than the previous fixed 8 if sysfs is unreadable.
            count = Math.max(LEGACY_CORES, Runtime.getRuntime().availableProcessors());
        }
        count = Math.max(1, Math.min(MAX_CORES, count));
        detectedCount = count;
        return count;
    }

    /** Core columns the CSV writes per metric: the legacy 8, or more on bigger CPUs. */
    static int csvCoreCount() {
        return Math.max(LEGACY_CORES, coreCount());
    }

    /** "0 1 2 ... n-1" for the sampling shell scripts' for-loops. */
    static String coreIndexList() {
        return coreIndexList(coreCount());
    }

    static String coreIndexList(int count) {
        StringBuilder list = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) list.append(' ');
            list.append(i);
        }
        return list.toString();
    }

    /**
     * Parses a kernel CPU list such as "0-7", "0-9" or "0,2-5" into the number
     * of core slots it needs (highest index + 1). Returns -1 when unparsable.
     */
    static int parsePossible(String raw) {
        if (raw == null) return -1;
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) return -1;

        int highest = -1;
        for (String part : trimmed.split(",")) {
            String range = part.trim();
            if (range.isEmpty()) return -1;
            int dash = range.indexOf('-');
            try {
                int last = Integer.parseInt(
                        dash < 0 ? range : range.substring(dash + 1).trim());
                int first = dash < 0
                        ? last : Integer.parseInt(range.substring(0, dash).trim());
                if (first < 0 || last < first) return -1;
                highest = Math.max(highest, last);
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        return highest + 1;
    }

    private static String readFirstLine(String path) {
        try (BufferedReader reader = new BufferedReader(new FileReader(path))) {
            String line = reader.readLine();
            return line == null ? "" : line;
        } catch (Exception ignored) {
            return "";
        }
    }
}
