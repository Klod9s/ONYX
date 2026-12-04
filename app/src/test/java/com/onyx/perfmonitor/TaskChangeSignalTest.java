package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.ArrayDeque;
import java.util.concurrent.Delayed;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import static org.junit.Assert.*;

public class TaskChangeSignalTest {
    private static final class Job implements ScheduledFuture<Object> {
        final Runnable work;
        final long delay;
        boolean cancelled;
        Job(Runnable work, long delay) { this.work = work; this.delay = delay; }
        public boolean cancel(boolean interrupt) { cancelled = true; return true; }
        public boolean isCancelled() { return cancelled; }
        public boolean isDone() { return cancelled; }
        public Object get() { return null; }
        public Object get(long t, TimeUnit u) { return null; }
        public long getDelay(TimeUnit unit) { return unit.convert(delay, TimeUnit.MILLISECONDS); }
        public int compareTo(Delayed other) { return 0; }
    }
    private static final class Timer extends ScheduledThreadPoolExecutor {
        final ArrayDeque<Job> queued = new ArrayDeque<>();
        Timer() { super(1); }
        @Override public ScheduledFuture<?> schedule(Runnable task, long delay, TimeUnit unit) {
            Job job = new Job(task, unit.toMillis(delay));
            queued.add(job);
            return job;
        }
        long delay() { return queued.getLast().delay; }
        long active() { return queued.stream().filter(j -> !j.cancelled).count(); }
        void dispatch() {
            while (!queued.isEmpty()) {
                Job job = queued.remove();
                // Even a cancelled job racing with cancellation must not dispatch.
                job.work.run();
            }
        }
    }

    @Test public void trailingDebounceAndMaximumWait() {
        Timer timer = new Timer();
        AtomicLong now = new AtomicLong();
        AtomicInteger calls = new AtomicInteger();
        TaskChangeSignal signal = new TaskChangeSignal(timer, now::get);
        signal.subscribe("app", calls::incrementAndGet);
        signal.trigger();
        assertEquals(120, timer.delay());
        now.set(80);
        signal.trigger();
        assertEquals(120, timer.delay());
        now.set(300);
        signal.trigger();
        assertEquals(50, timer.delay());
        now.set(351);
        signal.trigger();
        assertEquals(1, timer.active());
        assertEquals(0, calls.get());
        timer.dispatch();
        assertEquals(1, calls.get());
        timer.shutdownNow();
    }

    @Test public void multipleClientsAndLeaseExpiry() {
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
        assertEquals(0, timer.active());
        timer.shutdownNow();
    }

    @Test public void unsubscribePreservesOtherSubscribersDuringPendingBurst() {
        Timer timer = new Timer();
        AtomicInteger first = new AtomicInteger(), second = new AtomicInteger();
        TaskChangeSignal signal = new TaskChangeSignal(timer, () -> 1);
        signal.subscribe("activity", first::incrementAndGet);
        signal.subscribe("overlay", second::incrementAndGet);
        signal.trigger();
        signal.unsubscribe("activity");
        timer.dispatch();
        assertEquals(0, first.get());
        assertEquals(1, second.get());
        signal.trigger();
        signal.unsubscribe("overlay");
        timer.dispatch();
        assertEquals(1, second.get());
        timer.shutdownNow();
    }

    @Test public void clearCancelsPendingSignal() {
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
