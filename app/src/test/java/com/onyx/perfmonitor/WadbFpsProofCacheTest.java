package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WadbFpsProofCacheTest {
    private static final String PKG = "com.example.game";
    private static final String LAYER = "SurfaceView com.example.game#1";
    private static final String A = "8333333\n0 100 0\n0 200 0\n0 300 0\n";
    private static final String B = "8333333\n0 200 0\n0 300 0\n0 400 0\n";
    private static WadbFpsProofCache.Access access(WadbFpsProofCache cache) {
        return new WadbFpsProofCache.Access() {
            public boolean matches(String key, String layer, long now) { return cache.matches(key, layer, now); }
            public void verified(String key, String layer, long now) { cache.verified(key, layer, now); }
            public void revoke(String key) { cache.revoke(key); }
            public void clear() { cache.clear(); }
        };
    }

    @Test public void exactProofExpiresWithoutSlidingAndDoesNotCrossConnection() {
        WadbFpsProofCache cache = new WadbFpsProofCache();
        cache.verified(PKG, LAYER, 1000);
        assertTrue(cache.matches(PKG, LAYER, 15999));
        assertFalse(cache.matches(PKG, LAYER, 16000));
        cache.verified(PKG, LAYER, 20000);
        assertFalse(new WadbFpsProofCache().matches(PKG, LAYER, 20001));
        assertFalse(cache.matches(PKG, LAYER + "new", 20001));
        assertFalse(cache.matches(PKG, LAYER, 20002));
        cache.verified(PKG, LAYER, 30000);
        cache.clear();
        assertFalse(cache.matches(PKG, LAYER, 30001));
    }

    @Test public void counterOwnerHandoffUsesFreshDirectAndRecordingAudits() throws Exception {
        long[] now = {1000};
        WadbFpsProofCache.Access cache = access(new WadbFpsProofCache());
        ExperimentalCounterTransport first = new ExperimentalCounterTransport(() -> now[0], null);
        first.setHandoffProofs(cache);
        first.read(true, PKG, () -> new SfCounterReading(LAYER, 100),
                () -> new SfCounterReading(LAYER, 100));
        ExperimentalCounterTransport next = new ExperimentalCounterTransport(() -> now[0], null);
        next.setHandoffProofs(cache);
        now[0] += 100;
        assertEquals(200, next.read(true, PKG, () -> new SfCounterReading(LAYER, 200),
                () -> { throw new AssertionError("unnecessary audit"); }).frames);
        java.util.concurrent.atomic.AtomicInteger audits = new java.util.concurrent.atomic.AtomicInteger();
        next.read(true, PKG, () -> false, () -> false,
                () -> new SfCounterReading(LAYER, 201),
                () -> { audits.incrementAndGet(); return new SfCounterReading(LAYER, 201); });
        assertEquals(1, audits.get());
    }

    @Test public void latencyHandoffRequiresPopulatedReplyAndDoesNotPromoteRecordingProof() throws Exception {
        WadbFpsProofCache.Access cache = access(new WadbFpsProofCache());
        ExperimentalLatencyTransport first = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        first.setHandoffProofs(cache);
        first.read(true, LAYER, () -> A, () -> B);
        ExperimentalLatencyTransport next = new ExperimentalLatencyTransport(s -> {}, () -> 1100);
        next.setHandoffProofs(cache);
        assertEquals(A, next.read(true, LAYER, () -> A,
                () -> { throw new AssertionError("unnecessary audit"); }));
        assertEquals(B, next.read(true, false, LAYER, () -> A, () -> B));
    }

    @Test public void sparseReplyRevokesHandoffProof() throws Exception {
        WadbFpsProofCache.Access cache = access(new WadbFpsProofCache());
        ExperimentalLatencyTransport first = new ExperimentalLatencyTransport(s -> {}, () -> 1000);
        first.setHandoffProofs(cache);
        first.read(true, LAYER, () -> A, () -> B);
        ExperimentalLatencyTransport next = new ExperimentalLatencyTransport(s -> {}, () -> 1100);
        next.setHandoffProofs(cache);
        String idle = "8333333\n0 0 0\n";
        assertEquals(idle, next.read(true, LAYER, () -> idle, () -> idle));
        assertFalse(cache.matches("latency:" + LAYER, LAYER, 1200));
    }
}
