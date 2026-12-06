package com.onyx.perfmonitor;

import java.util.function.LongSupplier;
import java.util.function.BooleanSupplier;

/** Verify counters using direct-before / legacy / direct-after on the same layer. */
final class ExperimentalCounterTransport {
    interface Read { SfCounterReading get() throws Exception; }
    private final LongSupplier clock;
    private final FpsProbeStats stats;
    private final java.util.function.Consumer<String> log;
    private Object connection;
    private WadbFpsProofCache.Access handoff;
    void setHandoffProofs(WadbFpsProofCache.Access access) { handoff = access; }

    void setConnection(Object next) {
        if (connection == next) return;
        connection = next;
        proofs.clear();
    }
    private static final long RETRY_MS = 15_000;
    private static final long TRANSIENT_VERIFY_RETRY_MS = 2_000;
    private static final long NEGATIVE_RETRY_MS = 1_000;
    private static final long MAX_NEGATIVE_RETRY_MS = 4_000;
    static final long TRANSITION_GRACE_MS = 750;
    private static final long VERIFIED_MS = 60_000;
    private static final int MAX_PACKAGES = 16;
    private final java.util.LinkedHashMap<String, Proof> proofs =
            new java.util.LinkedHashMap<>(MAX_PACKAGES, .75f, true);

    private static final class Negative {
        long until;
        int failures;
        void clear() { until = 0; failures = 0; }
    }

    private static final class Proof {
        String layer = "";
        long verifiedAt, retryAt;
        final Negative missing = new Negative();
        final Negative verification = new Negative();
        String verificationLayer;
        long transitionGraceUntil = -1;
        boolean directMissing, legacyOnly;
        void clearNegative() {
            missing.clear();
            verification.clear();
            verificationLayer = null;
            transitionGraceUntil = -1;
        }
        void selectVerificationLayer(String layer) {
            if (!layer.equals(verificationLayer)) {
                verification.clear();
                verificationLayer = layer;
            }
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

    private void noteUnavailable(Negative negative, String pkg) {
        negative.failures = Math.min(3, negative.failures + 1);
        long delay = Math.min(MAX_NEGATIVE_RETRY_MS,
                NEGATIVE_RETRY_MS << (negative.failures - 1));
        negative.until = clock.getAsLong() + delay;
        count(FpsProbeStats.Event.COUNTER_LEGACY_UNAVAILABLE);
        if (log != null && stats != null && stats.isEnabled())
            log.accept("counter legacy unavailable pkg=" + pkg
                    + "; negative retry=" + delay + "ms (direct remains eligible)");
    }

    private boolean deferUnavailableLegacy(Negative negative) {
        if (clock.getAsLong() >= negative.until) return false;
        count(FpsProbeStats.Event.COUNTER_NEGATIVE_SKIP);
        return true;
    }

    SfCounterReading read(boolean enabled, String pkg, Read direct, Read legacy) throws Exception {
        return read(enabled, pkg, () -> true, () -> false, direct, legacy);
    }

    SfCounterReading read(boolean enabled, String pkg, BooleanSupplier allowDeferral,
                          BooleanSupplier transitioning, Read direct, Read legacy) throws Exception {
        if (!enabled) {
            if (handoff != null) handoff.clear();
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
        if (!allowDeferral.getAsBoolean()) proof.clearNegative();
        if (now < proof.retryAt) return legacy(legacy);
        long start = now;
        SfCounterReading a = direct(direct, proof, pkg, "direct-before");
        // Recording may start while IPC is in flight.
        boolean defer = allowDeferral.getAsBoolean();
        if (!defer) proof.clearNegative();
        if (a != null && a.layer.equals(proof.layer)
                && now >= proof.verifiedAt && now - proof.verifiedAt < VERIFIED_MS) {
            return a;
        }
        // Only a fresh, successfully decoded direct reading can consume
        // a handoff proof. Keep the original audit timestamp (no sliding TTL).
        String handoffKey = handoff == null ? null : "counter:" + pkg;
        if (handoff != null) {
            if (defer && a != null && handoff.matches(handoffKey, a.layer, clock.getAsLong())) {
                count(FpsProbeStats.Event.HANDOFF_COUNTER_REUSE);
                return a;
            }
            handoff.revoke(handoffKey);
        }
        proof.layer = "";
        if (a == null) {
            if (!proof.directMissing) return legacy(legacy);
            // A non-sliding grace per package, only during a foreground
            // transition. Never defer a demonstrated legacy-only source.
            if (defer && !proof.legacyOnly) {
                long checkedAt = clock.getAsLong();
                boolean transition = transitioning.getAsBoolean();
                if (proof.transitionGraceUntil < 0 && transition)
                    proof.transitionGraceUntil = checkedAt + TRANSITION_GRACE_MS;
                if (transition && checkedAt < proof.transitionGraceUntil) {
                    count(FpsProbeStats.Event.COUNTER_TRANSITION_SKIP);
                    return null;
                }
                if (deferUnavailableLegacy(proof.missing)) return null;
            }
            SfCounterReading fallback = legacy(legacy);
            if (fallback == null) {
                proof.legacyOnly = false;
                if (defer) noteUnavailable(proof.missing, pkg);
                else count(FpsProbeStats.Event.COUNTER_LEGACY_UNAVAILABLE);
            } else {
                proof.clearNegative();
                proof.legacyOnly = true;
            }
            return fallback;
        }
        // Do not erase missing history merely because a candidate appeared.
        // A changed verification identity always receives a fresh audit.
        proof.selectVerificationLayer(a.layer);
        if (defer && deferUnavailableLegacy(proof.verification)) return null;
        count(FpsProbeStats.Event.COUNTER_VERIFY);
        SfCounterReading middle = legacy(legacy);
        if (middle == null) {
            if (defer) noteUnavailable(proof.verification, pkg);
            else count(FpsProbeStats.Event.COUNTER_LEGACY_UNAVAILABLE);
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
            proof.legacyOnly = false;
            proof.clearNegative();
            count(FpsProbeStats.Event.COUNTER_VERIFIED);
            if (handoff != null && allowDeferral.getAsBoolean())
                handoff.verified(handoffKey, z.layer, finished);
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
        if (proof.directMissing) proof.legacyOnly = true;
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
            if (ignored instanceof ObsoleteFpsProbeException)
                throw (ObsoleteFpsProbeException) ignored;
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
