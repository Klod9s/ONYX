package com.onyx.perfmonitor;

/**
 * Encodes and validates the one-line summary shown on each saved-session card
 * ("12.3 min  ·  avg 118 FPS  ·  -4% battery") so it can be stored between app
 * launches instead of re-parsing every CSV each time the Sessions tab opens.
 *
 * A stored value is only reused when the file's modified time and size still
 * match, and when it was written by the current format version. Anything else
 * (missing, malformed, stale, older format) is treated as a cache miss and the
 * summary is simply recomputed, so a bad entry can never show wrong data.
 */
final class SessionStatsCache {

    static final String PREFS_NAME = "session_stats";

    /** Version 3 also invalidates recovered cards computed by the physical-line scanner. */
    private static final String VERSION = "v3";

    private SessionStatsCache() {
    }

    static String encode(long lastModifiedMs, long lengthBytes, String line) {
        return VERSION + "|" + lastModifiedMs + "|" + lengthBytes + "|" + line;
    }

    /** Returns the cached summary, or null when it must be recomputed. */
    static String decode(String stored, long lastModifiedMs, long lengthBytes) {
        if (stored == null) return null;

        String[] parts = stored.split("\\|", 4);
        if (parts.length != 4 || !VERSION.equals(parts[0])) return null;

        try {
            if (Long.parseLong(parts[1]) != lastModifiedMs
                    || Long.parseLong(parts[2]) != lengthBytes) {
                return null;
            }
        } catch (NumberFormatException e) {
            return null;
        }

        return parts[3].isEmpty() ? null : parts[3];
    }
}
