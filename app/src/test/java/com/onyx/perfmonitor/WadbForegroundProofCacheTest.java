package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WadbForegroundProofCacheTest {
    private static final String A = "com.example.one";
    private static final String B = "com.example.two";

    @Test public void onlyDifferentOwnerCanConsumeExactProofOnce() {
        WadbForegroundProofCache cache = new WadbForegroundProofCache();
        Object first = new Object(), next = new Object();
        cache.configure(15);
        cache.verified(first, 15, A, 1000);
        assertFalse(cache.reuse(first, 15, A, 1100));
        assertFalse(cache.reuse(next, 15, B, 1100));
        assertTrue(cache.reuse(next, 15, A, 1100));
        assertFalse(cache.reuse(new Object(), 15, A, 1101));
    }

    @Test public void expiresAndDoesNotSurvivePolicyChangeOrReconnect() {
        WadbForegroundProofCache cache = new WadbForegroundProofCache();
        Object first = new Object(), next = new Object();
        cache.configure(15);
        cache.verified(first, 15, A, 1000);
        assertFalse(cache.reuse(next, 15, A, 6000));
        cache.verified(first, 15, A, 7000);
        cache.configure(7);
        cache.configure(15);
        assertFalse(cache.reuse(next, 15, A, 7001));
        cache.verified(first, 15, A, 8000);
        assertFalse(new WadbForegroundProofCache().reuse(next, 15, A, 8001));
        cache.clear(15);
        assertFalse(cache.reuse(next, 15, A, 8001));
    }

    @Test public void importedProofDoesNotPromoteWindowGate() {
        ExperimentalForegroundTransport gate = new ExperimentalForegroundTransport(s -> {});
        Object owner = new Object();
        int[] uses = {0}, audits = {0};
        ExperimentalForegroundTransport.HandoffProof proof =
                new ExperimentalForegroundTransport.HandoffProof() {
            public boolean reuse(String pkg, long now) { return A.equals(pkg) && uses[0]++ == 0; }
            public void verified(String pkg, long now) { audits[0]++; }
            public void invalidate() {}
        };
        assertEquals(A, gate.read(true, owner, 1000, () -> A, () -> A,
                () -> { throw new AssertionError("unnecessary shell audit"); }, proof));
        assertEquals(0, audits[0]);
        assertEquals("", gate.readEager(true, owner, 1001,
                () -> { throw new AssertionError("imported proof promoted"); }));
        assertEquals(A, gate.read(true, owner, 1100, () -> A, () -> A, () -> A, proof));
        assertEquals(1, audits[0]);
    }

    @Test public void mismatchRetainsLegacyAndInvalidatesProof() {
        ExperimentalForegroundTransport gate = new ExperimentalForegroundTransport(s -> {});
        int[] invalidations = {0};
        ExperimentalForegroundTransport.HandoffProof proof =
                new ExperimentalForegroundTransport.HandoffProof() {
            public boolean reuse(String pkg, long now) { return false; }
            public void verified(String pkg, long now) { throw new AssertionError(); }
            public void invalidate() { invalidations[0]++; }
        };
        assertEquals(B, gate.read(true, this, 1000, () -> A, () -> A, () -> B, proof));
        assertEquals(1, invalidations[0]);
    }
}
