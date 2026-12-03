package com.onyx.perfmonitor;

import java.util.function.Consumer;

/** Verify the experimental transport against the existing command before using it. */
final class ExperimentalLatencyTransport {
    static final String PREF = "experimental_binder_fps";
    private static final int MAX_FAILURES = 3;
    interface Read { String get() throws Exception; }

    private final LatencyTimestampBuffer candidate = new LatencyTimestampBuffer();
    private final LatencyTimestampBuffer reference = new LatencyTimestampBuffer();
    private final Consumer<String> log;
    private String verifiedLayer = "";
    private int failures;
    private boolean enabledLast;

    ExperimentalLatencyTransport(Consumer<String> log) { this.log = log; }

    String read(boolean enabled, String layer, Read direct, Read legacy) throws Exception {
        if (!enabled) {
            if (enabledLast) {
                verifiedLayer = "";
                failures = 0;
            }
            enabledLast = false;
            return legacy.get();
        }
        enabledLast = true;
        if (failures >= MAX_FAILURES) return legacy.get();

        String raw = null;
        try { raw = direct.get(); } catch (Exception | LinkageError ignored) {}
        if (!valid(raw, candidate)) {
            failed("invalid or unavailable direct dump");
            return legacy.get();
        }

        if (layer.equals(verifiedLayer)) {
            failures = 0;
            return raw;
        }

        // Both reads are from the same rolling buffer, not necessarily at the same
        // instant. Compare exact shared presentation timestamps and refresh period.
        String baseline = legacy.get();
        if (valid(baseline, reference) && overlap(candidate, reference)
                && Math.abs(candidate.refreshPeriodMs - reference.refreshPeriodMs) < 0.001) {
            verifiedLayer = layer;
            failures = 0;
            log.accept("Verified direct Binder latency; using it for this layer");
        } else {
            failed("timestamp/refresh validation failed");
        }
        // Keep the established output for the comparison sample itself.
        return baseline;
    }

    private void failed(String reason) {
        verifiedLayer = "";
        failures++;
        log.accept(reason + "; using dumpsys (" + failures + "/" + MAX_FAILURES + ")");
        if (failures >= MAX_FAILURES)
            log.accept("Experimental Binder latency suspended; toggle off/on or restart monitoring to retry");
    }

    private static boolean valid(String raw, LatencyTimestampBuffer buffer) {
        if (raw == null || raw.isEmpty() || raw.contains("permission") || raw.contains("does not exist"))
            return false;
        buffer.parse(raw);
        return buffer.size >= 2 && buffer.refreshPeriodMs > 0
                && buffer.values[0] < buffer.values[buffer.size - 1];
    }

    private static boolean overlap(LatencyTimestampBuffer a, LatencyTimestampBuffer b) {
        int i = 0, j = 0, shared = 0;
        long last = -1;
        while (i < a.size && j < b.size) {
            long x = a.values[i], y = b.values[j];
            if (x == y) {
                if (x != last) {
                    last = x;
                    if (++shared >= 2) return true;
                }
                i++; j++;
            } else if (x < y) i++;
            else j++;
        }
        return false;
    }
}
