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
        CountDownLatch probeStarted = new CountDownLatch(1);
        CountDownLatch releaseProbe = new CountDownLatch(1);
        CountDownLatch probeFinished = new CountDownLatch(1);
        String callerThread = Thread.currentThread().getName();

        boolean started = RootProbeRunner.startIfIdle(inProgress, () -> {
            probeStarted.countDown();
            try {
                assertNotEquals(callerThread, Thread.currentThread().getName());
                releaseProbe.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                probeFinished.countDown();
            }
        });

        assertTrue(started);
        assertTrue(probeStarted.await(1, TimeUnit.SECONDS));
        assertTrue(inProgress.get());
        assertFalse("A second probe must not start while one is active",
                RootProbeRunner.startIfIdle(inProgress, () -> { }));

        releaseProbe.countDown();
        assertTrue(probeFinished.await(1, TimeUnit.SECONDS));
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        while (inProgress.get() && System.nanoTime() < deadline) {
            Thread.yield();
        }
        assertFalse(inProgress.get());
    }
}
