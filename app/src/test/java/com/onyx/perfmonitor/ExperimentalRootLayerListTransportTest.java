package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class ExperimentalRootLayerListTransportTest {
    private static final String A = "SurfaceView com.example.game#1\nVRI-com.example.game/.Main\n";
    private static final String B = "VRI-com.example.game/.Main\nSurfaceView com.example.game#1\n";
    private static final String ERROR = ExperimentalLatencyTransport.ERROR_PREFIX + "timeout";

    @Test public void orderedParityRequiredAndThenDirectUsed() throws Exception {
        ExperimentalRootLayerListTransport t =
                new ExperimentalRootLayerListTransport(() -> 1000, null, s -> {});
        assertEquals(A, t.read(true, () -> A, () -> A));
        assertEquals(B, t.read(true, () -> B, () -> { throw new AssertionError("legacy after proof"); }));
    }

    @Test public void mismatchUsesLegacyAndRetriesAfterCooldown() throws Exception {
        long[] now = {1000};
        ExperimentalRootLayerListTransport t =
                new ExperimentalRootLayerListTransport(() -> now[0], null, s -> {});
        assertEquals(B, t.read(true, () -> A, () -> B));
        assertEquals(B, t.read(true, () -> { throw new AssertionError("during cooldown"); }, () -> B));
        now[0] += 5000;
        assertEquals(A, t.read(true, () -> A, () -> A));
        assertEquals(B, t.read(true, () -> B, () -> { throw new AssertionError(); }));
    }

    @Test public void errorInvalidatesVerifiedConnection() throws Exception {
        long[] now = {1000};
        ExperimentalRootLayerListTransport t =
                new ExperimentalRootLayerListTransport(() -> now[0], null, s -> {});
        t.read(true, () -> A, () -> A);
        assertEquals(B, t.read(true, () -> ERROR, () -> B));
        now[0] += 5000;
        assertEquals(B, t.read(true, () -> A, () -> B));
    }

    @Test public void connectionChangeClearsProofAndCooldown() throws Exception {
        ExperimentalRootLayerListTransport t =
                new ExperimentalRootLayerListTransport(() -> 1000, null, s -> {});
        Object first = new Object();
        t.setConnection(first);
        t.read(true, () -> A, () -> A);
        t.setConnection(first);
        assertEquals(B, t.read(true, () -> B, () -> { throw new AssertionError(); }));
        t.setConnection(new Object());
        assertEquals(B, t.read(true, () -> A, () -> B));
        t.setConnection(new Object());
        assertEquals(A, t.read(true, () -> A, () -> A));
    }

    @Test public void disabledNeverUsesDirectAndClearsVerification() throws Exception {
        ExperimentalRootLayerListTransport t =
                new ExperimentalRootLayerListTransport(() -> 1000, null, s -> {});
        t.read(true, () -> A, () -> A);
        assertEquals(B, t.read(false, () -> { throw new AssertionError(); }, () -> B));
        assertEquals(B, t.read(true, () -> A, () -> B));
    }

    @Test public void emptyAndPermissionDeniedNeverEarnVerification() throws Exception {
        long[] now = {1000};
        ExperimentalRootLayerListTransport t =
                new ExperimentalRootLayerListTransport(() -> now[0], null, s -> {});
        assertEquals(A, t.read(true, () -> "", () -> A));
        now[0] += 5000;
        assertEquals(B, t.read(true, () -> "Permission Denial", () -> B));
    }
}
