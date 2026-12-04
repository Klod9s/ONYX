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
    private static final long TRANSIENT_VERIFY_RETRY_MS = 2_000;
    private static final long NEGATIVE_RETRY_MS = 250;
    private static final long MAX_NEGATIVE_RETRY_MS = 2_000;
    private static final long VERIFIED_MS = 60_000;
    private static final int MAX_PACKAGES = 16;
    private final java.util.LinkedHashMap<String, Proof> proofs =
            new java.util.LinkedHashMap<>(MAX_PACKAGES, .75f, true);

    private static final class Proof {
        String layer = "";
        long verifiedAt, retryAt;
        // Only a recent null legacy result can defer another legacy read.
        // Empty identity means the direct source was also unavailable.
        String negativeLayer;
        long negativeUntil;
        int negativeFailures;
        boolean directMissing;
        void clearNegative() {
            negativeLayer = null;
            negativeUntil = 0;
            negativeFailures = 0;
        }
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
    private void cooldown(Proof proof, String pkg, String stage, String reason, long delay) {
        proof.layer = "";
        proof.clearNegative();
        proof.retryAt = clock.getAsLong() + delay;
        if (log != null && stats != null && stats.isEnabled())
            log.accept("counter " + stage + " pkg=" + pkg + " reason=" + reason
                    + "; using legacy cooldown=" + delay + "ms");
    }
    private void count(FpsProbeStats.Event event) { if (stats != null) stats.add(event); }

    private void noteUnavailable(Proof proof, String pkg, String layer) {
        if (!layer.equals(proof.negativeLayer)) proof.clearNegative();
        proof.negativeLayer = layer;
        proof.negativeFailures = Math.min(4, proof.negativeFailures + 1);
        long delay = Math.min(MAX_NEGATIVE_RETRY_MS,
                NEGATIVE_RETRY_MS << (proof.negativeFailures - 1));
        proof.negativeUntil = clock.getAsLong() + delay;
        count(FpsProbeStats.Event.COUNTER_LEGACY_UNAVAILABLE);
        if (log != null && stats != null && stats.isEnabled())
            log.accept("counter legacy unavailable pkg=" + pkg
                    + "; negative retry=" + delay + "ms (direct remains eligible)");
    }

    private boolean deferUnavailableLegacy(Proof proof, String layer) {
        if (!layer.equals(proof.negativeLayer)) {
            proof.clearNegative();
            return false;
        }
        if (clock.getAsLong() >= proof.negativeUntil) return false;
        count(FpsProbeStats.Event.COUNTER_NEGATIVE_SKIP);
        return true;
    }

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
        SfCounterReading a = direct(direct, proof, pkg, "direct-before");
        if (a != null && proof.negativeLayer != null
                && !a.layer.equals(proof.negativeLayer)) {
            // A newly available or different layer gets an independent
            // comparison immediately, even during a negative retry window.
            proof.clearNegative();
        }
        if (a != null && a.layer.equals(proof.layer)
                && now >= proof.verifiedAt && now - proof.verifiedAt < VERIFIED_MS) {
            return a;
        }
        proof.layer = "";
        if (a == null) {
            if (!proof.directMissing) return legacy(legacy);
            // A missing layer is not a broken transport. Only suppress
            // repeated legacy work after an actual negative legacy result.
            if (deferUnavailableLegacy(proof, "")) return null;
            SfCounterReading fallback = legacy(legacy);
            if (fallback == null) noteUnavailable(proof, pkg, "");
            else proof.clearNegative();
            return fallback;
        }
        if (deferUnavailableLegacy(proof, a.layer)) return null;
        count(FpsProbeStats.Event.COUNTER_VERIFY);
        SfCounterReading middle = legacy(legacy);
        if (middle == null) {
            noteUnavailable(proof, pkg, a.layer);
            return null;
        }
        proof.clearNegative();
        if (!a.layer.equals(middle.layer) || middle.frames < a.frames) {
            boolean changed = !a.layer.equals(middle.layer);
            cooldown(proof, pkg, "verify-middle", changed ? "layer identity changed"
                    : "counter moved backwards", changed ? TRANSIENT_VERIFY_RETRY_MS : RETRY_MS);
            return middle;
        }
        SfCounterReading z = direct(direct, proof, pkg, "direct-after");
        long finished = clock.getAsLong();
        // Reject reset, identity change, implausibly large movement or a long comparison.
        long elapsed = finished - start;
        if (z != null && z.layer.equals(a.layer) && z.frames >= middle.frames
                && elapsed >= 0 && elapsed <= 1500
                && z.frames - a.frames <= 4 + elapsed * 360 / 1000) {
            proof.layer = a.layer;
            proof.verifiedAt = finished;
            proof.retryAt = 0;
            proof.clearNegative();
            count(FpsProbeStats.Event.COUNTER_VERIFIED);
            // Most recent read, avoiding a stale baseline after verification.
            return z;
        }
        if (z != null) {
            boolean changed = !z.layer.equals(a.layer);
            cooldown(proof, pkg, "verify-after",
                    changed ? "layer identity changed"
                    : z.frames < middle.frames ? "counter moved backwards"
                    : elapsed < 0 || elapsed > 1500 ? "verification time outside bounds"
                    : "counter movement exceeds verification bound",
                    changed ? TRANSIENT_VERIFY_RETRY_MS : RETRY_MS);
        }
        // A missing direct-after is transient; return only the independent
        // legacy reading. Other null results already entered hard cooldown.
        return middle;
    }

    private SfCounterReading direct(Read read, Proof proof, String pkg, String stage) throws Exception {
        count(FpsProbeStats.Event.COUNTER_DIRECT);
        proof.directMissing = false;
        try {
            SfCounterReading result = read.get();
            if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            if (result == null) {
                count(FpsProbeStats.Event.COUNTER_DIRECT_ERROR);
                cooldown(proof, pkg, stage, "null decoded counter", RETRY_MS);
            }
            return result;
        } catch (Exception | LinkageError ignored) {
            if (Thread.currentThread().isInterrupted() || ignored instanceof InterruptedException)
                throw new InterruptedException();
            boolean missing = ignored instanceof SfCounterReading.DirectFailure
                    && SfCounterReading.NO_MATCHING_COUNTER.equals(ignored.getMessage());
            if (missing) {
                proof.directMissing = true;
                proof.layer = "";
                count(FpsProbeStats.Event.COUNTER_DIRECT_MISSING);
                if (log != null && stats != null && stats.isEnabled())
                    log.accept("counter " + stage + " pkg=" + pkg + " reason="
                            + SfCounterReading.NO_MATCHING_COUNTER + "; direct remains eligible");
            } else {
                count(FpsProbeStats.Event.COUNTER_DIRECT_ERROR);
                cooldown(proof, pkg, stage, ignored instanceof SfCounterReading.DirectFailure
                        ? ignored.getMessage() : ignored.getClass().getSimpleName(), RETRY_MS);
            }
            return null;
        }
    }
    private SfCounterReading legacy(Read read) throws Exception {
        count(FpsProbeStats.Event.COUNTER_LEGACY);
        return read.get();
    }
}
