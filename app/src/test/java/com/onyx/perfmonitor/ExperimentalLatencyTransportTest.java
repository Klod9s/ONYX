package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class ExperimentalLatencyTransportTest {
    private static final String A = "8333333\n0 100 0\n0 200 0\n0 300 0\n";
    private static final String B = "8333333\n0 200 0\n0 300 0\n0 400 0\n";
    private static final String IDLE = "8333333\n0 0 0\n0 0 0\n";

    @Test public void obsoleteDirectLatencyDoesNotRunLegacyOrCreateCooldown() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        for (int i = 0; i < 4; i++) {
            try {
                t.read(true, "layer", () -> { throw new ObsoleteFpsProbeException(); },
                        () -> { throw new AssertionError("obsolete fallback"); });
                fail("expected cancellation");
            } catch (ObsoleteFpsProbeException expected) { }
        }
        assertEquals(B, t.read(true, "layer", () -> A, () -> B));
        assertEquals(A, t.read(true, "layer", () -> A, () -> { throw new AssertionError(); }));
    }

    @Test public void obsoleteLegacyAuditDoesNotCreateProof() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        try {
            t.read(true, "layer", () -> A, () -> { throw new ObsoleteFpsProbeException(); });
            fail("expected cancellation");
        } catch (ObsoleteFpsProbeException expected) { }
        assertEquals(B, t.read(true, "layer", () -> A, () -> B));
    }

    @Test public void defaultAndDisabledNeverCallDirect() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        assertEquals(A, t.read(false, "layer", () -> { throw new AssertionError(); }, () -> A));
    }

    @Test public void verifiesOverlappingTimestampsThenUsesOnlyDirect() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        assertEquals(B, t.read(true, "layer", () -> A, () -> B));
        assertEquals(A, t.read(true, "layer", () -> A, () -> { throw new AssertionError(); }));
        assertEquals(B, t.read(true, "other", () -> A, () -> B));
    }

    @Test public void actualFailuresCoolDownAndRetryAutomatically() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        assertEquals(B, t.read(true, "layer", () -> null, () -> B));
        assertEquals(B, t.read(true, "layer", () -> "permission denied", () -> B));
        assertEquals(B, t.read(true, "layer", () -> A.replace("8333333", "16666666"), () -> B));
        assertEquals(B, t.read(true, "layer", () -> { throw new AssertionError(); }, () -> B));
        now[0] += 30_000;
        assertEquals(B, t.read(true, "layer", () -> A, () -> B));
        assertEquals(A, t.read(true, "layer", () -> A, () -> { throw new AssertionError(); }));
    }

    @Test public void mismatchWithNoSharedPresentationTimestampsIsRejected() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        String unrelated = "8333333\n0 500 0\n0 600 0\n";
        for (int i = 0; i < 3; i++) assertEquals(B, t.read(true, "layer", () -> unrelated, () -> B));
        assertEquals(B, t.read(true, "layer", () -> { throw new AssertionError(); }, () -> B));
        assertEquals(B, t.read(true, "new layer", () -> A, () -> B));
    }

    @Test public void verifiedLayerFallsBackWhenDirectReadFails() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        t.read(true, "layer", () -> A, () -> B);
        assertEquals(B, t.read(true, "layer", () -> "", () -> B));
        assertEquals(B, t.read(true, "layer", () -> A, () -> B));
    }

    @Test public void bothSourcesIdleDoNotCountAsTransportFailure() throws Exception {
        long[] now = {1000};
        java.util.List<String> logs = new java.util.ArrayList<>();
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(logs::add, () -> now[0]);
        for (int i = 0; i < 6; i++) {
            assertEquals(IDLE, t.read(true, "layer", () -> IDLE, () -> IDLE));
            now[0] += 2000;
        }
        assertTrue(logs.isEmpty());
        assertEquals(B, t.read(true, "layer", () -> A, () -> B));
        assertEquals(A, t.read(true, "layer", () -> A, () -> { throw new AssertionError(); }));
    }

    @Test public void returningToRecentlyVerifiedExactLayerAvoidsRedundantBaseline() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        assertEquals(B, t.read(true, "layerA", () -> A, () -> B));
        assertEquals(B, t.read(true, "layerB", () -> A, () -> B));
        now[0] += 1000;
        assertEquals(A, t.read(true, "layerA", () -> A, () -> { throw new AssertionError(); }));
    }

    @Test public void expiredOrNewConnectionRequiresValidation() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        t.setConnection(new Object());
        t.read(true, "layerA", () -> A, () -> B);
        t.read(true, "layerB", () -> A, () -> B);
        now[0] += 30_000;
        assertEquals(B, t.read(true, "layerA", () -> A, () -> B));
        t.setConnection(new Object());
        assertEquals(B, t.read(true, "layerA", () -> A, () -> B));
    }

    @Test public void failedLayerCannotReuseOldVerification() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        t.read(true, "layerA", () -> A, () -> B);
        t.read(true, "layerB", () -> A, () -> B);
        assertEquals(B, t.read(true, "layerA", () -> "", () -> B));
        t.read(true, "layerB", () -> A, () -> B);
        assertEquals(B, t.read(true, "layerA", () -> A, () -> B));
    }

    @Test public void matchedSparseLayerCanAvoidLegacyBrieflyButMustReverify() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        assertEquals(IDLE, t.read(true, "layer", () -> IDLE, () -> IDLE));
        now[0] += 500;
        assertEquals(IDLE, t.read(true, "layer", () -> IDLE, () -> { throw new AssertionError(); }));
        now[0] += 500;
        assertEquals(IDLE, t.read(true, "layer", () -> IDLE, () -> IDLE));
        assertEquals(B, t.read(true, "layer", () -> A, () -> B));
        assertEquals(A, t.read(true, "layer", () -> A, () -> { throw new AssertionError(); }));
    }

    @Test public void malformedSparseOutputNeverEarnsReuse() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        String malformed = "8333333\nnot a latency record\n";
        assertEquals(IDLE, t.read(true, "layer", () -> malformed, () -> IDLE));
        now[0] += 500;
        assertEquals(B, t.read(true, "layer", () -> IDLE, () -> B));
    }

    @Test public void sparseProofDoesNotSurviveConnectionChange() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        t.setConnection(new Object());
        t.read(true, "layer", () -> IDLE, () -> IDLE);
        t.setConnection(new Object());
        assertEquals(B, t.read(true, "layer", () -> IDLE, () -> B));
    }

    @Test public void sessionSparseRequiresLiveProofAndPairedEmptyAudit() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        t.read(true, "idle-first", () -> IDLE, () -> IDLE);
        t.read(true, "idle-second", () -> IDLE, () -> IDLE);
        t.read(true, "active", () -> A, () -> B);
        assertEquals(IDLE, t.read(true, "audit", () -> IDLE, () -> IDLE));
        for (int i = 0; i < 4; i++) {
            assertEquals(IDLE, t.read(true, "idle-" + i, () -> IDLE,
                    () -> { throw new AssertionError("legacy called during sparse budget"); }));
        }
        assertEquals(IDLE, t.read(true, "budget-audit", () -> IDLE, () -> IDLE));
        assertEquals(B, t.read(true, "new-live", () -> A, () -> B));
    }

    @Test public void sparseAuditExpiresAndMismatchRevokesConfidence() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        t.read(true, "active", () -> A, () -> B);
        t.read(true, "audit", () -> IDLE, () -> IDLE);
        now[0] += 2000;
        assertEquals(B, t.read(true, "mismatch", () -> IDLE, () -> B));
        java.util.concurrent.atomic.AtomicInteger comparisons = new java.util.concurrent.atomic.AtomicInteger();
        t.read(true, "next", () -> IDLE, () -> { comparisons.incrementAndGet(); return IDLE; });
        assertEquals(1, comparisons.get());
    }

    @Test public void malformedSparseRevokesSessionConfidence() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        t.read(true, "active", () -> A, () -> B);
        t.read(true, "audit", () -> IDLE, () -> IDLE);
        assertEquals(IDLE, t.read(true, "malformed", () -> "8333333\ninvalid\n", () -> IDLE));
        java.util.concurrent.atomic.AtomicInteger comparisons = new java.util.concurrent.atomic.AtomicInteger();
        t.read(true, "next", () -> IDLE, () -> { comparisons.incrementAndGet(); return IDLE; });
        assertEquals(1, comparisons.get());
    }

    @Test public void zeroHeaderRequiresExplicitRowsAndMatchingAudit() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        String zero = "0\n0 0 0\n";
        t.read(true, "active", () -> A, () -> B);
        assertEquals(zero, t.read(true, "zero-audit", () -> zero, () -> zero));
        assertEquals(zero, t.read(true, "zero-return", () -> zero,
                () -> { throw new AssertionError(); }));
        assertEquals(B, t.read(true, "header-only", () -> "0\n", () -> B));
    }

    private static void earnRecordingSparse(ExperimentalLatencyTransport t, long[] now,
                                            String layer) throws Exception {
        for (int i = 0; i < 3; i++) {
            assertEquals(IDLE, t.read(true, false, layer, () -> IDLE, () -> IDLE));
            now[0] += 1000;
        }
    }

    @Test public void recordingSparseRequiresThreeAuditsAndSkipsOnlyOne() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        earnRecordingSparse(t, now, "launcher");
        assertEquals(IDLE, t.read(true, false, "launcher", () -> IDLE,
                () -> { throw new AssertionError("unexpected legacy"); }));
        now[0] += 500;
        assertEquals(B, t.read(true, false, "launcher", () -> IDLE, () -> B));
        assertEquals(B, t.read(true, false, "launcher", () -> A, () -> B));
    }

    @Test public void recordingSparseExpiresAndNeverTransfersAcrossLayers() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        earnRecordingSparse(t, now, "launcher");
        assertEquals(B, t.read(true, false, "other", () -> IDLE, () -> B));
        now[0] += 2000;
        assertEquals(B, t.read(true, false, "launcher", () -> IDLE, () -> B));
    }

    @Test public void recordingSparseNeverSkipsPositiveOrMalformedData() throws Exception {
        for (String raw : new String[]{A, "8333333\n0 100 0\n", "8333333\ninvalid\n",
                "8333333\n", "16666666\n0 0 0\n"}) {
            long[] now = {1000};
            ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
            earnRecordingSparse(t, now, "launcher");
            assertEquals(B, t.read(true, false, "launcher", () -> raw, () -> B));
        }
    }

    @Test public void recordingSparseCannotSurviveCaptureEpochOrConnectionChange() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        t.setRecordingEpoch(1);
        t.setConnection(new Object());
        earnRecordingSparse(t, now, "launcher");
        t.setRecordingEpoch(2);
        assertEquals(B, t.read(true, false, "launcher", () -> IDLE, () -> B));
        t.setConnection(new Object());
        earnRecordingSparse(t, now, "launcher");
        t.setConnection(new Object());
        assertEquals(B, t.read(true, false, "launcher", () -> IDLE, () -> B));
    }

    @Test public void sparseShortcutDoesNotApplyDuringFrameCaptureOrAfterReconnect() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        t.setConnection(new Object());
        t.read(true, "active", () -> A, () -> B);
        t.read(true, "audit", () -> IDLE, () -> IDLE);
        assertEquals(B, t.read(true, false, "recording", () -> IDLE, () -> B));
        t.read(true, "active2", () -> A, () -> B);
        t.read(true, "audit2", () -> IDLE, () -> IDLE);
        t.setConnection(new Object());
        assertEquals(B, t.read(true, "reconnected", () -> IDLE, () -> B));
    }

    @Test public void expiredSessionMustEarnConfidenceAgain() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        t.read(true, "active", () -> A, () -> B);
        t.read(true, "audit", () -> IDLE, () -> IDLE);
        now[0] += 60_000;
        java.util.concurrent.atomic.AtomicInteger comparisons = new java.util.concurrent.atomic.AtomicInteger();
        t.read(true, "after-expiry", () -> IDLE, () -> { comparisons.incrementAndGet(); return IDLE; });
        t.read(true, "another-layer", () -> IDLE, () -> { comparisons.incrementAndGet(); return IDLE; });
        assertEquals(2, comparisons.get());
    }

    @Test public void sparseShortcutNeverAcceptsNewPositiveTimestampDataWithoutLayerProof() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        t.read(true, "active", () -> A, () -> B);
        t.read(true, "audit", () -> IDLE, () -> IDLE);
        assertEquals(B, t.read(true, "one-frame", () -> "8333333\n0 100 0\n", () -> B));
        assertEquals(B, t.read(true, "new-live", () -> A, () -> B));
    }

    private static void earnExactSparse(ExperimentalLatencyTransport t, long[] now, String layer)
            throws Exception {
        for (int i = 0; i < 3; i++) {
            assertEquals(IDLE, t.read(true, layer, () -> IDLE, () -> IDLE));
            if (i < 2) now[0] += 2000;
        }
    }

    @Test public void threeSparseAgreementsEarnOnlyExactLayerShortcut() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        earnExactSparse(t, now, "launcher");
        now[0] += 2000;
        assertEquals(IDLE, t.read(true, "launcher", () -> IDLE,
                () -> { throw new AssertionError("legacy called during exact proof"); }));
        java.util.concurrent.atomic.AtomicInteger comparisons = new java.util.concurrent.atomic.AtomicInteger();
        t.read(true, "other", () -> IDLE, () -> { comparisons.incrementAndGet(); return IDLE; });
        assertEquals(1, comparisons.get());
        assertEquals(B, t.read(true, "launcher", () -> A, () -> B));
    }

    @Test public void exactSparseShortcutHasTimeAndCountAuditBounds() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        earnExactSparse(t, now, "launcher");
        for (int i = 0; i < 4; i++)
            assertEquals(IDLE, t.read(true, "launcher", () -> IDLE, () -> { throw new AssertionError(); }));
        java.util.concurrent.atomic.AtomicInteger comparisons = new java.util.concurrent.atomic.AtomicInteger();
        t.read(true, "launcher", () -> IDLE, () -> { comparisons.incrementAndGet(); return IDLE; });
        now[0] += 5000;
        t.read(true, "launcher", () -> IDLE, () -> { comparisons.incrementAndGet(); return IDLE; });
        assertEquals(2, comparisons.get());
    }

    @Test public void exactSparseAuditMismatchRevokesAndRequiresFullVerification() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        earnExactSparse(t, now, "launcher");
        now[0] += 5000;
        assertEquals(B, t.read(true, "launcher", () -> IDLE, () -> B));
        assertEquals(B, t.read(true, "launcher", () -> A, () -> B));
        assertEquals(A, t.read(true, "launcher", () -> A, () -> { throw new AssertionError(); }));
    }

    @Test public void exactSparseProofCannotSurviveRecordingOrReconnect() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        t.setConnection(new Object());
        earnExactSparse(t, now, "launcher");
        assertEquals(B, t.read(true, false, "launcher", () -> IDLE, () -> B));
        now[0] += 2000;
        earnExactSparse(t, now, "launcher");
        t.setConnection(new Object());
        assertEquals(B, t.read(true, "launcher", () -> IDLE, () -> B));
    }

    @Test public void exactSparseHeaderChangeAndMalformedReplyDoNotReuseConfidence() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        earnExactSparse(t, now, "launcher");
        String changed = IDLE.replace("8333333", "16666666");
        java.util.concurrent.atomic.AtomicInteger comparisons = new java.util.concurrent.atomic.AtomicInteger();
        t.read(true, "launcher", () -> changed, () -> { comparisons.incrementAndGet(); return changed; });
        now[0] += 2000;
        earnExactSparse(t, now, "launcher");
        assertEquals(B, t.read(true, "launcher", () -> "8333333\ninvalid\n", () -> B));
        assertEquals(1, comparisons.get());
    }

    @Test public void sessionAuditsWidenAfterThreeAndSixAgreementsButStillAudit() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        t.read(true, "active", () -> A, () -> B);
        java.util.concurrent.atomic.AtomicInteger comparisons = new java.util.concurrent.atomic.AtomicInteger();
        for (int i = 0; i < 6; i++) {
            if (i != 0) now[0] += i < 3 ? 2000 : 5000;
            t.read(true, "audit" + i, () -> IDLE, () -> { comparisons.incrementAndGet(); return IDLE; });
            now[0] += 1000;
            assertEquals(IDLE, t.read(true, "skip" + i, () -> IDLE,
                    () -> { throw new AssertionError("unexpected audit"); }));
        }
        assertEquals(6, comparisons.get());
        now[0] += 8000;
        assertEquals(IDLE, t.read(true, "wide-skip", () -> IDLE, () -> { throw new AssertionError(); }));
        now[0] += 1000;
        assertEquals(B, t.read(true, "wide-audit", () -> IDLE, () -> B));
        t.read(true, "after-revoke", () -> IDLE, () -> { comparisons.incrementAndGet(); return IDLE; });
        assertEquals(7, comparisons.get());
    }

    @Test public void adaptiveSessionAuditsStillEnforceExpandedCountBudget() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        t.read(true, "active", () -> A, () -> B);
        for (int i = 0; i < 6; i++) {
            if (i != 0) now[0] += i < 3 ? 2000 : 5000;
            t.read(true, "audit" + i, () -> IDLE, () -> IDLE);
        }
        for (int i = 0; i < 20; i++)
            assertEquals(IDLE, t.read(true, "skip" + i, () -> IDLE,
                    () -> { throw new AssertionError("premature audit"); }));
        assertEquals(B, t.read(true, "budget-exhausted", () -> IDLE, () -> B));
        assertEquals(B, t.read(true, "after-mismatch", () -> IDLE, () -> B));
    }

    private static void earnWideExactSparse(ExperimentalLatencyTransport t, long[] now,
            String layer, boolean high) throws Exception {
        earnExactSparse(t, now, layer);
        for (int i = 0; i < 3; i++) {
            now[0] += 10_000;
            assertEquals(IDLE, t.read(true, layer, () -> IDLE, () -> IDLE));
        }
        if (high) {
            for (int i = 0; i < 3; i++) {
                now[0] += 20_000;
                assertEquals(IDLE, t.read(true, layer, () -> IDLE, () -> IDLE));
            }
        }
    }

    @Test public void exactSparseAuditsWidenForAdaptiveIdleRecheckIntervals() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        earnWideExactSparse(t, now, "launcher", false);
        for (int i = 0; i < 3; i++) {
            now[0] += 10_000;
            assertEquals(IDLE, t.read(true, "launcher", () -> IDLE,
                    () -> { throw new AssertionError("unnecessary intermediate audit"); }));
            now[0] += 10_000;
            java.util.concurrent.atomic.AtomicInteger audits = new java.util.concurrent.atomic.AtomicInteger();
            t.read(true, "launcher", () -> IDLE, () -> { audits.incrementAndGet(); return IDLE; });
            assertEquals(1, audits.get());
        }
        now[0] += 20_000;
        assertEquals(IDLE, t.read(true, "launcher", () -> IDLE,
                () -> { throw new AssertionError("unnecessary high tier audit"); }));
        now[0] += 10_000;
        assertEquals(B, t.read(true, "launcher", () -> IDLE, () -> B));
        assertEquals(B, t.read(true, "launcher", () -> A, () -> B));
    }

    @Test public void adaptiveExactSparseAuditsRetainBothSkipBudgets() throws Exception {
        for (boolean high : new boolean[]{false, true}) {
            long[] now = {1000};
            ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
            earnWideExactSparse(t, now, "launcher", high);
            for (int i = 0; i < (high ? 12 : 8); i++) {
                assertEquals(IDLE, t.read(true, "launcher", () -> IDLE,
                        () -> { throw new AssertionError("premature count audit"); }));
            }
            assertEquals(B, t.read(true, "launcher", () -> IDLE, () -> B));
        }
    }

    @Test public void expiredAdaptiveExactProofMustEarnInitialConfidenceAgain() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        earnWideExactSparse(t, now, "launcher", true);
        now[0] += 60_000;
        java.util.concurrent.atomic.AtomicInteger audits = new java.util.concurrent.atomic.AtomicInteger();
        t.read(true, "launcher", () -> IDLE, () -> { audits.incrementAndGet(); return IDLE; });
        now[0] += 10_000;
        t.read(true, "launcher", () -> IDLE, () -> { audits.incrementAndGet(); return IDLE; });
        assertEquals(2, audits.get());
    }

    @Test public void wideExactSparseProofDoesNotTransferAcrossLayersOrRecordingOrConnections() throws Exception {
        long[] now = {1000};
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
        t.setConnection(new Object());
        earnWideExactSparse(t, now, "launcher", true);
        now[0] += 10_000;
        java.util.concurrent.atomic.AtomicInteger otherAudits = new java.util.concurrent.atomic.AtomicInteger();
        assertEquals(IDLE, t.read(true, "another", () -> IDLE,
                () -> { otherAudits.incrementAndGet(); return IDLE; }));
        assertEquals(1, otherAudits.get());
        assertEquals(IDLE, t.read(true, "launcher", () -> IDLE,
                () -> { throw new AssertionError("lost exact-layer proof"); }));
        assertEquals(B, t.read(true, false, "launcher", () -> IDLE, () -> B));
        assertEquals(B, t.read(true, "launcher", () -> IDLE, () -> B));
        now[0] += 2000;
        earnWideExactSparse(t, now, "launcher", true);
        t.setConnection(new Object());
        assertEquals(B, t.read(true, "launcher", () -> IDLE, () -> B));
    }

    @Test public void adaptiveExactSparseRejectsChangedHeaderAndPositiveTimestampsImmediately() throws Exception {
        for (String changed : new String[]{IDLE.replace("8333333", "16666666"),
                "8333333\n0 100 0\n", "8333333\nmalformed\n", A}) {
            long[] now = {1000};
            ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> now[0]);
            earnWideExactSparse(t, now, "launcher", true);
            now[0] += 10_000;
            assertEquals(B, t.read(true, "launcher", () -> changed, () -> B));
        }
    }

    @Test public void switchingLayerOrTogglingResetsCooldown() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        for (int i = 0; i < 3; i++) t.read(true, "old", () -> null, () -> B);
        assertEquals(B, t.read(true, "new", () -> A, () -> B));
        assertEquals(A, t.read(true, "new", () -> A, () -> { throw new AssertionError(); }));
        assertEquals(B, t.read(false, "new", () -> { throw new AssertionError(); }, () -> B));
        assertEquals(B, t.read(true, "new", () -> A, () -> B));
    }
}
