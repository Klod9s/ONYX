package com.onyx.perfmonitor;

import java.text.DateFormat;
import java.util.Date;

/** Text for the scan result dialog and the status line under the scan button. */
final class HardwareScanSummary {

    private HardwareScanSummary() {
    }

    /** ANDROID is shown as NONE (no privileged access). */
    static String modeLabel(String engineMode) {
        if ("ROOT".equals(engineMode)) return "ROOT";
        if ("SHIZUKU".equals(engineMode)) return "SHIZUKU";
        if ("WADB".equals(engineMode)) return "WADB";
        return "NONE";
    }

    static String format(HardwarePathProfile profile) {
        return format(profile, null);
    }

    /** Same lines, plus per-group prune reasons when the scan supplied them. */
    static String format(HardwarePathProfile profile,
                         java.util.Map<String, java.util.Map<String, Integer>> pruneReasons) {
        StringBuilder text = new StringBuilder();
        for (String group : HardwarePathProfile.GROUPS) {
            HardwarePathProfile.Counts c = profile.summary(group);
            if (text.length() > 0) text.append('\n');
            text.append(group).append(": ").append(c.valid).append(" valid, ")
                    .append(c.pruned).append(" pruned");
            if (c.pruned > 0 && pruneReasons != null) {
                String reasons = reasonSuffix(pruneReasons.get(group));
                if (!reasons.isEmpty()) text.append(" (").append(reasons).append(")");
            }
            if (c.inconclusive > 0) {
                text.append(", ").append(c.inconclusive).append(" kept (could not be judged)");
            }
        }
        return text.toString();
    }

    /** "8 permission denied" or "6 permission denied, 2 missing" — biggest bucket first. */
    private static String reasonSuffix(java.util.Map<String, Integer> reasons) {
        if (reasons == null || reasons.isEmpty()) return "";
        java.util.List<java.util.Map.Entry<String, Integer>> entries =
                new java.util.ArrayList<>(reasons.entrySet());
        java.util.Collections.sort(entries, (a, b) -> {
            int byCount = b.getValue() - a.getValue();
            return byCount != 0 ? byCount : a.getKey().compareTo(b.getKey());
        });
        StringBuilder sb = new StringBuilder();
        for (java.util.Map.Entry<String, Integer> e : entries) {
            if (sb.length() > 0) sb.append(", ");
            sb.append(e.getValue()).append(' ').append(e.getKey());
        }
        return sb.toString();
    }

    static int[] totals(HardwarePathProfile profile) {
        int valid = 0, pruned = 0, undecided = 0;
        for (String group : HardwarePathProfile.GROUPS) {
            HardwarePathProfile.Counts c = profile.summary(group);
            valid += c.valid;
            pruned += c.pruned;
            undecided += c.inconclusive;
        }
        return new int[]{valid, pruned, undecided};
    }

    /** Status under the buttons; {@code active} is the usable profile for this mode, or null. */
    static String status(String engineMode, HardwarePathProfile active) {
        String mode = modeLabel(engineMode);
        if (active == null) {
            return "Using the built-in default paths (" + mode + " mode).";
        }
        int[] t = totals(active);
        String when = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
                .format(new Date(active.scannedAt));
        String suffix = "NONE".equals(mode) ? " Information only in NONE mode." : "";
        return mode + " profile active: " + t[0] + " valid, " + t[1] + " pruned.\nScanned "
                + when + "." + suffix;
    }

    /** Extra sentence for the dialog when the result cannot change how ONYX samples. */
    static String note(String engineMode) {
        if ("ROOT".equals(engineMode) || "SHIZUKU".equals(engineMode) || "WADB".equals(engineMode)) {
            return "ONYX now reads only the valid paths in this mode.";
        }
        return "In NONE mode ONYX reads sensor values through Android APIs, not these files, "
                + "so this result is for information only and nothing changes.";
    }
}
