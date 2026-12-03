package com.onyx.perfmonitor;

import java.util.function.Consumer;
import java.util.regex.Pattern;

/** One gate per access mode, used under the foreground lookup lock. */
final class ExperimentalForegroundTransport {
    static final String PREF = "experimental_binder_foreground";
    private static final long RECHECK_MS = 60_000;
    private static final long RETRY_MS = 30_000;
    private static final long TRANSITION_RETRY_MS = 2_000;
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+");
    interface Read { String get() throws Exception; }

    private final Consumer<String> log;
    private Object source;
    private String verified = "";
    private long verifiedAt;
    private long retryAt;
    private int failures;

    ExperimentalForegroundTransport(Consumer<String> log) { this.log = log; }

    String read(boolean enabled, Object connection, long now, Read direct, Read legacy) {
        if (!enabled || connection == null) {
            reset(null);
            return readSafely(legacy);
        }
        if (source != connection) reset(connection);
        if (now < retryAt) return readSafely(legacy);

        String candidate = readSafely(direct);
        if (Thread.currentThread().isInterrupted()) return "";
        boolean valid = valid(candidate);
        if (valid && candidate.equals(verified)
                && now >= verifiedAt && now - verifiedAt < RECHECK_MS) return candidate;

        String baseline = readSafely(legacy);
        if (Thread.currentThread().isInterrupted()) return "";
        if (valid && candidate.equals(baseline)) {
            boolean first = verified.isEmpty();
            verified = candidate;
            verifiedAt = now;
            failures = 0;
            retryAt = 0;
            if (first) log.accept("Verified direct Binder foreground lookup; using it");
            return baseline;
        }

        verified = "";
        // A genuine service error deserves a cooldown. Ordinary app transitions
        // or divergent focus/resumed results retain the legacy answer and retry.
        if (!valid && candidate != null
                && candidate.startsWith(ExperimentalLatencyTransport.ERROR_PREFIX)) {
            failures++;
            log.accept(candidate.substring(ExperimentalLatencyTransport.ERROR_PREFIX.length())
                    + "; using dumpsys (" + failures + "/3)");
            retryAt = now + (failures >= 3 ? RETRY_MS : TRANSITION_RETRY_MS);
            if (failures >= 3) failures = 0;
        } else {
            failures++;
            retryAt = now + (failures >= 3 ? RETRY_MS : TRANSITION_RETRY_MS);
            if (failures >= 3) {
                log.accept("Foreground results unavailable or different; using dumpsys for 30s");
                failures = 0;
            }
        }
        return baseline;
    }

    private void reset(Object connection) {
        source = connection;
        verified = "";
        verifiedAt = 0;
        retryAt = 0;
        failures = 0;
    }

    private static boolean valid(String value) {
        return value != null && PACKAGE.matcher(value).matches();
    }

    private static String readSafely(Read read) {
        try {
            String out = read.get();
            return out == null ? "" : out.trim();
        } catch (Exception | LinkageError e) {
            return "";
        }
    }
}
