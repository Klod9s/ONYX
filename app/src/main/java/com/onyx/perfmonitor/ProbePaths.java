package com.onyx.perfmonitor;

import java.util.regex.Pattern;

/**
 * Safety rules for every path the hardware scan and the profiled readers touch.
 * The scan is strictly read-only: only plain /sys paths and /proc/stat are
 * accepted, and nothing here can be turned into a write or a command.
 */
final class ProbePaths {
    // Characters that appear in real sysfs paths. No quotes, spaces, shell
    // metacharacters or backslashes, so a path is always safe inside '...'.
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9_./,@+:-]+");
    private static final int MAX_LENGTH = 300;

    private ProbePaths() {
    }

    static boolean isSafe(String path) {
        if (path == null || path.length() > MAX_LENGTH) return false;
        if (!"/proc/stat".equals(path) && !GpuFrequency.allowedProc(path) && !path.startsWith("/sys/")) return false;
        return SAFE.matcher(path).matches() && !path.contains("..");
    }

    static String join(String dir, String name) {
        return dir.endsWith("/") ? dir + name : dir + "/" + name;
    }
}
