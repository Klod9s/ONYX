package com.onyx.perfmonitor;

import org.junit.Test;
import java.io.IOException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static org.junit.Assert.*;

public class WadbDirectMetricsTest {
    @Test public void retiredOwnerAfterReplyDoesNotRetireTransport() throws Exception {
        WadbDirectMetrics direct = new WadbDirectMetrics();
        AtomicBoolean current = new AtomicBoolean(true);
        AtomicInteger failures = new AtomicInteger();
        try {
            direct.run(() -> { if (!current.get()) throw new IOException("owner retired"); },
                    () -> { current.set(false); return "old reply"; }, t -> failures.incrementAndGet());
            fail("old reply published");
        } catch (IOException expected) { assertEquals("owner retired", expected.getMessage()); }
        assertEquals(0, failures.get());
        assertEquals("new reply", direct.run(() -> {}, () -> "new reply", t -> failures.incrementAndGet()));
    }

    @Test public void overlappingMetricsAreRejectedWithoutTransportFailure() throws Exception {
        WadbDirectMetrics direct = new WadbDirectMetrics();
        AtomicInteger failures = new AtomicInteger();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        ExecutorService worker = Executors.newSingleThreadExecutor();
        try {
            Future<String> first = worker.submit(() -> direct.run(() -> {}, () -> {
                entered.countDown();
                if (!release.await(3, TimeUnit.SECONDS)) throw new IOException("test deadline");
                return "first";
            }, t -> failures.incrementAndGet()));
            assertTrue(entered.await(2, TimeUnit.SECONDS));
            try {
                direct.run(() -> {}, () -> { fail("overlap sent"); return "second"; },
                        t -> failures.incrementAndGet());
                fail("overlap accepted");
            } catch (WadbRequestPolicy.LocalRejection expected) { }
            release.countDown();
            assertEquals("first", first.get(2, TimeUnit.SECONDS));
            assertEquals(0, failures.get());
        } finally { release.countDown(); worker.shutdownNow(); }
    }

    @Test public void actualRequestFailureStillReported() throws Exception {
        WadbDirectMetrics direct = new WadbDirectMetrics();
        AtomicInteger failures = new AtomicInteger();
        IOException broken = new IOException("binder failed");
        try {
            direct.run(() -> {}, () -> { throw broken; }, t -> { assertSame(broken, t); failures.incrementAndGet(); });
            fail("failure swallowed");
        } catch (IOException expected) { assertSame(broken, expected); }
        assertEquals(1, failures.get());
        assertEquals("next", direct.run(() -> {}, () -> "next", t -> fail("unexpected failure")));
    }

    @Test public void interruptedConsumerDrainsThenDropsReply() throws Exception {
        WadbDirectMetrics direct = new WadbDirectMetrics();
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicReference<Throwable> result = new AtomicReference<>();
        AtomicBoolean binderInterrupted = new AtomicBoolean(), interruptRestored = new AtomicBoolean();
        AtomicInteger failures = new AtomicInteger();
        try (WadbOfflineLane lane = new WadbOfflineLane("test", true,
                () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()))) {
            Thread consumer = new Thread(() -> {
                try {
                    direct.run(() -> { if (Thread.currentThread().isInterrupted()) throw new InterruptedException(); },
                            () -> lane.callDraining("test", 3000, () -> {
                                entered.countDown();
                                try { if (!release.await(2, TimeUnit.SECONDS)) throw new IOException("test deadline"); }
                                catch (InterruptedException e) { binderInterrupted.set(true); throw e; }
                                return "drained";
                            }), t -> failures.incrementAndGet());
                    result.set(new AssertionError("obsolete reply published"));
                } catch (Throwable e) {
                    result.set(e);
                    interruptRestored.set(Thread.currentThread().isInterrupted());
                }
            });
            consumer.start();
            try {
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                consumer.interrupt();
                release.countDown();
                consumer.join(4000);
                assertFalse(consumer.isAlive());
                assertTrue(result.get() instanceof InterruptedException);
                assertTrue(interruptRestored.get());
                assertFalse(binderInterrupted.get());
                assertEquals(0, failures.get());
                assertEquals("next", lane.callDraining("next", 1000, () -> "next"));
            } finally { release.countDown(); consumer.join(4000); }
        }
    }

    @Test public void actualBlockedRequestStillTimesOut() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        try (WadbOfflineLane lane = new WadbOfflineLane("test", false,
                () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()))) {
            try {
                lane.callDraining("blocked", 30, () -> { release.await(); return "late"; });
                fail("deadline bypassed");
            } catch (IOException expected) { assertTrue(expected.getMessage().contains("timeout")); }
            finally { release.countDown(); }
        }
    }
}
