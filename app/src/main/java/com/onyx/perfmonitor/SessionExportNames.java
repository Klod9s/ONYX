package com.onyx.perfmonitor;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Suggested document names only. Never use a display label to open a recording. */
final class SessionExportNames {
    private final Set<String> used = new HashSet<>();

    static String csv(String id, String label, boolean localOnly) {
        if (localOnly || label == null || label.isEmpty()) return id;
        String name = label.replaceAll("[\\p{Cntrl}\\p{Cf}\\\\/:*?\"<>|]", "_")
                .trim().replaceAll("(?i)(?:\\.csv)+$", "")
                .replaceAll("^[. ]+|[. ]+$", "");
        if (name.isEmpty()) return id;
        if (name.matches("(?i)(con|prn|aux|nul|com[1-9]|lpt[1-9])(\\..*)?")) name = "_" + name;
        return name + ".csv";
    }

    String unique(String csv) {
        String candidate = csv;
        for (int n = 2; !used.add(candidate.toLowerCase(Locale.ROOT)); n++) {
            candidate = csv.substring(0, csv.length() - 4) + " (" + n + ").csv";
        }
        return candidate;
    }
}
