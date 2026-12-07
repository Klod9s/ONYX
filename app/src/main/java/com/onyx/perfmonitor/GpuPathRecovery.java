package com.onyx.perfmonitor;

/** Per-metric, sampler-owned path recovery. No I/O, no extra live requests. */
final class GpuPathRecovery {
    private static final int MAX_MISSES = 3;
    private int next, rounds, misses;
    private long retryAt;

    static long retryDelay(int round) {
        return 15_000L << Math.max(0, Math.min(3, round));
    }

    void reset() {
        next = rounds = misses = 0;
        retryAt = 0;
    }

    String candidate(long now, boolean requested, String cached, String[] paths) {
        if (!requested) return "";
        if (!cached.isEmpty()) return cached;
        if (paths.length == 0 || now < retryAt) return "";
        String path = paths[next++];
        if (next == paths.length) {
            next = 0;
            retryAt = now + retryDelay(rounds);
            rounds = Math.min(3, rounds + 1);
        }
        return path;
    }

    String afterRead(boolean requested, String previous, String parsed, boolean valid) {
        if (!requested) return previous;
        if (valid && !parsed.isEmpty()) {
            reset();
            return parsed;
        }
        // A failed candidate is not a cache hit. Preserve the candidate cursor.
        if (previous.isEmpty()) {
            misses = 0;
            return "";
        }
        // Retain a known path across short idle periods, never its old value.
        if (++misses < MAX_MISSES) return previous;
        reset();
        return "";
    }
}
