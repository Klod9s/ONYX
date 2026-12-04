package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class ExperimentalCounterTransportTest {
    private static final String PKG = "com.example.game";
    private static SfCounterReading reading(long count) {
        return new SfCounterReading("SurfaceView com.example.game#1", count);
    }
    @Test public void bracketsLegacyThenUsesDirectForVerifiedLayer() throws Exception {
        long[] now = {1000};
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> now[0], null);
        long[] count = {100};
        SfCounterReading first = t.read(true, PKG,
                () -> { now[0] += 10; return reading(count[0]++); },
                () -> { now[0] += 10; return reading(count[0]++); });
        assertEquals(102, first.frames);
        assertEquals(103, t.read(true, PKG, () -> reading(103),
                () -> { throw new AssertionError("legacy called"); }).frames);
    }

    @Test public void mismatchedLayerFallsBackAndCoolsDown() throws Exception {
        long[] now = {1000};
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> now[0], null);
        SfCounterReading other = new SfCounterReading("SurfaceView com.example.game#2", 200);
        assertSame(other, t.read(true, PKG, () -> reading(100), () -> other));
        assertSame(other, t.read(true, PKG,
                () -> { throw new AssertionError("cooldown ignored"); }, () -> other));
    }

    @Test public void rejectedBracketCannotVerify() throws Exception {
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> 1000, null);
        assertEquals(110, t.read(true, PKG, () -> reading(100), () -> reading(110)).frames);
        assertEquals(111, t.read(true, PKG,
                () -> { throw new AssertionError("cooldown ignored"); }, () -> reading(111)).frames);
    }

    @Test public void disabledClearsProofsAndDoesNotCallDirect() throws Exception {
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> 1000, null);
        t.read(true, PKG, () -> reading(100), () -> reading(100));
        assertEquals(101, t.read(false, PKG,
                () -> { throw new AssertionError("disabled"); }, () -> reading(101)).frames);
        assertEquals(102, t.read(true, PKG, () -> reading(102), () -> reading(102)).frames);
    }

    @Test public void newConnectionMustReverifyCounter() throws Exception {
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> 1000, null);
        Object first = new Object();
        t.setConnection(first);
        t.read(true, PKG, () -> reading(100), () -> reading(100));
        t.setConnection(first);
        assertEquals(101, t.read(true, PKG, () -> reading(101),
                () -> { throw new AssertionError("same connection lost proof"); }).frames);
        t.setConnection(new Object());
        java.util.concurrent.atomic.AtomicInteger legacy = new java.util.concurrent.atomic.AtomicInteger();
        assertEquals(102, t.read(true, PKG, () -> reading(102),
                () -> { legacy.incrementAndGet(); return reading(102); }).frames);
        assertEquals(1, legacy.get());
    }

    @Test public void failedDirectFallsBack() throws Exception {
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> 1000, null);
        assertEquals(100, t.read(true, PKG, () -> null, () -> reading(100)).frames);
    }

    @Test public void parserSharesSelectionAndCompactReply() {
        String dump = "VRI-com.example.game#2\nframe=200\n"
                + "RequestedLayerState{SurfaceView com.example.game#1 parentId=2}\nframe=100\n";
        SfCounterReading parsed = SfCounterReading.parse(dump, PKG);
        assertNotNull(parsed);
        assertEquals("SurfaceView com.example.game#1", parsed.layer);
        assertEquals(100, parsed.frames);
        SfCounterReading decoded = SfCounterReading.decode(parsed.encode(), PKG);
        assertNotNull(decoded);
        assertEquals(parsed.layer, decoded.layer);
        assertEquals(parsed.frames, decoded.frames);
        assertNull(SfCounterReading.decode(parsed.encode(), "com.other"));
    }
}
