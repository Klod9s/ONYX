package com.onyx.perfmonitor;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Base for readers that cannot kill a blocked read. Every read runs on its own
 * disposable daemon thread and the caller waits for a short time only. A read
 * stuck in the kernel cannot be cancelled from Java, so it is abandoned, and
 * once too many have piled up the reader reports itself broken so the scan
 * stops instead of leaking threads without bound.
 */
abstract class GuardedPathReader implements PathReader {
    static final long DEFAULT_TIMEOUT_MS = 1500;
    static final int DEFAULT_MAX_ABANDONED = 6;

    private final long timeoutMs;
    private final int maxAbandoned;
    private final int concurrency;
    private final AtomicInteger abandoned = new AtomicInteger();

    GuardedPathReader(long timeoutMs, int maxAbandoned, int concurrency) {
        this.timeoutMs = timeoutMs;
        this.maxAbandoned = maxAbandoned;
        this.concurrency = Math.max(1, concurrency);
    }

    protected abstract Result readNow(String path);

    protected abstract List<String> listNow(String dir);

    @Override
    public final Result read(String path) {
        if (!ProbePaths.isSafe(path)) return Result.of(Status.ERROR);
        if (isBroken()) return Result.of(Status.TIMEOUT);
        Result result = runGuarded(() -> readNow(path));
        return result != null ? result : Result.of(Status.TIMEOUT);
    }

    @Override
    public final List<String> list(String dir) {
        if (!ProbePaths.isSafe(dir) || isBroken()) return Collections.emptyList();
        List<String> names = runGuarded(() -> listNow(dir));
        return names != null ? names : Collections.<String>emptyList();
    }

    @Override
    public final int maxConcurrency() {
        return concurrency;
    }

    @Override
    public final boolean isBroken() {
        return abandoned.get() >= maxAbandoned;
    }

    int abandonedReads() {
        return abandoned.get();
    }

    @Override
    public void close() {
        // Nothing to release: abandoned threads are daemons.
    }

    private <T> T runGuarded(Supplier<T> task) {
        final Object lock = new Object();
        final Object[] value = new Object[1];
        final boolean[] done = new boolean[1];

        Thread worker = new Thread(() -> {
            Object produced = null;
            try {
                produced = task.get();
            } catch (Throwable ignored) {
                // Treated like an unreadable node.
            }
            synchronized (lock) {
                value[0] = produced;
                done[0] = true;
                lock.notifyAll();
            }
        }, "OnyxProbeRead");
        worker.setDaemon(true);
        worker.start();

        long deadline = System.nanoTime() + timeoutMs * 1_000_000L;
        synchronized (lock) {
            while (!done[0]) {
                long remainingMs = (deadline - System.nanoTime()) / 1_000_000L;
                if (remainingMs <= 0) break;
                try {
                    lock.wait(remainingMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            if (!done[0]) {
                abandoned.incrementAndGet();
                return null;
            }
            @SuppressWarnings("unchecked")
            T result = (T) value[0];
            return result;
        }
    }
}
