package com.onyx.perfmonitor;

/** Demand epochs distinguish an in-flight probe from a later resume, even for the same app. */
final class FpsDemandState {
    static final long IDLE_RETENTION_MS = 15_000;
    static final long SAMPLE_LEASE_MS = 3_000;

    static final class Snapshot {
        final boolean needed;
        final long idleSince;
        Snapshot(boolean needed, long idleSince) {
            this.needed = needed;
            this.idleSince = idleSince;
        }
    }

    private volatile Snapshot current = new Snapshot(false, 0);

    Snapshot snapshot() { return current; }

    // Transitions are serialized by the engine monitor.
    boolean update(boolean needed, long now) {
        if (current.needed == needed) return false;
        current = new Snapshot(needed, needed ? 0 : now);
        return true;
    }

    boolean accepts(Snapshot started) {
        return started.needed && current == started;
    }

    static boolean expired(Snapshot state, long lastSample, long now) {
        return now - lastSample > SAMPLE_LEASE_MS
                || (!state.needed && now - state.idleSince >= IDLE_RETENTION_MS);
    }
}
