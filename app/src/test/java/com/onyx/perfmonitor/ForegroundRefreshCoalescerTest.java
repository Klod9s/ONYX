package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import static org.junit.Assert.*;

public class ForegroundRefreshCoalescerTest {
    @Test public void burstQueuesOneRefreshOfNewestPackage() {
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        AtomicReference<String> latest = new AtomicReference<>(), applied = new AtomicReference<>();
        ForegroundRefreshCoalescer c = new ForegroundRefreshCoalescer(
                queue::offer, queue::remove, () -> applied.set(latest.get()));
        latest.set("hidden");
        c.request();
        latest.set("visible");
        c.request();
        latest.set("another");
        c.request();
        assertEquals(1, queue.size());
        queue.remove().run();
        assertEquals("another", applied.get());
        assertTrue(queue.isEmpty());
    }

    @Test public void eventDuringRefreshSchedulesOneFollowup() {
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        AtomicInteger count = new AtomicInteger();
        ForegroundRefreshCoalescer[] ref = new ForegroundRefreshCoalescer[1];
        ref[0] = new ForegroundRefreshCoalescer(queue::offer, queue::remove, () -> {
            if (count.incrementAndGet() == 1) {
                ref[0].request();
                ref[0].request();
            }
        });
        ref[0].request();
        queue.remove().run();
        assertEquals(1, queue.size());
        queue.remove().run();
        assertEquals(2, count.get());
        assertTrue(queue.isEmpty());
    }

    @Test public void closeCancelsAndRejectsLateRequests() {
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        AtomicInteger count = new AtomicInteger();
        ForegroundRefreshCoalescer c = new ForegroundRefreshCoalescer(
                queue::offer, queue::remove, count::incrementAndGet);
        c.request();
        Runnable late = queue.peek();
        c.close();
        c.request();
        late.run();
        assertTrue(queue.isEmpty());
        assertEquals(0, count.get());
    }

    @Test public void cancelPendingAllowsLaterRequests() {
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        AtomicInteger count = new AtomicInteger();
        ForegroundRefreshCoalescer c = new ForegroundRefreshCoalescer(
                queue::offer, queue::remove, count::incrementAndGet);
        c.request();
        c.cancelPending();
        assertTrue(queue.isEmpty());
        c.request();
        queue.remove().run();
        assertEquals(1, count.get());
    }

    @Test public void rejectedPostDoesNotLeavePendingStuck() {
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        AtomicInteger attempts = new AtomicInteger(), count = new AtomicInteger();
        ForegroundRefreshCoalescer c = new ForegroundRefreshCoalescer(
                task -> attempts.incrementAndGet() > 1 && queue.offer(task),
                queue::remove, count::incrementAndGet);
        c.request();
        assertTrue(queue.isEmpty());
        c.request();
        queue.remove().run();
        assertEquals(1, count.get());
    }
}
