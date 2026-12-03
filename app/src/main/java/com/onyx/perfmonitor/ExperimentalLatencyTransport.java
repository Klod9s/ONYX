package com.onyx.perfmonitor;

import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Verify the experimental transport against the existing command before using it. */
final class ExperimentalLatencyTransport {
    static final String PREF = "experimental_binder_fps";
    static final String ERROR_PREFIX = "__ONYX_BINDER_ERROR__:";
    private static final int MAX_FAILURES = 3;
    private static final long RETRY_MS = 30_000;
    private static final long SPARSE_RETRY_MS = 2_000;
    interface Read { String get() throws Exception; }

    private final LatencyTimestampBuffer candidate = new LatencyTimestampBuffer();
    private final LatencyTimestampBuffer reference = new LatencyTimestampBuffer();
    private final Consumer<String> log;
    private final LongSupplier clock;
    private String currentLayer = "";
    private boolean verified;
    private int failures;
    private boolean enabledLast;
    private long retryAt;

    ExperimentalLatencyTransport(Consumer<String> log) {
        this(log, () -> android.os.SystemClock.elapsedRealtime());
    }

    ExperimentalLatencyTransport(Consumer<String> log, LongSupplier clock) {
        this.log = log;
        this.clock = clock;
    }

    String read(boolean enabled, String layer, Read direct, Read legacy) throws Exception {
        if (!enabled) {
            if (enabledLast) reset("");
            enabledLast = false;
            return legacy.get();
        }
        enabledLast = true;
        if (!layer.equals(currentLayer)) reset(layer);
        long now = clock.getAsLong();
        if (now < retryAt) return legacy.get();
        if (failures >= MAX_FAILURES) failures = 0;

        String raw;
        try { raw = direct.get(); }
        catch (Exception | LinkageError error) { raw = ERROR_PREFIX + error.getClass().getSimpleName(); }
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        String directError = error(raw);
        boolean directFrames = directError == null && valid(raw, candidate);
        if (directFrames && verified) {
            failures = 0;
            return raw;
        }

        // Only diagnose a latency-data mismatch if dumpsys itself has enough data.
        // New, removed and idle layers often lack usable timestamps on BOTH paths.
        String baseline = legacy.get();
        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
        if (!valid(baseline, reference)) {
            retryAt = now + SPARSE_RETRY_MS;
            if (directError != null) {
                // Actual transport errors still count even when a layer is idle.
                failed(directError, now);
            }
            return baseline;
        }

        if (directFrames && overlap(candidate, reference)
                && Math.abs(candidate.refreshPeriodMs - reference.refreshPeriodMs) < 0.001) {
            verified = true;
            failures = 0;
            retryAt = 0;
            log.accept("Verified direct Binder latency; using it for this layer");
        } else {
            failed(directError != null ? directError
                    : directFrames ? "timestamp/refresh validation failed"
                    : "direct dump lacks valid timestamps while dumpsys has data", now);
        }
        return baseline;
    }

    private void reset(String layer) {
        currentLayer = layer;
        verified = false;
        failures = 0;
        retryAt = 0;
    }

    private void failed(String reason, long now) {
        verified = false;
        failures++;
        log.accept(reason + "; using dumpsys (" + failures + "/" + MAX_FAILURES + ")");
        if (failures >= MAX_FAILURES) {
            retryAt = now + RETRY_MS;
            log.accept("Experimental Binder latency cooling down for 30s; retries automatically");
        }
    }

    private static String error(String raw) {
        if (raw == null) return "direct transport returned null";
        if (raw.trim().startsWith(ERROR_PREFIX)) return raw.trim().substring(ERROR_PREFIX.length());
        if (raw.contains("permission")) return "direct dump permission denied";
        return null;
    }

    private static boolean valid(String raw, LatencyTimestampBuffer buffer) {
        if (raw == null || raw.trim().isEmpty() || raw.contains("permission")
                || raw.contains("does not exist") || raw.contains(ERROR_PREFIX)) return false;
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
