package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.Assert.*;

public class EagerForegroundVerificationTest {
    static final String A = "com.example.a", B = "com.example.b";
    private ExperimentalForegroundTransport gate() {
        return new ExperimentalForegroundTransport(s -> {}, 5000, "task", "baseline");
    }

    @Test public void eagerCannotBootstrapTrustAndNeverRunsBaseline() {
        ExperimentalForegroundTransport g = gate();
        assertEquals("", g.readEager(true, this, 1, () -> { throw new AssertionError(); }));
        assertEquals(A, g.read(true, this, 2, () -> A, () -> A));
        assertEquals(B, g.readEager(true, this, 3, () -> B));
        assertEquals("", g.readEager(true, this, 5002, () -> { throw new AssertionError(); }));
        assertEquals("", g.readEager(true, new Object(), 4, () -> { throw new AssertionError(); }));
    }

    @Test public void mismatchForcesNextRealQueryAndBlocksEagerUntilVerified() {
        ExperimentalForegroundTransport g = gate();
        assertEquals(A, g.read(true, this, 1, () -> A, () -> A));
        assertEquals(B, g.read(true, this, 5001, () -> A, () -> B));
        assertEquals("", g.readEager(true, this, 7001, () -> { throw new AssertionError(); }));
        assertEquals(B, g.read(true, this, 7001, () -> { throw new AssertionError(); }, () -> B, () -> B));
        assertEquals(A, g.readEager(true, this, 7002, () -> A));
    }

    @Test public void failedEagerDefersFallbackToRegularWorker() {
        ExperimentalForegroundTransport g = gate();
        assertEquals(A, g.read(true, this, 1, () -> A, () -> A));
        assertEquals("", g.readEager(true, this, 2, () -> ExperimentalLatencyTransport.ERROR_PREFIX + "timeout"));
        assertEquals("", g.readEager(true, this, 3, () -> { throw new AssertionError(); }));
        assertEquals(B, g.read(true, this, 4, () -> { throw new AssertionError(); }, () -> B, () -> B));
    }
}
