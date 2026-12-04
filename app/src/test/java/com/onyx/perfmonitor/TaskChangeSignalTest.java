package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.ArrayDeque;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.Assert.*;

public class TaskChangeSignalTest {
    private static final class Timer extends ScheduledThreadPoolExecutor {
        final ArrayDeque<Runnable> queued = new ArrayDeque<>();
        Timer() { super(1); }
        @Override public ScheduledFuture<?> schedule(Runnable task, long delay, TimeUnit unit) {
            assertEquals(75, unit.toMillis(delay));
            queued.add(task);
            return null;
        }
        void dispatch() { queued.remove().run(); }
    }

    @Test public void burstsCoalesceWithoutNotifyingOnCallbackThread() {
        Timer timer = new Timer();
        AtomicLong now = new AtomicLong();
        AtomicInteger calls = new AtomicInteger();
        TaskChangeSignal signal = new TaskChangeSignal(timer, now::get);
        signal.subscribe("app", calls::incrementAndGet);
        for (int i = 0; i < 20; i++) signal.trigger();
        assertEquals(0, calls.get());
        assertEquals(1, timer.queued.size());
        timer.dispatch();
        assertEquals(1, calls.get());
        signal.trigger();
        timer.dispatch();
        assertEquals(2, calls.get());
        timer.shutdownNow();
    }

    @Test public void multipleClientsReceiveOneSignalAndLeaseExpires() {
        Timer timer = new Timer();
        AtomicLong now = new AtomicLong();
        AtomicInteger first = new AtomicInteger(), second = new AtomicInteger();
        TaskChangeSignal signal = new TaskChangeSignal(timer, now::get);
        signal.subscribe("dashboard", first::incrementAndGet);
        signal.subscribe("overlay", second::incrementAndGet);
        signal.trigger();
        timer.dispatch();
        assertEquals(1, first.get());
        assertEquals(1, second.get());
        now.set(11_999);
        signal.subscribe("overlay", second::incrementAndGet);
        now.set(12_000);
        signal.trigger();
        timer.dispatch();
        assertEquals(1, first.get());
        assertEquals(2, second.get());
        signal.clear();
        signal.trigger();
        assertTrue(timer.queued.isEmpty());
        timer.shutdownNow();
    }

    @Test public void unsubscribeBeforeDispatchPreventsNotification() {
        Timer timer = new Timer();
        AtomicInteger calls = new AtomicInteger();
        TaskChangeSignal signal = new TaskChangeSignal(timer, () -> 1);
        signal.subscribe("old", calls::incrementAndGet);
        signal.trigger();
        signal.clear();
        timer.dispatch();
        assertEquals(0, calls.get());
        timer.shutdownNow();
    }
}
