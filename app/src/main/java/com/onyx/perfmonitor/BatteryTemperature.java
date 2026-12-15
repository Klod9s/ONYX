package com.onyx.perfmonitor;

/** Linux power_supply TEMP is in tenths of a degree Celsius. */
final class BatteryTemperature {
    static final String PATH = "/sys/class/power_supply/battery/temp";
    private static final String MARKER = "__BATTERY_TEMP__\n";
    private BatteryTemperature() {}

    static double parseTenths(String raw) {
        if (raw == null) return -1;
        raw = raw.trim();
        if (raw.isEmpty() || raw.length() > 4) return -1;
        int tenths = 0;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c < '0' || c > '9') return -1;
            tenths = tenths * 10 + c - '0';
        }
        return tenths <= 1000 ? tenths / 10.0 : -1;
    }

    static double parseReply(String reply) {
        if (reply == null) return -1;
        int start = reply.indexOf(MARKER);
        if (start < 0) return -1;
        start += MARKER.length();
        int end = reply.indexOf('\n', start);
        return end < 0 ? -1 : parseTenths(reply.substring(start, end));
    }

    static double prefer(double sysfs, double android) {
        return sysfs >= 0 && sysfs <= 100 ? sysfs : android;
    }

    static void append(StringBuilder out, String raw) {
        out.append(MARKER);
        // Do not allow a malformed node to introduce protocol markers.
        out.append(parseTenths(raw) >= 0 ? raw.trim() : "-").append('\n');
    }

    static void appendShell(StringBuilder out) {
        // Builtins only, no subprocess. Keep the three-field battery block unchanged.
        out.append("echo __BATTERY_TEMP__; BT=; { IFS= read -r BT < '")
                .append(PATH).append("'; } 2>/dev/null; ")
                .append("case \"$BT\" in ''|*[!0-9]*) echo -;; *) echo \"$BT\";; esac; ");
    }
}
