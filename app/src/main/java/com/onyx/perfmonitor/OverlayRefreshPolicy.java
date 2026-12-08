package com.onyx.perfmonitor;

/** Render scheduling only; never changes acquisition or recording cadence. Times are uptime. */
final class OverlayRefreshPolicy {
    static final long EVENT_MIN_MS = 500;
    static final long GRAPH_MS = 2000;
    static final long VISIBLE_FALLBACK_MS = 2000;
    static final long HIDDEN_FALLBACK_MS = 5000;
    static final long UNCERTAIN_HIDDEN_MS = 2000;

    private OverlayRefreshPolicy() {}

    static long eventAt(long now, long lastRender, long graphAt) {
        long earliest = lastRender == 0 ? now : Math.max(now, lastRender + EVENT_MIN_MS);
        // Fold a near-due graph point into the same render without adding more
        // than the former 500 ms polling latency.
        if (graphAt > earliest && graphAt <= now + EVENT_MIN_MS) return graphAt;
        return earliest;
    }

    static long fallbackAt(long now, long lastRefresh, boolean hidden, boolean foregroundFresh,
                           boolean graphEnabled, long graphAt) {
        if (hidden) return now + (foregroundFresh ? HIDDEN_FALLBACK_MS : UNCERTAIN_HIDDEN_MS);
        long fallback = lastRefresh == 0 ? now + VISIBLE_FALLBACK_MS
                : Math.max(now, lastRefresh + VISIBLE_FALLBACK_MS);
        return graphEnabled && graphAt > 0 ? Math.max(now, Math.min(fallback, graphAt)) : fallback;
    }
}
