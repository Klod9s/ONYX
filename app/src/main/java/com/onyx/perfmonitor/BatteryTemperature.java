package com.onyx.perfmonitor;

/** Linux power_supply TEMP is in tenths of a degree Celsius. */
final class BatteryTemperature {
    static final String PATH = "/sys/class/power_supply/battery/temp";
    static final String UEVENT = "/sys/class/power_supply/battery/uevent";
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

    // Same battery power_supply and same ABI units, not a guessed thermal zone.
    // Only read the larger uevent node when the scalar node is unavailable.
    static String read(ProfiledMetricsReader.Files files) {
        String raw = files.firstLine(PATH);
        if (parseTenths(raw) >= 0) return raw;
        return fromUevent(files.whole(UEVENT));
    }

    static String fromUevent(String raw) {
        if (raw == null) return "-";
        final String key = "POWER_SUPPLY_TEMP=";
        int start = 0;
        while (start < raw.length()) {
            int end = raw.indexOf('\n', start);
            if (end < 0) end = raw.length();
            if (raw.startsWith(key, start)) {
                String value = raw.substring(start + key.length(), end).trim();
                if (parseTenths(value) >= 0) return value;
            }
            start = end + 1;
        }
        return "-";
    }

    static double parseReply(String reply) {
        if (reply == null) return -1;
        int start = reply.indexOf(MARKER);
        if (start < 0 || (start > 0 && reply.charAt(start - 1) != '\n')) return -1;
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
        out.append("echo __BATTERY_TEMP__; ");
        appendShellValue(out);
    }

    static void appendShellValue(StringBuilder out) {
        // Builtins only. Same scalar-first policy as the Java reader.
        out.append("bt_valid() { case \"$1\" in ''|*[!0-9]*|?????*) return 1;; esac; ")
                .append("[ \"$1\" -le 1000 ] 2>/dev/null; }; ")
                .append("BT=; { IFS= read -r BT < '").append(PATH).append("'; } 2>/dev/null; ")
                .append("if ! bt_valid \"$BT\"; then BT=-; { while IFS= read -r BT_LINE || [ -n \"$BT_LINE\" ]; do ")
                .append("case \"$BT_LINE\" in POWER_SUPPLY_TEMP=*) BT_RAW=${BT_LINE#POWER_SUPPLY_TEMP=}; ")
                .append("if bt_valid \"$BT_RAW\"; then BT=$BT_RAW; break; fi;; esac; ")
                .append("done < '").append(UEVENT).append("'; } 2>/dev/null; fi; echo \"$BT\"; ");
    }
}
