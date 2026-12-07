package com.onyx.perfmonitor;

import java.util.LinkedHashSet;

/** Session-owned history of accepted samples, independent of the live status pill.
 * Use only on the recorder's serialized lane (UI for app sessions, recorder lock
 * for overlay sessions). Unknown legacy rows are not inferred from the header. */
final class SessionAccessModes {
    private final LinkedHashSet<String> modes = new LinkedHashSet<>();
    private String first = "", last = "";
    private int switches;

    static String normalize(String mode) {
        if ("ROOT".equals(mode) || "SHIZUKU".equals(mode)
                || "WADB".equals(mode) || "ANDROID".equals(mode)) return mode;
        return "";
    }

    void reset() {
        modes.clear();
        first = last = "";
        switches = 0;
    }

    void observe(Sample sample, boolean pacing) {
        String mode = normalize(sample.accessMode);
        sample.accessMode = mode;
        if (mode.isEmpty()) return;
        if (first.isEmpty()) first = mode;
        if (!last.isEmpty() && !last.equals(mode)) {
            switches++;
            // Preserve transport/buffer gaps already reported for this row.
            if (pacing && sample.droppedFrameGaps == 0) sample.droppedFrameGaps = 1;
        }
        modes.add(mode);
        last = mode;
    }

    String mode() {
        return modes.size() > 1 ? "MIXED" : first.isEmpty() ? "UNKNOWN" : first;
    }

    String metadata() {
        if (modes.isEmpty()) return "";
        return "Meta Access modes," + SessionCsvFormatter.quoteSafeText(String.join(" / ", modes)) + "\n"
                + "Meta First access mode," + SessionCsvFormatter.quoteSafeText(first) + "\n"
                + "Meta Last access mode," + SessionCsvFormatter.quoteSafeText(last) + "\n"
                + "Meta Access mode switches," + switches + "\n";
    }
}
