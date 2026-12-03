package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class ExperimentalLatencyTransportTest {
    private static final String A = "8333333\n0 100 0\n0 200 0\n0 300 0\n";
    private static final String B = "8333333\n0 200 0\n0 300 0\n0 400 0\n";

    @Test public void defaultAndDisabledNeverCallDirect() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {});
        assertEquals(A, t.read(false, "layer", () -> { throw new AssertionError(); }, () -> A));
    }

    @Test public void verifiesOverlappingTimestampsThenUsesOnlyDirect() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {});
        assertEquals(B, t.read(true, "layer", () -> A, () -> B));
        assertEquals(A, t.read(true, "layer", () -> A, () -> { throw new AssertionError(); }));
        assertEquals(B, t.read(true, "other", () -> A, () -> B));
    }

    @Test public void invalidOrDifferentDataFallsBackAndSuspendsUntilToggle() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {});
        assertEquals(B, t.read(true, "layer", () -> null, () -> B));
        assertEquals(B, t.read(true, "layer", () -> "permission denied", () -> B));
        assertEquals(B, t.read(true, "layer", () -> A.replace("8333333", "16666666"), () -> B));
        assertEquals(B, t.read(true, "layer", () -> { throw new AssertionError(); }, () -> B));
        assertEquals(B, t.read(false, "layer", () -> { throw new AssertionError(); }, () -> B));
        assertEquals(B, t.read(true, "layer", () -> A, () -> B));
        assertEquals(A, t.read(true, "layer", () -> A, () -> { throw new AssertionError(); }));
    }

    @Test public void mismatchWithNoSharedPresentationTimestampsIsRejected() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {});
        String unrelated = "8333333\n0 500 0\n0 600 0\n";
        for (int i = 0; i < 3; i++) assertEquals(B, t.read(true, "layer", () -> unrelated, () -> B));
        assertEquals(B, t.read(true, "layer", () -> { throw new AssertionError(); }, () -> B));
    }

    @Test public void verifiedLayerFallsBackWhenDirectReadFails() throws Exception {
        ExperimentalLatencyTransport t = new ExperimentalLatencyTransport(s -> {});
        t.read(true, "layer", () -> A, () -> B);
        assertEquals(B, t.read(true, "layer", () -> "", () -> B));
        assertEquals(B, t.read(true, "layer", () -> A, () -> B));
    }
}
