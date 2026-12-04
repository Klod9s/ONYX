package com.onyx.perfmonitor;

import java.util.function.LongSupplier;

/** Verify counters using direct-before / legacy / direct-after on the same layer. */
final class ExperimentalCounterTransport {
    interface Read { SfCounterReading get() throws Exception; }
    private final LongSupplier clock;
    private final FpsProbeStats stats;
    private final java.util.function.Consumer<String> log;
    private Object connection;

    void setConnection(Object next) {
        if (connection == next) return;
        connection = next;
        proofs.clear();
    }
    private static final long RETRY_MS = 15_000;
    private static final long VERIFIED_MS = 60_000;
    private static final int MAX_PACKAGES = 16;
    private final java.util.LinkedHashMap<String, Proof> proofs =
            new java.util.LinkedHashMap<>(MAX_PACKAGES, .75f, true);

    private static final class Proof {
        String layer = "";
        long verifiedAt, retryAt;
    }
    ExperimentalCounterTransport(LongSupplier clock, FpsProbeStats stats) {
        this(clock, stats, null);
    }
    ExperimentalCounterTransport(LongSupplier clock, FpsProbeStats stats,
                                 java.util.function.Consumer<String> log) {
        this.clock = clock;
        this.stats = stats;
        this.log = log;
    }
    private void report(String pkg, String stage, String reason) {
        if (log != null && stats != null && stats.isEnabled())
            log.accept("counter " + stage + " pkg=" + pkg + " reason=" + reason
                    + "; using legacy cooldown=15000ms");
    }
    private void count(FpsProbeStats.Event event) { if (stats != null) stats.add(event); }

    SfCounterReading read(boolean enabled, String pkg, Read direct, Read legacy) throws Exception {
        if (!enabled) {
            proofs.clear();
            return legacy(legacy);
        }
        long now = clock.getAsLong();
        Proof proof = proofs.get(pkg);
        if (proof == null) {
            proof = new Proof();
            proofs.put(pkg, proof);
            if (proofs.size() > MAX_PACKAGES) proofs.remove(proofs.keySet().iterator().next());
        }
        if (now < proof.retryAt) return legacy(legacy);
        long start = now;
        SfCounterReading a = direct(direct, pkg, "direct-before");
        if (a != null && a.layer.equals(proof.layer)
                && now >= proof.verifiedAt && now - proof.verifiedAt < VERIFIED_MS) {
            return a;
        }
        proof.layer = "";
        if (a == null) {
            proof.retryAt = clock.getAsLong() + RETRY_MS;
            return legacy(legacy);
        }
        count(FpsProbeStats.Event.COUNTER_VERIFY);
        SfCounterReading middle = legacy(legacy);
        if (middle == null || !a.layer.equals(middle.layer) || middle.frames < a.frames) {
            report(pkg, "verify-middle", middle == null ? "legacy counter unavailable"
                    : !a.layer.equals(middle.layer) ? "layer identity changed"
                    : "counter moved backwards");
            proof.retryAt = clock.getAsLong() + RETRY_MS;
            return middle;
        }
        SfCounterReading z = direct(direct, pkg, "direct-after");
        long finished = clock.getAsLong();
        // Reject reset, identity change, implausibly large movement or a long comparison.
        long elapsed = finished - start;
        if (z != null && z.layer.equals(a.layer) && z.frames >= middle.frames
                && elapsed >= 0 && elapsed <= 1500
                && z.frames - a.frames <= 4 + elapsed * 360 / 1000) {
            proof.layer = a.layer;
            proof.verifiedAt = finished;
            proof.retryAt = 0;
            count(FpsProbeStats.Event.COUNTER_VERIFIED);
            // Most recent read, avoiding a stale baseline after verification.
            return z;
        }
        if (z != null) report(pkg, "verify-after",
                !z.layer.equals(a.layer) ? "layer identity changed"
                : z.frames < middle.frames ? "counter moved backwards"
                : elapsed < 0 || elapsed > 1500 ? "verification time outside bounds"
                : "counter movement exceeds verification bound");
        proof.retryAt = finished + RETRY_MS;
        return middle;
    }

    private SfCounterReading direct(Read read, String pkg, String stage) throws Exception {
        count(FpsProbeStats.Event.COUNTER_DIRECT);
        try {
            SfCounterReading result = read.get();
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            if (result == null) {
                count(FpsProbeStats.Event.COUNTER_DIRECT_ERROR);
                report(pkg, stage, "null decoded counter");
            }
            return result;
        } catch (Exception | LinkageError ignored) {
            if (Thread.currentThread().isInterrupted() || ignored instanceof InterruptedException)
                throw new InterruptedException();
            count(FpsProbeStats.Event.COUNTER_DIRECT_ERROR);
            report(pkg, stage, ignored instanceof SfCounterReading.DirectFailure
                    ? ignored.getMessage() : ignored.getClass().getSimpleName());
            return null;
        }
    }
    private SfCounterReading legacy(Read read) throws Exception {
        count(FpsProbeStats.Event.COUNTER_LEGACY);
        return read.get();
    }
}
