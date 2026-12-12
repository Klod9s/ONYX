package com.onyx.perfmonitor;

import java.util.concurrent.Callable;
import java.util.function.LongSupplier;

/** Short-lived GPU discovery hints scoped to a single physical WADB session.
 * Never caches live telemetry or explicit diagnostic scans. */
final class WadbGpuDiscoveryCache {
    static final long TTL_MS = 15_000;
    private final LongSupplier clock;
    private final Entry[] entries = new Entry[3];
    private boolean initialized, busy;
    private int profile;
    private long epoch;

    WadbGpuDiscoveryCache(LongSupplier clock) { this.clock = clock; }

    private static final class Entry {
        final String reply;
        final long completedAt;
        Entry(String reply, long completedAt) {
            this.reply = reply;
            this.completedAt = completedAt;
        }
    }

    private static int slot(String command) {
        if ("GPU:F".equals(command)) return 0;
        if ("GPU:L".equals(command)) return 1;
        if ("GPU:FL".equals(command)) return 2;
        throw new IllegalArgumentException("Not an automatic GPU discovery command");
    }

    synchronized void invalidate() {
        java.util.Arrays.fill(entries, null);
        epoch++;
        // Do not free the in-flight slot until the actual scan returns.
    }

    String read(int generation, String command, Callable<String> scan) throws Exception {
        int index = slot(command);
        final long requestEpoch;
        synchronized (this) {
            if (!initialized || profile != generation) {
                invalidate();
                profile = generation;
                initialized = true;
            }
            long now = clock.getAsLong();
            Entry entry = entries[index];
            if (entry != null && now >= entry.completedAt && now - entry.completedAt < TTL_MS)
                return entry.reply;
            if (busy) return null;
            busy = true;
            requestEpoch = epoch;
        }
        try {
            String reply = scan.call();
            synchronized (this) {
                if (requestEpoch != epoch) return null;
                // A complete negative result also gets a short cooldown. A
                // partial/failed reply must never be treated as a discovery hit.
                if (reply != null && reply.trim().endsWith("__END__"))
                    entries[index] = new Entry(reply, clock.getAsLong());
                return reply;
            }
        } finally {
            synchronized (this) { busy = false; }
        }
    }
}
