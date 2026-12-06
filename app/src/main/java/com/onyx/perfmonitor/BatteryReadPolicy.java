package com.onyx.perfmonitor;

/** Shared read-only battery candidate validation. Current is signed microamps;
 * voltage is microvolts. Vendor unit discovery belongs in a later patch. */
final class BatteryReadPolicy {
    private BatteryReadPolicy() {}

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
            if (kind == 0 && validCurrent(n) || kind == 1 && validVoltage(n)
                    || kind == 2 && n >= 0 && n <= 100) return Long.toString(n);
        } catch (NumberFormatException ignored) {}
        return previous;
    }

    // Numeric validation uses shell builtins, not a process per candidate.
    static void appendShellFunctions(StringBuilder s) {
        s.append("bc_valid() { case \"$1\" in ''|*[!0-9-]*) return 1;; esac; ")
         .append("[ \"$1\" -ge -20000000 ] 2>/dev/null && [ \"$1\" -le 20000000 ] 2>/dev/null; }; ")
         .append("bv_valid() { case \"$1\" in ''|*[!0-9]*) return 1;; esac; ")
         .append("[ \"$1\" -ge 2000000 ] 2>/dev/null && [ \"$1\" -le 25000000 ] 2>/dev/null; }; ")
         .append("bp_valid() { case \"$1\" in ''|*[!0-9]*) return 1;; esac; ")
         .append("[ \"$1\" -ge 0 ] 2>/dev/null && [ \"$1\" -le 100 ] 2>/dev/null; }; ");
    }

    static String shellNeeds(String variable, int kind) {
        return "[ \"$" + variable + "\" = - ]" + (kind == 0
                ? " || [ \"$" + variable + "\" -eq 0 ] 2>/dev/null" : "");
    }

    static String shellSelect(String variable, int kind) {
        return (kind == 0 ? "bc_valid" : kind == 1 ? "bv_valid" : "bp_valid")
                + " \"$R\" && " + variable + "=$R; ";
    }

    private static void appendRead(StringBuilder s, String var, int kind, String path, boolean builtin) {
        s.append("if ").append(shellNeeds(var, kind)).append("; then ")
                .append(builtin ? "rd \"" + path + "\"; " : "R=$(cat \"" + path + "\" 2>/dev/null); ")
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
        if (current) {
            appendRead(s, "CURRENT", 0, "/sys/class/power_supply/battery/batt_current_ua_now", builtin);
            appendRead(s, "CURRENT", 0, "/sys/class/power_supply/battery/current_avg", builtin);
        }
    }
}
