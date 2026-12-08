package com.onyx.perfmonitor;

/** Per FPS adapter, accessed only by its worker. No package names or timestamps logged. */
final class FpsProbeStats {
    enum Event {
        SWITCH, WARM_HIT, WARM_REJECT, WARM_MISS, DISCOVERY, LIST, BATCH,
        COUNTER, COUNTER_VALID, TIMESTATS, TIMESTATS_VALID, HEAVY_DEFER,
        DIRECT, LEGACY, VERIFY, VERIFIED, SPARSE_REUSE, VERIFIED_REUSE,
        DIRECT_LIST, LEGACY_LIST, LIST_VERIFY, LIST_VERIFIED, LIST_FALLBACK,
        WARM_INVALID, WARM_SPARSE, WARM_STALE, WARM_UNCHANGED, WARM_RESULT_INVALID,
        COUNTER_PENDING, COUNTER_PREFERRED, COUNTER_DIRECT, COUNTER_LEGACY,
        COUNTER_VERIFY, COUNTER_VERIFIED, COUNTER_DIRECT_ERROR, TIMESTATS_NO_LAYER,
        VERIFY_SPARSE_BOTH, VERIFY_DIRECT_ERROR, VERIFY_MISMATCH,
        SESSION_SPARSE_SKIP, SESSION_SPARSE_AUDIT, SESSION_SPARSE_PROVEN,
        SESSION_SPARSE_REVOKED, SAME_PASS_LAYER_SKIP, RECOVERY_DISCOVERY,
        COUNTER_STEADY_REUSE, COUNTER_LATENCY_RECHECK,
        EXACT_SPARSE_SKIP, EXACT_SPARSE_AUDIT, EXACT_SPARSE_PROVEN, EXACT_SPARSE_REVOKED,
        COUNTER_IDLE_BACKOFF, COUNTER_IDLE_RESET,
        EXACT_SPARSE_ADAPTIVE_SKIP, EXACT_SPARSE_TIER_UP,
        COUNTER_DIRECT_MISSING, COUNTER_LEGACY_UNAVAILABLE, COUNTER_NEGATIVE_SKIP,
        COUNTER_TRANSITION_SKIP, TIMESTATS_IDLE_DEFER,
        COMPOSITION_DIRECT, COMPOSITION_FALLBACK, COMPOSITION_REVALIDATE,
        OBSOLETE_REQUEST, HANDOFF_COUNTER_REUSE, HANDOFF_LATENCY_REUSE,
        STARTUP_TIMESTATS_DEFER, TIMESTATS_LIST_REUSE,
        RECORDING_SPARSE_AUDIT, RECORDING_SPARSE_SKIP
    }
    private static final Event[] EVENTS = Event.values();
    private final int[] counts = new int[EVENTS.length];
    private int passes;
    private boolean enabled;

    void begin(boolean enabled) {
        if (this.enabled != enabled) {
            java.util.Arrays.fill(counts, 0);
            passes = 0;
            this.enabled = enabled;
        }
    }

    boolean isEnabled() { return enabled; }

    void add(Event event) {
        if (enabled) counts[event.ordinal()]++;
    }

    String end() {
        if (!enabled || ++passes < 30) return null;
        StringBuilder report = new StringBuilder("passes=").append(passes);
        for (Event event : EVENTS)
            report.append(' ').append(event.name().toLowerCase(java.util.Locale.ROOT))
                    .append('=').append(counts[event.ordinal()]);
        java.util.Arrays.fill(counts, 0);
        passes = 0;
        return report.toString();
    }
}
