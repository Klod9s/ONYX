package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public class StructuredForegroundTransportTest {
    private static final String A = "com.example.game";
    private static final String B = "com.android.systemui";

    private static ExperimentalForegroundTransport gate(List<String> logs) {
        return new ExperimentalForegroundTransport(logs::add,
                ExperimentalForegroundTransport.ROOT_TASK_RECHECK_MS,
                "structured Binder", "previous lookup");
    }

    @Test public void verifiedQuerySkipsDumpsUntilAudit() {
        List<String> logs = new ArrayList<>();
        ExperimentalForegroundTransport t = gate(logs);
        assertEquals(A, t.read(true, this, 1, () -> A, () -> A));
        assertEquals(A, t.read(true, this, 4999, () -> A, () -> { throw new AssertionError(); }));
        assertEquals(1, logs.size());
        assertTrue(logs.get(0).contains("Verified structured Binder"));
        // Root task stays the game while the actual window focus changes.
        assertEquals(B, t.read(true, this, 5001, () -> A, () -> B));
        assertEquals(B, t.read(true, this, 6000, () -> { throw new AssertionError(); }, () -> B));
        assertEquals(A, t.read(true, this, 7001, () -> A, () -> A));
    }

    @Test public void changedTaskRequiresVerificationBeforePublication() {
        ExperimentalForegroundTransport t = gate(new ArrayList<>());
        assertEquals(A, t.read(true, this, 1, () -> A, () -> A));
        assertEquals(A, t.read(true, this, 1001, () -> B, () -> A));
    }

    @Test public void unsupportedOrTimedOutQueryUsesPreviousLookupAndRecovers() {
        List<String> logs = new ArrayList<>();
        ExperimentalForegroundTransport t = gate(logs);
        for (int i = 0; i < 3; i++) {
            assertEquals(A, t.read(true, this, 1 + i * 2000,
                    () -> ExperimentalLatencyTransport.ERROR_PREFIX + "structured query timed out",
                    () -> A));
        }
        assertEquals(A, t.read(true, this, 10000, () -> { throw new AssertionError(); }, () -> A));
        assertEquals(B, t.read(true, this, 34001, () -> B, () -> B));
        assertTrue(logs.stream().anyMatch(s -> s.contains("previous lookup")));
    }

    @Test public void disabledAndMissingHelperNeverQuery() {
        ExperimentalForegroundTransport t = gate(new ArrayList<>());
        assertEquals(A, t.read(false, this, 1, () -> { throw new AssertionError(); }, () -> A));
        assertEquals(A, t.read(true, null, 1, () -> { throw new AssertionError(); }, () -> A));
    }

    @Test public void nestedFallbackNeverReturnsErrorAsPackage() {
        ExperimentalForegroundTransport t = gate(new ArrayList<>());
        ExperimentalForegroundTransport fallback = new ExperimentalForegroundTransport(s -> {});
        assertEquals(A, t.read(true, this, 1,
                () -> { throw new SecurityException(); },
                () -> fallback.read(true, this, 1, () -> A, () -> A)));
        assertEquals("", t.read(true, this, 5000, () -> null,
                () -> ExperimentalLatencyTransport.ERROR_PREFIX + "failure"));
    }

    @Test public void newConnectionMustReverify() {
        ExperimentalForegroundTransport t = gate(new ArrayList<>());
        assertEquals(A, t.read(true, this, 1, () -> A, () -> A));
        assertEquals(B, t.read(true, new Object(), 100, () -> A, () -> B));
    }
}
