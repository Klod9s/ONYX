package com.onyx.perfmonitor;

import java.util.ArrayDeque;
import org.junit.Test;
import static org.junit.Assert.*;

public class ShizukuGpuHandoffTest {
    @Test public void completedMissRetainsBoundedBackoffAcrossCompatibleOwners() {
        ShizukuGpuDiscovery d = new ShizukuGpuDiscovery(Runnable::run);
        d.scopePreservingRetry(this, this, 1, 1, 3);
        assertTrue(d.start(0, () -> null));
        assertTrue(d.start(15000, () -> null));
        d.scopePreservingRetry(this, this, 2, 1, 3);
        assertFalse(d.start(44999, () -> null));
        assertTrue(d.start(45000, () -> null));
    }

    @Test public void inFlightAndUnconsumedRepliesCannotCrossOwners() {
        ArrayDeque<Runnable> q = new ArrayDeque<>();
        ShizukuGpuDiscovery d = new ShizukuGpuDiscovery(q::add);
        d.scopePreservingRetry(this, this, 1, 1, 3);
        assertTrue(d.start(100, () -> "old"));
        d.scopePreservingRetry(this, this, 2, 1, 3);
        assertTrue(d.start(101, () -> "new"));
        q.remove().run();
        assertNull(d.take());
        q.remove().run();
        d.scopePreservingRetry(this, this, 3, 1, 3);
        assertNull(d.take());
        assertTrue(d.start(102, () -> "fresh"));
        q.remove().run();
        assertEquals("fresh", d.take());
    }

    @Test public void incompatibleScopeAndExplicitResetDiscardRetry() {
        ShizukuGpuDiscovery d = new ShizukuGpuDiscovery(Runnable::run);
        Object helper = new Object(), screen = new Object();
        d.scopePreservingRetry(helper, screen, 1, 1, 3);
        assertTrue(d.start(0, () -> null));
        d.scopePreservingRetry(helper, screen, 2, 2, 3);
        assertTrue(d.start(1, () -> null));
        d.scopePreservingRetry(helper, screen, 3, 2, 1);
        assertTrue(d.start(2, () -> null));
        screen = new Object();
        d.scopePreservingRetry(helper, screen, 4, 2, 1);
        assertTrue(d.start(3, () -> null));
        helper = new Object();
        d.scopePreservingRetry(helper, screen, 5, 2, 1);
        assertTrue(d.start(4, () -> null));
        d.reset();
        d.scopePreservingRetry(helper, screen, 6, 2, 1);
        assertTrue(d.start(5, () -> null));
    }

    @Test public void ordinaryScopeAndOneShotOwnerRemainFresh() {
        ShizukuGpuDiscovery d = new ShizukuGpuDiscovery(Runnable::run);
        d.scope(this, this, 1, 1, 3);
        assertTrue(d.start(0, () -> null));
        d.scope(this, this, 2, 1, 3);
        assertTrue(d.start(1, () -> null));
        d.scopePreservingRetry(this, this, 0, 1, 3);
        assertTrue(d.start(2, () -> null));
        d.scopePreservingRetry(this, this, 3, 1, 3);
        assertTrue(d.start(3, () -> null));
    }

    @Test public void consumedReplyKeepsOnlyTimingAndRetrySoonOverridesIt() {
        ShizukuGpuDiscovery d = new ShizukuGpuDiscovery(Runnable::run);
        d.scopePreservingRetry(this, this, 1, 1, 3);
        assertTrue(d.start(100, () -> "paths"));
        assertEquals("paths", d.take());
        d.scopePreservingRetry(this, this, 2, 1, 3);
        assertNull(d.take());
        assertFalse(d.start(101, () -> null));
        d.retrySoon();
        assertTrue(d.start(102, () -> null));
    }
}
