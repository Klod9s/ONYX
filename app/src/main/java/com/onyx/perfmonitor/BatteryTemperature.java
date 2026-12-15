package com.onyx.perfmonitor;

/** Linux power_supply TEMP is in tenths of a degree Celsius. */
final class BatteryTemperature {
    static final String PATH = "/sys/class/power_supply/battery/temp";
    static final String UEVENT = "/sys/class/power_supply/battery/uevent";
    static final String THERMAL_ROOT = "/sys/class/thermal/";
    static final long RETRY_MS = 60_000;
    private static final int MAX_ZONES = 512;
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

    static boolean isBatteryType(String type) {
        return type != null && "battery".equalsIgnoreCase(type.trim());
    }

    private static boolean zoneName(String name) {
        if (name == null || !name.startsWith("thermal_zone")
                || name.length() <= 12 || name.length() > 18) return false;
        for (int i = 12; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    static boolean zonePath(String path) {
        return path != null && path.length() > THERMAL_ROOT.length() + 5
                && path.startsWith(THERMAL_ROOT) && path.endsWith("/temp")
                && zoneName(path.substring(THERMAL_ROOT.length(), path.length() - 5));
    }

    static String fromThermal(String raw, String path) {
        if (!zonePath(path) || raw == null) return "-";
        raw = raw.trim();
        if (raw.isEmpty() || raw.length() > 6) return "-";
        int milli = 0;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c < '0' || c > '9') return "-";
            milli = milli * 10 + c - '0';
        }
        if (milli > 100_000) return "-";
        return ((milli + 50) / 100) + " " + path;
    }

    static String zoneOfValue(String value) {
        if (value == null) return "";
        int space = value.indexOf(' ');
        if (space < 0) return "";
        String path = value.substring(space + 1);
        return zonePath(path) && parseTenths(value.substring(0, space)) >= 0 ? path : "";
    }

    static double parseValue(String value) {
        if (value == null) return -1;
        value = value.trim();
        int space = value.indexOf(' ');
        if (space < 0) return parseTenths(value);
        return zoneOfValue(value).isEmpty() ? -1 : parseTenths(value.substring(0, space));
    }

    /**
     * Process-local acquisition cache. A working scalar is always read fresh.
     * On restricted devices retry the higher-priority paths only once a minute;
     * the selected exact battery zone is read at the usual sampling cadence.
     */
    static final class Reader {
        private String thermalPath;
        private long primaryRetryAt = -1, zoneRetryAt = -1;
        private boolean tryUevent;

        synchronized String read(ProfiledMetricsReader.Files files, long now) {
            if (primaryRetryAt < 0 || now >= primaryRetryAt) {
                String raw = files.firstLine(PATH);
                if (parseTenths(raw) >= 0) {
                    primaryRetryAt = -1;
                    return raw;
                }
                primaryRetryAt = now + RETRY_MS;
                tryUevent = true;
            }
            if (tryUevent) {
                String raw = fromUevent(files.whole(UEVENT));
                if (parseTenths(raw) >= 0) return raw;
                tryUevent = false;
            }
            if (thermalPath != null) {
                if (now >= zoneRetryAt) {
                    if (!isBatteryType(files.firstLine(typePath(thermalPath)))) thermalPath = null;
                    else zoneRetryAt = now + RETRY_MS;
                }
                if (thermalPath != null) {
                    String raw = fromThermal(files.firstLine(thermalPath), thermalPath);
                    if (parseValue(raw) >= 0) return raw;
                    thermalPath = null;
                    zoneRetryAt = -1;
                }
            }
            if (zoneRetryAt >= 0 && now < zoneRetryAt) return "-";
            zoneRetryAt = now + RETRY_MS;
            String[] names;
            try {
                names = files.thermalZoneNames();
            } catch (SecurityException ignored) {
                return "-";
            }
            if (names == null) return "-";
            java.util.Arrays.sort(names, java.util.Comparator.nullsLast(java.util.Comparator.naturalOrder()));
            int checked = 0;
            for (String name : names) {
                if (!zoneName(name)) continue;
                if (++checked > MAX_ZONES) break;
                String path = THERMAL_ROOT + name + "/temp";
                if (!isBatteryType(files.firstLine(typePath(path)))) continue;
                String raw = fromThermal(files.firstLine(path), path);
                if (parseValue(raw) >= 0) {
                    thermalPath = path;
                    return raw;
                }
            }
            return "-";
        }

        private static String typePath(String temp) {
            return temp.substring(0, temp.length() - 4) + "type";
        }
    }

    /** Rare root-shell fallback: cache the selected path, never a sensor value. */
    static final class ShellCache {
        private String path = "";
        private long scanAt = -1;

        String plan(long now) {
            if (!path.isEmpty()) return path;
            if (scanAt >= 0 && now < scanAt) return "";
            scanAt = now + RETRY_MS;
            return "*";
        }

        void accept(String value) {
            String zone = zoneOfValue(value);
            if (!zone.isEmpty()) {
                path = zone;
            } else if (parseValue(value) >= 0 || !path.isEmpty()) {
                clear();
            }
        }

        void clear() {
            path = "";
            scanAt = -1;
        }
    }

    static String replyValue(String reply) {
        if (reply == null) return "-";
        int start = reply.indexOf(MARKER);
        if (start < 0 || (start > 0 && reply.charAt(start - 1) != '\n')) return "-";
        start += MARKER.length();
        int end = reply.indexOf('\n', start);
        return end < 0 ? "-" : reply.substring(start, end);
    }

    static double parseReply(String reply) {
        return parseValue(replyValue(reply));
    }

    static double prefer(double sysfs, double android) {
        return sysfs >= 0 && sysfs <= 100 ? sysfs : android;
    }

    static void append(StringBuilder out, String raw) {
        out.append(MARKER);
        // Do not allow a malformed node to introduce protocol markers.
        out.append(parseValue(raw) >= 0 ? raw.trim() : "-").append('\n');
    }

    static void appendShell(StringBuilder out) {
        appendShell(out, "*");
    }

    static void appendShell(StringBuilder out, String zonePlan) {
        out.append("echo __BATTERY_TEMP__; ");
        appendShellValue(out, zonePlan);
    }

    static void appendShellValue(StringBuilder out, String zonePlan) {
        // Builtins only. Same scalar-first policy as the Java reader.
        out.append("bt_valid() { case \"$1\" in ''|*[!0-9]*|?????*) return 1;; esac; ")
                .append("[ \"$1\" -le 1000 ] 2>/dev/null; }; ")
                .append("BT=; { IFS= read -r BT < '").append(PATH).append("'; } 2>/dev/null; ")
                .append("if ! bt_valid \"$BT\"; then BT=-; { while IFS= read -r BT_LINE || [ -n \"$BT_LINE\" ]; do ")
                .append("case \"$BT_LINE\" in POWER_SUPPLY_TEMP=*) BT_RAW=${BT_LINE#POWER_SUPPLY_TEMP=}; ")
                .append("if bt_valid \"$BT_RAW\"; then BT=$BT_RAW; break; fi;; esac; ")
                .append("done < '").append(UEVENT).append("'; } 2>/dev/null; fi; ");
        if ("*".equals(zonePlan) || zonePath(zonePlan)) {
            // Exact type only. Builtins only; never fork cat/grep/dumpsys.
            out.append("bt_zone() { BT_TYPE=; BT_MILLI=; ")
                    .append("{ IFS= read -r BT_TYPE < \"$1/type\"; } 2>/dev/null; ")
                    .append("case \"$BT_TYPE\" in [bB][aA][tT][tT][eE][rR][yY]) ;; *) return 1;; esac; ")
                    .append("{ IFS= read -r BT_MILLI < \"$1/temp\"; } 2>/dev/null; ")
                    .append("case \"$BT_MILLI\" in ''|*[!0-9]*|???????*) return 1;; esac; ")
                    .append("[ \"$BT_MILLI\" -le 100000 ] 2>/dev/null || return 1; ")
                    .append("while [ \"${BT_MILLI#0}\" != \"$BT_MILLI\" ]; do BT_MILLI=${BT_MILLI#0}; done; ")
                    .append("BT_MILLI=${BT_MILLI:-0}; BT=\"$(((BT_MILLI + 50) / 100)) $1/temp\"; return 0; }; ")
                    .append("if ! bt_valid \"$BT\"; then ");
            if ("*".equals(zonePlan)) {
                out.append("BT_COUNT=0; for BT_DIR in /sys/class/thermal/thermal_zone*; do ")
                        .append("BT_ID=${BT_DIR##*thermal_zone}; case \"$BT_ID\" in ''|*[!0-9]*|???????*) continue;; esac; ")
                        .append("BT_COUNT=$((BT_COUNT + 1)); [ \"$BT_COUNT\" -le 512 ] || break; ")
                        .append("bt_zone \"$BT_DIR\" && break; done; ");
            } else {
                out.append("bt_zone '").append(zonePlan, 0, zonePlan.length() - 5).append("' || :; ");
            }
            out.append("fi; ");
        }
        out.append("echo \"$BT\"; ");
    }
}
