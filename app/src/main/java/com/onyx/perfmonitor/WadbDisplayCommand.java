package com.onyx.perfmonitor;

/** Fixed, read-only WADB display commands; no arbitrary shell syntax. */
final class WadbDisplayCommand {
    private WadbDisplayCommand() {}

    static boolean validId(String value) {
        if (value == null || value.isEmpty() || value.length() > 10) return false;
        for (int i = 0; i < value.length(); i++)
            if (value.charAt(i) < '0' || value.charAt(i) > '9') return false;
        try { return Integer.parseInt(value) >= 0; }
        catch (NumberFormatException invalid) { return false; }
    }

    static boolean valid(String command) {
        if (command == null) return false;
        if (command.startsWith("D:")) {
            int end = command.length() - 2;
            return end > 2 && command.charAt(end) == ':'
                    && (command.charAt(end + 1) == 'T' || command.charAt(end + 1) == 'F')
                    && validId(command.substring(2, end));
        }
        if (command.startsWith("WDFG\t")) {
            int end = command.length() - 3;
            return end > 5 && command.charAt(end) == '\t'
                    && command.charAt(end + 1) == 'W'
                    && "EQVW".indexOf(command.charAt(end + 2)) >= 0
                    && validId(command.substring(5, end));
        }
        if (command.startsWith("WDS\t")) return validId(command.substring(4));
        if (command.startsWith("WDC\t")) {
            int end = command.length() - 2;
            return end > 4 && command.charAt(end) == '\t'
                    && (command.charAt(end + 1) == '0' || command.charAt(end + 1) == '1')
                    && validId(command.substring(4, end));
        }
        return false;
    }

    private static int checked(int id) {
        if (id < 0) throw new IllegalArgumentException("Invalid display id or layer stack");
        return id;
    }

    static String foreground(int id, boolean fallback) {
        return "D:" + checked(id) + ":" + (fallback ? "F" : "T");
    }

    static String eventForeground(int id, String command) {
        String request = "WDFG\t" + checked(id) + "\t" + command;
        if (!valid(request)) throw new IllegalArgumentException("Invalid display event command");
        return request;
    }

    static String stack(int id) { return "WDS\t" + checked(id); }

    static String composition(int stack, boolean direct) {
        return "WDC\t" + checked(stack) + "\t" + (direct ? "1" : "0");
    }
}
