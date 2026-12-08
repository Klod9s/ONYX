package com.onyx.perfmonitor;

/** Demand-driven recovery; no independent reconnect loop. */
final class WirelessAdbRecoveryPolicy {
    static final long IDLE_GRACE_MS = 5000;
    static final long REATTACH_GRACE_MS = 5000;

    static boolean mayRecoverRetained(boolean activeOwner, long since, long now) {
        return activeOwner && since >= 0 && now >= since
                && now - since >= REATTACH_GRACE_MS;
    }

    static final long STABLE_MS = 10_000;
    private static final long[] RETRY_MS = {1000, 2000, 5000, 10000, 30000};
    private int failures;
    private long retryAt;

    boolean due(long now) { return now >= retryAt; }
    long failed(long now, long readySince) {
        if (readySince >= 0 && now - readySince >= STABLE_MS) failures = 0;
        long delay = RETRY_MS[Math.min(failures, RETRY_MS.length - 1)];
        failures = Math.min(failures + 1, RETRY_MS.length);
        retryAt = now + delay;
        return delay;
    }
    void reset() { failures = 0; retryAt = 0; }

    /** One discontinuity per unavailable interval, not one per fallback row.
     * A physical replacement between samples is also a discontinuity. */
    static final class RecordingGap {
        private boolean seenReady, unavailable;
        private Object lastTransport;
        void reset() { seenReady = false; unavailable = false; lastTransport = null; }
        boolean observe(boolean recording, boolean selected, Object transport) {
            if (!recording || !selected) { reset(); return false; }
            if (transport == null) {
                boolean gap = seenReady && !unavailable;
                unavailable = true;
                return gap;
            }
            boolean gap = seenReady && !unavailable && transport != lastTransport;
            seenReady = true;
            unavailable = false;
            lastTransport = transport;
            return gap;
        }
    }
}
