package com.onyx.perfmonitor;

import java.util.function.Consumer;
import java.util.regex.Pattern;

/** One gate per access mode, used under the foreground lookup lock. */
final class ExperimentalForegroundTransport {
    static final String PREF = "experimental_binder_foreground";
    private static final long DEFAULT_RECHECK_MS = 60_000;
    // Task focus can differ from actual window focus (e.g. notification shade).
    static final long ROOT_TASK_RECHECK_MS = 5_000;
    static final long SHIZUKU_TASK_RECHECK_MS = 10_000;
    private static final long RETRY_MS = 30_000;
    private static final long TRANSITION_RETRY_MS = 2_000;
    private static final long BUSY_RETRY_MS = 500;
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+");
    interface Read { String get() throws Exception; }
    // Unwind nested foreground gates without recording a mismatch, forcing
    // a fallback, or interrupting the sampling worker.
    static final class Obsolete extends RuntimeException { }
    // WADB window-focus only. A reuse is not a new independent verification.
    interface HandoffProof {
        boolean reuse(String candidate, long now);
        void verified(String candidate, long now);
        void invalidate();
    }

    private final Consumer<String> log;
    private final long recheckMs;
    private final String transportName;
    private final String fallbackName;
    private Object source;
    private String verified = "";
    private long verifiedAt;
    private long retryAt;
    private long eventRetryAt;
    private int failures;
    private boolean forceNext;

    ExperimentalForegroundTransport(Consumer<String> log) {
        this(log, DEFAULT_RECHECK_MS, "direct Binder", "dumpsys");
    }

    ExperimentalForegroundTransport(Consumer<String> log, long recheckMs,
                                    String transportName, String fallbackName) {
        this.log = log;
        this.recheckMs = recheckMs;
        this.transportName = transportName;
        this.fallbackName = fallbackName;
    }

    String read(boolean enabled, Object connection, long now, Read direct, Read legacy) {
        return read(enabled, connection, now, direct, direct, legacy);
    }

    // Eager results are provisional. The normal worker owns cross-checks,
    // cooldowns and recovery. Never generate a dump from this fast path.
    String readEager(boolean enabled, Object connection, long now, Read direct) {
        if (!enabled || connection == null || source != connection || forceNext
                || now < retryAt || verified.isEmpty() || now < verifiedAt
                || now - verifiedAt >= recheckMs) return "";
        String candidate = readSafely(direct);
        if (Thread.currentThread().isInterrupted()) return "";
        if (valid(candidate)) return candidate;
        if (busy(candidate)) {
            forceNext = true;
            retryAt = now + BUSY_RETRY_MS;
            return "";
        }
        forceNext = true;
        verified = "";
        log.accept("Eager " + transportName + " unavailable; deferring to regular verification");
        return "";
    }

    String read(boolean enabled, Object connection, long now, Read direct, Read fresh, Read legacy) {
        return read(enabled, connection, now, direct, fresh, legacy, null);
    }

    String read(boolean enabled, Object connection, long now, Read direct, Read fresh, Read legacy,
                HandoffProof handoff) {
        if (!enabled || connection == null) {
            if (handoff != null) handoff.invalidate();
            reset(null);
            return legacyPackage(legacy);
        }
        if (source != connection) reset(connection);
        if (now < retryAt) return legacyPackage(legacy);

        String candidate = readSafely(forceNext ? fresh : direct);
        if (Thread.currentThread().isInterrupted()) return "";
        boolean valid = valid(candidate);
        if (!forceNext && valid && candidate.equals(verified)
                && now >= verifiedAt && now - verifiedAt < recheckMs) return candidate;

        // Caller requires two fresh, agreeing sources and an exact recent
        // audit from a different live owner. Do not seed local verification.
        if (valid && handoff != null && handoff.reuse(candidate, now)) return candidate;

        String baseline = legacyPackage(legacy);
        if (Thread.currentThread().isInterrupted()) return "";
        if (valid && candidate.equals(baseline)) {
            boolean first = verified.isEmpty();
            verified = candidate;
            forceNext = false;
            verifiedAt = now;
            failures = 0;
            retryAt = 0;
            eventRetryAt = 0;
            if (handoff != null) handoff.verified(candidate, now);
            if (first) log.accept("Verified " + transportName + " foreground lookup; using it");
            return baseline;
        }

        if (handoff != null) handoff.invalidate();
        if (busy(candidate)) {
            // An outstanding query is still running. Do not count an
            // admission rejection toward a 30-second transport cooldown.
            forceNext = true;
            retryAt = now + BUSY_RETRY_MS;
            return baseline;
        }

        verified = "";
        forceNext = true;
        // A genuine service error deserves a cooldown. Ordinary app transitions
        // or divergent focus/resumed results retain the legacy answer and retry.
        if (!valid && candidate != null
                && candidate.startsWith(ExperimentalLatencyTransport.ERROR_PREFIX)) {
            failures++;
            log.accept(candidate.substring(ExperimentalLatencyTransport.ERROR_PREFIX.length())
                    + "; using " + fallbackName + " (" + failures + "/3)");
            retryAt = now + (failures >= 3 ? RETRY_MS : TRANSITION_RETRY_MS);
            if (failures >= 3) failures = 0;
        } else {
            failures++;
            retryAt = now + (failures >= 3 ? RETRY_MS : TRANSITION_RETRY_MS);
            if (failures >= 3) {
                log.accept(transportName + " foreground results unavailable or different; using "
                        + fallbackName + " for 30s");
                failures = 0;
            }
        }
        return baseline;
    }

    /** A hidden Root profile may otherwise wait for the next periodic verification.
     * Only revalidate an existing connection outside its failure cooldown.
     * This path is event-triggered and never changes the periodic schedule. */
    boolean needsEventVerification(Object connection, long now) {
        return connection != null && source == connection && now >= retryAt && now >= eventRetryAt
                && (forceNext || verified.isEmpty() || now < verifiedAt
                    || now - verifiedAt >= recheckMs);
    }

    /** Verify a fresh task against independent window focus, without shell fallback.
     * Failed verification leaves the regular worker responsible for recovery. */
    String verifyFromEvent(Object connection, long now, Read fresh, Read window) {
        if (!needsEventVerification(connection, now)) return "";
        String candidate = readSafely(fresh);
        if (Thread.currentThread().isInterrupted() || !valid(candidate)) {
            if (!Thread.currentThread().isInterrupted()) eventRetryAt = now + BUSY_RETRY_MS;
            return "";
        }
        String baseline = legacyPackage(window);
        if (Thread.currentThread().isInterrupted()) return "";
        if (!candidate.equals(baseline)) {
            // Do not publish a conflicting task or start a long cooldown here.
            // The regular worker will do the full verification and fallback.
            forceNext = true;
            eventRetryAt = now + BUSY_RETRY_MS;
            return "";
        }
        verified = candidate;
        verifiedAt = now;
        forceNext = false;
        retryAt = 0;
        eventRetryAt = 0;
        failures = 0;
        return candidate;
    }

    // Called under the engine foreground lookup lock after independent recovery.
    void invalidate() {
        verified = "";
        verifiedAt = 0;
        retryAt = 0;
        eventRetryAt = 0;
        failures = 0;
        forceNext = true;
    }

    private void reset(Object connection) {
        source = connection;
        forceNext = false;
        verified = "";
        verifiedAt = 0;
        retryAt = 0;
        eventRetryAt = 0;
        failures = 0;
    }

    private static boolean busy(String value) {
        return (ExperimentalLatencyTransport.ERROR_PREFIX + "previous structured query still busy").equals(value)
                || (ExperimentalLatencyTransport.ERROR_PREFIX + "previous foreground helper query still busy").equals(value);
    }

    private static boolean valid(String value) {
        return value != null && PACKAGE.matcher(value).matches();
    }

    private static String legacyPackage(Read read) {
        String result = readSafely(read);
        return valid(result) ? result : "";
    }

    private static String readSafely(Read read) {
        try {
            String out = read.get();
            return out == null ? "" : out.trim();
        } catch (Obsolete obsolete) {
            throw obsolete;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return "";
        } catch (Exception | LinkageError e) {
            return ExperimentalLatencyTransport.ERROR_PREFIX + e.getClass().getSimpleName();
        }
    }
}
