package com.onyx.perfmonitor;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.Test;

public class RootProbeRunnerTest {

    @Test
    public void probeRunsOffCallerThreadAndDoesNotBlockIt() throws Exception {
        AtomicBoolean inProgress = new AtomicBoolean(false);
        AtomicBoolean startResult = new AtomicBoolean(false);
        CountDownLatch startCallReturned = new CountDownLatch(1);
        CountDownLatch probeStarted = new CountDownLatch(1);
        CountDownLatch releaseProbe = new CountDownLatch(1);
        CountDownLatch probeFinished = new CountDownLatch(1);

        Thread caller = new Thread(() -> {
            startResult.set(RootProbeRunner.startIfIdle(inProgress, () -> {
                probeStarted.countDown();
                try {
                    assertNotEquals("RootProbeCaller", Thread.currentThread().getName());
                    releaseProbe.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } finally {
                    probeFinished.countDown();
                }
            }));
            startCallReturned.countDown();
        }, "RootProbeCaller");

        caller.start();
        boolean returnedBeforeProbeFinished =
                startCallReturned.await(1, TimeUnit.SECONDS);
        assertTrue(probeStarted.await(1, TimeUnit.SECONDS));
        assertTrue(inProgress.get());
        assertFalse("A second probe must not start while one is active",
                RootProbeRunner.startIfIdle(inProgress, () -> { }));

        releaseProbe.countDown();
        assertTrue(probeFinished.await(1, TimeUnit.SECONDS));
        assertTrue("Scheduling must return without waiting for the root check",
                returnedBeforeProbeFinished);
        assertTrue(startResult.get());
        caller.join(1_000);

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        while (inProgress.get() && System.nanoTime() < deadline) {
            Thread.yield();
        }
        assertFalse(inProgress.get());
    }
}
