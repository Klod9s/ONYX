package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class ExperimentalLatencyTransportTest {
    private static final String A = "8333333\n0 100 0\n0 200 0\n0 300 0\n";
    private static final String B = "8333333\n0 200 0\n0 300 0\n0 400 0\n";
    private static final String IDLE = "8333333\n0 0 0\n0 0 0\n";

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

    @Test public void switchingLayerOrTogglingResetsCooldown() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        for (int i = 0; i < 3; i++) t.read(true, "old", () -> null, () -> B);
        assertEquals(B, t.read(true, "new", () -> A, () -> B));
        assertEquals(A, t.read(true, "new", () -> A, () -> { throw new AssertionError(); }));
        assertEquals(B, t.read(false, "new", () -> { throw new AssertionError(); }, () -> B));
        assertEquals(B, t.read(true, "new", () -> A, () -> B));
    }
}
