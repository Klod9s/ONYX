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

    @Test public void directFailureReasonIsPreservedAndCooldownUnchanged() throws Exception {
        long[] now = {1000};
        FpsProbeStats stats = new FpsProbeStats();
        stats.begin(true);
        java.util.List<String> logs = new java.util.ArrayList<>();
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> now[0], stats, logs::add);
        assertEquals(100, t.read(true, PKG, () -> SfCounterReading.decodeDirect(
                ExperimentalLatencyTransport.ERROR_PREFIX + "direct dump pipe timeout", PKG),
                () -> reading(100)).frames);
        assertEquals(1, logs.size());
        assertTrue(logs.get(0).contains("direct-before"));
        assertTrue(logs.get(0).contains("direct dump pipe timeout"));
        now[0] += 14999;
        assertEquals(101, t.read(true, PKG, () -> { throw new AssertionError("cooldown ignored"); },
                () -> reading(101)).frames);
        now[0]++;
        assertEquals(102, t.read(true, PKG, () -> reading(102), () -> reading(102)).frames);
    }

    @Test public void distinguishesMalformedAndEmptyDirectReplies() throws Exception {
        for (String raw : new String[]{"", "not a counter", null}) {
            try {
                SfCounterReading.decodeDirect(raw, PKG);
                fail("accepted invalid reply");
            } catch (SfCounterReading.DirectFailure failure) {
                assertTrue(failure.getMessage().contains(raw == null ? "null reply"
                        : raw.isEmpty() ? "empty compact reply" : "malformed compact"));
            }
        }
        assertEquals(100, SfCounterReading.decodeDirect(reading(100).encode(), PKG).frames);
    }

    @Test public void verificationRejectionIsLoggedOnlyWithDiagnostics() throws Exception {
        FpsProbeStats stats = new FpsProbeStats();
        java.util.List<String> logs = new java.util.ArrayList<>();
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> 1000, stats, logs::add);
        SfCounterReading other = new SfCounterReading("SurfaceView com.example.game#2", 200);
        assertSame(other, t.read(true, PKG, () -> reading(100), () -> other));
        assertTrue(logs.isEmpty());
        t.setConnection(new Object());
        stats.begin(true);
        assertSame(other, t.read(true, PKG, () -> reading(100), () -> other));
        assertEquals(1, logs.size());
        assertTrue(logs.get(0).contains("verify-middle"));
        assertTrue(logs.get(0).contains("layer identity changed"));
    }

    private static SfCounterReading missingCounter() throws SfCounterReading.DirectFailure {
        return SfCounterReading.decodeDirect(
                ExperimentalLatencyTransport.ERROR_PREFIX + SfCounterReading.NO_MATCHING_COUNTER, PKG);
    }

    @Test public void missingDirectCounterRetriesAfterOneSecondAndReverifies() throws Exception {
        long[] now = {1000};
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> now[0], null);
        // Establish a proof first: a missing read must invalidate it.
        t.read(true, PKG, () -> reading(99), () -> reading(99));
        assertEquals(100, t.read(true, PKG, ExperimentalCounterTransportTest::missingCounter,
                () -> reading(100)).frames);
        now[0] += 999;
        assertEquals(101, t.read(true, PKG, () -> { throw new AssertionError("early retry"); },
                () -> reading(101)).frames);
        now[0]++;
        java.util.concurrent.atomic.AtomicInteger directReads = new java.util.concurrent.atomic.AtomicInteger();
        assertEquals(102, t.read(true, PKG, () -> {
            directReads.incrementAndGet(); return reading(102);
        }, () -> reading(102)).frames);
        assertEquals(2, directReads.get());
        assertEquals(103, t.read(true, PKG, () -> reading(103),
                () -> { throw new AssertionError("proof not restored"); }).frames);
    }

    @Test public void missingDirectAfterKeepsShortCooldownAndReturnsLegacy() throws Exception {
        long[] now = {1000};
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> now[0], null);
        java.util.concurrent.atomic.AtomicInteger directReads = new java.util.concurrent.atomic.AtomicInteger();
        assertEquals(101, t.read(true, PKG, () -> directReads.getAndIncrement() == 0
                ? reading(100) : missingCounter(), () -> reading(101)).frames);
        now[0] += 999;
        assertEquals(102, t.read(true, PKG, () -> { throw new AssertionError("early retry"); },
                () -> reading(102)).frames);
        now[0]++;
        directReads.set(0);
        assertEquals(103, t.read(true, PKG, () -> {
            directReads.incrementAndGet(); return reading(103);
        }, () -> reading(103)).frames);
        assertEquals(2, directReads.get());
    }

    @Test public void unavailableLegacyRetriesAfterTwoSecondsWithoutTrustingDirect() throws Exception {
        long[] now = {1000};
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> now[0], null);
        assertNull(t.read(true, PKG, () -> reading(100), () -> null));
        now[0] += 1999;
        assertEquals(101, t.read(true, PKG, () -> { throw new AssertionError("early retry"); },
                () -> reading(101)).frames);
        now[0]++;
        java.util.concurrent.atomic.AtomicInteger directReads = new java.util.concurrent.atomic.AtomicInteger();
        assertEquals(102, t.read(true, PKG, () -> {
            directReads.incrementAndGet(); return reading(102);
        }, () -> reading(102)).frames);
        assertEquals(2, directReads.get());
    }

    @Test public void changedLayerRetriesAfterTwoSecondsButInvalidMovementKeepsLongCooldown() throws Exception {
        long[] now = {1000};
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> now[0], null);
        SfCounterReading other = new SfCounterReading("SurfaceView com.example.game#2", 200);
        assertSame(other, t.read(true, PKG, () -> reading(100), () -> other));
        now[0] += 1999;
        assertSame(other, t.read(true, PKG, () -> { throw new AssertionError("early retry"); }, () -> other));
        now[0]++;
        assertEquals(110, t.read(true, PKG, () -> reading(100), () -> reading(110)).frames);
        now[0] += 14999;
        assertEquals(111, t.read(true, PKG, () -> { throw new AssertionError("unsafe early retry"); },
                () -> reading(111)).frames);
        now[0]++;
        assertEquals(112, t.read(true, PKG, () -> reading(112), () -> reading(112)).frames);
    }

    @Test public void malformedReplyKeepsLongCooldown() throws Exception {
        long[] now = {1000};
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> now[0], null);
        assertEquals(100, t.read(true, PKG, () -> SfCounterReading.decodeDirect("bad reply", PKG),
                () -> reading(100)).frames);
        now[0] += 14999;
        assertEquals(101, t.read(true, PKG, () -> { throw new AssertionError("early retry"); },
                () -> reading(101)).frames);
        now[0]++;
        assertEquals(102, t.read(true, PKG, () -> reading(102), () -> reading(102)).frames);
    }

    @Test public void consecutiveTransientFailuresBackOffAndCapUntilVerification() throws Exception {
        long[] now = {1000};
        FpsProbeStats stats = new FpsProbeStats();
        stats.begin(true);
        java.util.List<String> logs = new java.util.ArrayList<>();
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> now[0], stats, logs::add);
        for (long delay : new long[]{1000, 2000, 4000, 8000, 8000}) {
            assertNull(t.read(true, PKG, ExperimentalCounterTransportTest::missingCounter, () -> null));
            assertTrue(logs.get(logs.size() - 1).endsWith("cooldown=" + delay + "ms"));
            now[0] += delay - 1;
            assertNull(t.read(true, PKG, () -> { throw new AssertionError("early retry"); }, () -> null));
            now[0]++;
        }
        assertEquals(100, t.read(true, PKG, () -> reading(100), () -> reading(100)).frames);
        assertNull(t.read(true, PKG, ExperimentalCounterTransportTest::missingCounter, () -> null));
        assertTrue(logs.get(logs.size() - 1).endsWith("cooldown=1000ms"));
    }

    @Test public void mixedTransientReasonsShareStreakAndLegacySuccessDoesNotResetIt() throws Exception {
        long[] now = {1000};
        FpsProbeStats stats = new FpsProbeStats();
        stats.begin(true);
        java.util.List<String> logs = new java.util.ArrayList<>();
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> now[0], stats, logs::add);
        assertEquals(100, t.read(true, PKG, ExperimentalCounterTransportTest::missingCounter,
                () -> reading(100)).frames);
        now[0] += 1000;
        assertNull(t.read(true, PKG, () -> reading(101), () -> null));
        assertTrue(logs.get(logs.size() - 1).endsWith("cooldown=2000ms"));
        now[0] += 2000;
        assertEquals(102, t.read(true, PKG, ExperimentalCounterTransportTest::missingCounter,
                () -> reading(102)).frames);
        assertTrue(logs.get(logs.size() - 1).endsWith("cooldown=4000ms"));
        now[0] += 4000;
        assertEquals(103, t.read(true, PKG, () -> SfCounterReading.decodeDirect(
                ExperimentalLatencyTransport.ERROR_PREFIX + "direct dump pipe timeout", PKG),
                () -> reading(103)).frames);
        assertTrue(logs.get(logs.size() - 1).endsWith("cooldown=15000ms"));
    }

    @Test public void transientBackoffIsScopedToPackageAndConnection() throws Exception {
        long[] now = {1000};
        FpsProbeStats stats = new FpsProbeStats();
        stats.begin(true);
        java.util.List<String> logs = new java.util.ArrayList<>();
        ExperimentalCounterTransport t = new ExperimentalCounterTransport(() -> now[0], stats, logs::add);
        Object connection = new Object();
        t.setConnection(connection);
        assertNull(t.read(true, PKG, ExperimentalCounterTransportTest::missingCounter, () -> null));
        now[0] += 1000;
        assertNull(t.read(true, PKG, ExperimentalCounterTransportTest::missingCounter, () -> null));
        assertTrue(logs.get(logs.size() - 1).endsWith("cooldown=2000ms"));
        assertNull(t.read(true, "com.example.other", ExperimentalCounterTransportTest::missingCounter, () -> null));
        assertTrue(logs.get(logs.size() - 1).endsWith("cooldown=1000ms"));
        t.setConnection(connection);
        assertNull(t.read(true, PKG, () -> { throw new AssertionError("same connection cleared cooldown"); }, () -> null));
        t.setConnection(new Object());
        assertNull(t.read(true, PKG, ExperimentalCounterTransportTest::missingCounter, () -> null));
        assertTrue(logs.get(logs.size() - 1).endsWith("cooldown=1000ms"));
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
