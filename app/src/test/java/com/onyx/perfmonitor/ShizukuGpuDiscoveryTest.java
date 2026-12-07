package com.onyx.perfmonitor;

import java.util.ArrayDeque;
import java.util.concurrent.RejectedExecutionException;
import org.junit.Test;
import static org.junit.Assert.*;

public class ShizukuGpuDiscoveryTest {
    @Test public void scanIsAsynchronousAndResultConsumedOnce() {
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        ShizukuGpuDiscovery discovery = new ShizukuGpuDiscovery(queue::add);
        discovery.scope(this, this, 1, 1, 1);
        assertTrue(discovery.start(100, () -> "paths"));
        assertNull(discovery.take());
        assertFalse(discovery.start(101, () -> "duplicate"));
        queue.remove().run();
        assertEquals("paths", discovery.take());
        assertNull(discovery.take());
        assertFalse(discovery.start(15099, () -> "too soon"));
        assertTrue(discovery.start(15100, () -> "retry"));
    }

    @Test public void retiredOwnerProfileAndScreenRejectOldResults() {
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        ShizukuGpuDiscovery discovery = new ShizukuGpuDiscovery(queue::add);
        Object screen = new Object();
        discovery.scope(this, screen, 1, 1, 1);
        assertTrue(discovery.start(100, () -> "old"));
        discovery.scope(this, screen, 2, 1, 1);
        assertTrue(discovery.start(101, () -> "new"));
        queue.remove().run();
        assertNull(discovery.take());
        queue.remove().run();
        assertEquals("new", discovery.take());
        discovery.scope(this, screen, 2, 2, 1);
        assertTrue(discovery.start(102, () -> "old profile"));
        discovery.scope(this, new Object(), 2, 2, 1);
        queue.remove().run();
        assertNull(discovery.take());
    }

    @Test public void repeatedDiscoveryBacksOffAndProgressResetsDelay() {
        ShizukuGpuDiscovery discovery = new ShizukuGpuDiscovery(Runnable::run);
        discovery.scope(this, this, 1, 1, 1);
        assertTrue(discovery.start(0, () -> null));
        assertFalse(discovery.start(14999, () -> null));
        assertTrue(discovery.start(15000, () -> null));
        assertFalse(discovery.start(44999, () -> null));
        assertTrue(discovery.start(45000, () -> "paths"));
        assertEquals("paths", discovery.take());
        discovery.noteProgress();
        assertFalse(discovery.start(59999, () -> null));
        assertTrue(discovery.start(60000, () -> null));
        discovery.retrySoon();
        assertTrue(discovery.start(60001, () -> null));
    }

    @Test public void busyLaneDoesNotQueueOrConsumeRetryBudget() {
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        boolean[] busy = {true};
        ShizukuGpuDiscovery discovery = new ShizukuGpuDiscovery(task -> {
            if (busy[0]) throw new RejectedExecutionException();
            queue.add(task);
        });
        discovery.scope(this, this, 1, 1, 1);
        assertFalse(discovery.start(100, () -> "paths"));
        busy[0] = false;
        assertTrue(discovery.start(101, () -> "paths"));
        queue.remove().run();
        discovery.reset();
        assertNull(discovery.take());
    }
}
