package com.onyx.perfmonitor;

/** Shared read-only battery candidate validation. Output uses signed microamps
 * and normalized microvolts. Ambiguous vendor current units are not guessed. */
final class BatteryReadPolicy {
    private BatteryReadPolicy() {}

    static final String BATTERY = "/sys/class/power_supply/battery";
    static final String BMS = "/sys/class/power_supply/bms";
    static final String OPLUS = "/sys/class/oplus_chg/battery";
    static final String OPLUS_GAUGE = "/sys/devices/platform/soc/soc:oplus,mms_gauge/oplus_mms/gauge/battery";

    // Only battery/fuel-gauge paths. Never use USB/charger input readings.
    static final String[] EXTRA_CURRENT = {BATTERY + "/current_now",
            BATTERY + "/batt_current_ua_now", OPLUS_GAUGE + "/current_now",
            OPLUS + "/current_now", BATTERY + "/uevent", BMS + "/uevent",
            BATTERY + "/current_avg"};
    static final String[] EXTRA_VOLTAGE = {BATTERY + "/voltage_now",
            OPLUS_GAUGE + "/voltage_now", OPLUS + "/voltage_now",
            BATTERY + "/uevent", BMS + "/uevent"};
    static final String[] EXTRA_CAPACITY = {BATTERY + "/capacity", BATTERY + "/uevent", BMS + "/uevent"};

    static long normalizeVoltage(long raw) {
        if (raw >= 2000 && raw <= 25000) return raw * 1000L;
        return validVoltage(raw) ? raw : -1;
    }

    static String ueventValue(String raw, int kind) {
        if (raw == null) return "";
        String key = kind == 0 ? "POWER_SUPPLY_CURRENT_NOW="
                : kind == 1 ? "POWER_SUPPLY_VOLTAGE_NOW=" : "POWER_SUPPLY_CAPACITY=";
        for (int start = 0; start < raw.length(); ) {
            int end = raw.indexOf('\n', start);
            if (end < 0) end = raw.length();
            if (end - start >= key.length() && raw.startsWith(key, start))
                return raw.substring(start + key.length(), end).trim();
            start = end + 1;
        }
        return "";
    }

    static String candidateValue(String path, String raw, int kind) {
        return path.endsWith("/uevent") ? ueventValue(raw, kind) : raw;
    }

    static String readCandidate(ProfiledMetricsReader.Files files, String path, int kind) {
        return candidateValue(path, path.endsWith("/uevent") ? files.whole(path) : files.firstLine(path), kind);
    }

    /** Share exact node snapshots only within one acquisition. A zero or
     * unavailable candidate still permits every distinct fallback path. */
    static final class CandidateReader {
        private final ProfiledMetricsReader.Files files;
        private java.util.Map<String, String> snapshots;

        CandidateReader(ProfiledMetricsReader.Files files) { this.files = files; }

        String read(String path, int kind) {
            if (!path.endsWith("/uevent")) return files.firstLine(path);
            if (snapshots == null) snapshots = new java.util.HashMap<>();
            String raw = snapshots.get(path);
            if (raw == null) {
                raw = files.whole(path);
                if (raw == null) raw = "";
                snapshots.put(path, raw);
            }
            return ueventValue(raw, kind);
        }

        String select(String previous, String path, int kind) {
            if (complete(previous, kind)) return previous;
            if (path.endsWith("/uevent"))
                return BatteryReadPolicy.select(previous, read(path, kind), kind);
            String raw = snapshots == null ? null : snapshots.get(path);
            boolean cached = raw != null;
            if (!cached) raw = files.firstLine(path);
            String result = BatteryReadPolicy.select(previous, raw, kind);
            // Successful scalar values finish this metric, so no map is
            // allocated on the ordinary three-valid-node fast path.
            if (!cached && !complete(result, kind)) {
                if (snapshots == null) snapshots = new java.util.HashMap<>();
                snapshots.put(path, raw == null ? "" : raw);
            }
            return result;
        }
    }

    static boolean validCurrent(long raw) {
        return raw >= -20_000_000L && raw <= 20_000_000L;
    }

    static boolean validVoltage(long raw) {
        return raw >= 2_000_000L && raw <= 25_000_000L;
    }

    static boolean complete(String value, int kind) {
        return !"-".equals(value) && (kind != 0 || !"0".equals(value));
    }

    static String select(String previous, String candidate, int kind) {
        if (complete(previous, kind) || candidate == null) return previous;
        try {
            long n = Long.parseLong(candidate.trim());
            if (kind == 1) {
                long uv = normalizeVoltage(n);
                if (uv > 0) return Long.toString(uv);
            } else if (kind == 0 && validCurrent(n) || kind == 2 && n >= 0 && n <= 100) {
                return Long.toString(n);
            }
        } catch (NumberFormatException ignored) {}
        return previous;
    }

    // Numeric validation uses shell builtins, not a process per candidate.
    static void appendShellFunctions(StringBuilder s) {
        s.append("bc_valid() { case \"$1\" in ''|*[!0-9-]*) return 1;; esac; ")
         .append("[ \"$1\" -ge -20000000 ] 2>/dev/null && [ \"$1\" -le 20000000 ] 2>/dev/null; }; ")
         .append("bv_valid() { case \"$1\" in ''|*[!0-9]*) return 1;; esac; ")
         .append("if [ \"$1\" -ge 2000 ] 2>/dev/null && [ \"$1\" -le 25000 ] 2>/dev/null; then return 0; fi; ")
         .append("[ \"$1\" -ge 2000000 ] 2>/dev/null && [ \"$1\" -le 25000000 ] 2>/dev/null; }; ")
         .append("bp_valid() { case \"$1\" in ''|*[!0-9]*) return 1;; esac; ")
         .append("[ \"$1\" -ge 0 ] 2>/dev/null && [ \"$1\" -le 100 ] 2>/dev/null; }; ")
         .append("bat_uevent() { R=; while IFS= read -r U; do case \"$U\" in \"$2\"=*) R=${U#*=}; break;; esac; done < \"$1\" 2>/dev/null; return 0; }; ");
    }

    static String shellNeeds(String variable, int kind) {
        return "[ \"$" + variable + "\" = - ]" + (kind == 0
                ? " || [ \"$" + variable + "\" -eq 0 ] 2>/dev/null" : "");
    }

    static String shellSelect(String variable, int kind) {
        return (kind == 0 ? "bc_valid" : kind == 1 ? "bv_valid" : "bp_valid")
                + " \"$R\" && " + variable + "=$R; ";
    }

    static String shellRead(String path, int kind, boolean builtin) {
        if (path.endsWith("/uevent")) {
            String key = kind == 0 ? "POWER_SUPPLY_CURRENT_NOW"
                    : kind == 1 ? "POWER_SUPPLY_VOLTAGE_NOW" : "POWER_SUPPLY_CAPACITY";
            return "bat_uevent \"" + path + "\" " + key + "; ";
        }
        return builtin ? "rd \"" + path + "\"; " : "R=$(cat \"" + path + "\" 2>/dev/null); ";
    }

    private static void appendRead(StringBuilder s, String var, int kind, String path, boolean builtin) {
        s.append("if ").append(shellNeeds(var, kind)).append("; then ")
                .append(shellRead(path, kind, builtin))
                .append(shellSelect(var, kind)).append("fi; ");
    }

    static void appendLegacyShell(StringBuilder s, boolean current, boolean voltage, boolean capacity, boolean builtin) {
        appendShellFunctions(s);
        s.append("CURRENT=-; VOLTAGE=-; CAPACITY=-; ")
                .append("for P in /sys/class/power_supply/*; do [ -d \"$P\" ] || continue; ")
                .append(builtin ? "TYPE=; IFS= read -r TYPE < \"$P/type\" 2>/dev/null; "
                        : "TYPE=$(cat \"$P/type\" 2>/dev/null); ")
                .append("[ \"$TYPE\" = Battery ] || continue; ");
        if (current) appendRead(s, "CURRENT", 0, "$P/current_now", builtin);
        if (voltage) appendRead(s, "VOLTAGE", 1, "$P/voltage_now", builtin);
        if (capacity) appendRead(s, "CAPACITY", 2, "$P/capacity", builtin);
        s.append("if ! { ");
        boolean first = true;
        for (int k = 0; k < 3; k++) {
            if (!(k == 0 ? current : k == 1 ? voltage : capacity)) continue;
            if (!first) s.append(" || ");
            s.append(shellNeeds(k == 0 ? "CURRENT" : k == 1 ? "VOLTAGE" : "CAPACITY", k));
            first = false;
        }
        if (first) s.append("false");
        s.append("; }; then break; fi; done; B=/sys/class/power_supply/bms; ");
        if (current) appendRead(s, "CURRENT", 0, "$B/current_now", builtin);
        if (voltage) appendRead(s, "VOLTAGE", 1, "$B/voltage_now", builtin);
        if (capacity) appendRead(s, "CAPACITY", 2, "$B/capacity", builtin);
        if (current) for (String path : EXTRA_CURRENT) appendRead(s, "CURRENT", 0, path, builtin);
        if (voltage) for (String path : EXTRA_VOLTAGE) appendRead(s, "VOLTAGE", 1, path, builtin);
        if (capacity) for (String path : EXTRA_CAPACITY) appendRead(s, "CAPACITY", 2, path, builtin);
    }
}
