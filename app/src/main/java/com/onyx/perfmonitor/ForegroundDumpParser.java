package com.onyx.perfmonitor;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Preserve the original grep ordering and root window-focus vs Shizuku resumed-activity choice. */
final class ForegroundDumpParser {
    private static final Pattern COMPONENT = Pattern.compile(
            "([A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+)/[A-Za-z0-9_.$]+");
    private static final Pattern ROOT_FOCUS = Pattern.compile(
            "mCurrentFocus=Window[^\\r\\n]*?\\s+u[0-9]+\\s+([A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+)/");

    private ForegroundDumpParser() {}

    static String parse(String dump, boolean rootFocus) {
        if (dump == null || dump.isEmpty()) return "";
        int length = dump.length();
        for (int start = 0; start < length;) {
            int end = dump.indexOf('\n', start);
            if (end < 0) end = length;
            if (rootFocus) {
                String line = dump.substring(start, end);
                if (line.contains("mCurrentFocus=Window")) {
                    Matcher matcher = ROOT_FOCUS.matcher(line);
                    // Match grep -m 1: don't skip a malformed first focus line.
                    return matcher.find() ? matcher.group(1) : "";
                }
            } else {
                String line = dump.substring(start, end);
                if (line.contains("ResumedActivity") || line.contains("mFocusedApp")) {
                    Matcher matcher = COMPONENT.matcher(line);
                    if (matcher.find()) return matcher.group(1);
                }
            }
            start = end + 1;
        }
        return "";
    }

}
