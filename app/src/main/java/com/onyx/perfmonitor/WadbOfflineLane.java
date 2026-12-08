package com.onyx.perfmonitor;

import android.os.SystemClock;
import android.util.Log;
import java.io.IOException;
import java.util.concurrent.*;

/** Single outstanding request, no queued retries behind a blocked Binder call. */
final class WadbOfflineLane implements AutoCloseable {
    private final ThreadPoolExecutor executor;
    private final String name;
    private final boolean recoverOverrun;
    private final java.util.function.LongSupplier clock;
    /** The request has drained, but its reply spans a long scheduling gap. */
    static final class SchedulingGap extends IOException {
        final long elapsed;
        SchedulingGap(String operation, long elapsed) {
            super("Discarded " + operation + " after " + elapsed + "ms scheduling gap");
            this.elapsed = elapsed;
        }
    }
    private final java.util.concurrent.atomic.AtomicBoolean busy = new java.util.concurrent.atomic.AtomicBoolean();
    WadbOfflineLane(String name) { this(name, false); }
    WadbOfflineLane(String name, boolean recoverOverrun) {
        this(name, recoverOverrun, SystemClock::elapsedRealtime);
    }
    WadbOfflineLane(String name, boolean recoverOverrun, java.util.function.LongSupplier clock) {
        this.name = name;
        this.recoverOverrun = recoverOverrun;
        this.clock = clock;
        executor = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(1), task -> {
                    Thread t = new Thread(task, name);
                    t.setDaemon(true);
                    return t;
                });
    }

    <T> T call(String operation, long timeout, Callable<T> task) throws Exception {
        long start = clock.getAsLong();
        Future<T> future;
        if (!busy.compareAndSet(false, true)) throw new IOException(name + " busy: " + operation);
        try {
            future = executor.submit(() -> {
                try { return task.call(); }
                finally { busy.set(false); }
            });
        } catch (RejectedExecutionException rejected) {
            busy.set(false);
            throw new IOException(name + " busy: " + operation, rejected);
        }
        try {
            T value = future.get(timeout, TimeUnit.MILLISECONDS);
            long elapsed = clock.getAsLong() - start;
            if (recoverOverrun && elapsed > timeout + 2000)
                throw new SchedulingGap(operation, elapsed);
            return value;
        } catch (TimeoutException timeoutError) {
            long elapsed = clock.getAsLong() - start;
            if (recoverOverrun && elapsed > timeout + 2000) {
                // If the caller was descheduled, its wait may expire before the
                // existing worker resumes. Allow that SAME transaction to drain.
                // Do not queue retries or start another native Binder worker.
                try {
                    future.get(1000, TimeUnit.MILLISECONDS);
                    throw new SchedulingGap(operation, clock.getAsLong() - start);
                } catch (TimeoutException stillBlocked) {
                    future.cancel(true);
                    throw new IOException(name + " still blocked after scheduling gap: " + operation, stillBlocked);
                } catch (ExecutionException failed) {
                    Throwable cause = failed.getCause();
                    if (cause instanceof Exception) throw (Exception) cause;
                    throw new IOException(name + " failed after scheduling gap: " + operation, cause);
                } catch (InterruptedException interrupted) {
                    future.cancel(true);
                    throw interrupted;
                }
            }
            // A native Binder transaction may ignore interruption. Never spawn
            // a replacement worker or queue more calls behind it.
            future.cancel(true);
            throw new IOException(name + " timeout: " + operation, timeoutError);
        } catch (InterruptedException interrupted) {
            future.cancel(true);
            throw interrupted;
        } catch (ExecutionException failed) {
            Throwable cause = failed.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            throw new IOException(name + " failed: " + operation, cause);
        } finally {
            long elapsed = clock.getAsLong() - start;
            if (elapsed >= 200) Log.w("OnyxWadb", name + " " + operation + " elapsed=" + elapsed + "ms");
        }
    }
    @Override public void close() { executor.shutdownNow(); }
}
