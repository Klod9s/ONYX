package com.onyx.perfmonitor;

/** Callback invalidation with a bounded freshness check. No task payload is retained. */
final class TaskEventCache {
    static final long ROOT_MAX_AGE_MS = 30_000;
    static final long SHIZUKU_MAX_AGE_MS = 30_000;
    private long generation;
    private long publishedGeneration = -1;
    private long readAt;
    private boolean eventSeen;
    private String value = "";

    synchronized void invalidate() {
        generation++;
        eventSeen = true;
    }

    synchronized void reset() {
        generation++;
        publishedGeneration = -1;
        eventSeen = false;
        value = "";
        readAt = 0;
    }

    synchronized long generation() {
        return generation;
    }

    synchronized boolean hasObservedEvent() {
        return eventSeen;
    }

    synchronized String missReason(long now, long maxAge) {
        if (publishedGeneration < 0 || value.isEmpty()) return "initial";
        if (publishedGeneration != generation) return "event";
        return now < readAt || now - readAt >= maxAge ? "expired" : "none";
    }

    synchronized String cached(long now, long maxAge) {
        return publishedGeneration == generation && !value.isEmpty()
                && now >= readAt && now - readAt < maxAge ? value : "";
    }

    synchronized void publish(long token, String pkg, long now) {
        if (token != generation) return; // An event during the query must stay dirty.
        if (pkg == null || pkg.isEmpty()
                || pkg.startsWith(ExperimentalLatencyTransport.ERROR_PREFIX)) {
            value = "";
            publishedGeneration = -1;
            return;
        }
        value = pkg;
        publishedGeneration = token;
        readAt = now;
    }
}
