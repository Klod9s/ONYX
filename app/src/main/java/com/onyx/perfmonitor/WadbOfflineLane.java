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
        return callInternal(operation, timeout, task, false);
    }

    // The direct metrics consumer replaces the outer executor. Preserve the old
    // drain-on-cancellation semantics here instead of interrupting native Binder.
    <T> T callDraining(String operation, long timeout, Callable<T> task) throws Exception {
        return callInternal(operation, timeout, task, true);
    }

    private void cancelFuture(Future<?> future, java.util.concurrent.atomic.AtomicBoolean started) {
        future.cancel(true);
        if (started.compareAndSet(false, true)) {
            // A cancelled FutureTask can otherwise occupy our single queue slot
            // until the worker returns from its previous call.
            if (future instanceof Runnable) executor.remove((Runnable) future);
            busy.set(false);
        }
    }

    private <T> T callInternal(String operation, long timeout, Callable<T> task,
                               boolean drainInterrupts) throws Exception {
        long start = clock.getAsLong();
        Future<T> future;
        final java.util.concurrent.atomic.AtomicBoolean started =
                new java.util.concurrent.atomic.AtomicBoolean();
        if (!busy.compareAndSet(false, true)) throw new IOException(name + " busy: " + operation);
        try {
            future = executor.submit(() -> {
                if (!started.compareAndSet(false, true)) return null;
                try { return task.call(); }
                finally { busy.set(false); }
            });
        } catch (RejectedExecutionException rejected) {
            busy.set(false);
            throw new IOException(name + " busy: " + operation, rejected);
        }
        try {
            T value = awaitOpen(future, timeout, drainInterrupts);
            long elapsed = clock.getAsLong() - start;
            if (recoverOverrun && elapsed > timeout + 2000)
                throw new SchedulingGap(operation, elapsed);
            return value;
        } catch (TimeoutException timeoutError) {
            if (recoverOverrun) {
                // Give the SAME native call one bounded drain opportunity, even
                // when the initial deadline was missed without a scheduling gap.
                // Only a successfully drained reply earns the recoverable result.
                // Do not queue retries or start another native Binder worker.
                try {
                    awaitOpen(future, 1000, drainInterrupts);
                    throw new SchedulingGap(operation, clock.getAsLong() - start);
                } catch (TimeoutException stillBlocked) {
                    cancelFuture(future, started);
                    throw new IOException(name + " still blocked after drain grace: " + operation, stillBlocked);
                } catch (ExecutionException failed) {
                    Throwable cause = failed.getCause();
                    if (cause instanceof Exception) throw (Exception) cause;
                    throw new IOException(name + " failed during drain grace: " + operation, cause);
                } catch (InterruptedException interrupted) {
                    cancelFuture(future, started);
                    throw interrupted;
                }
            }
            // A native Binder transaction may ignore interruption. Never spawn
            // a replacement worker or queue more calls behind it.
            cancelFuture(future, started);
            throw new IOException(name + " timeout: " + operation, timeoutError);
        } catch (InterruptedException interrupted) {
            cancelFuture(future, started);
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

    private <T> T awaitOpen(Future<T> future, long timeoutMs, boolean drainInterrupts)
            throws InterruptedException, ExecutionException, TimeoutException, IOException {
        try {
            return await(future, timeoutMs, drainInterrupts);
        } catch (CancellationException closed) {
            busy.set(false);
            throw new IOException(name + " closed", closed);
        }
    }

    private static <T> T await(Future<T> future, long timeoutMs, boolean drainInterrupts)
            throws InterruptedException, ExecutionException, TimeoutException {
        if (!drainInterrupts) return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        boolean interrupted = false;
        try {
            for (;;) {
                long remaining = deadline - System.nanoTime();
                if (remaining <= 0 && !future.isDone()) throw new TimeoutException();
                try {
                    return future.get(Math.max(0L, remaining), TimeUnit.NANOSECONDS);
                } catch (InterruptedException cancellation) {
                    // Keep the original absolute deadline; never start a second
                    // transaction and never extend the wait on repeated interrupts.
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    @Override public void close() {
        // shutdownNow removes queued FutureTasks without completing them.
        // Wake callers immediately, including those waiting for a drain.
        for (Runnable pending : executor.shutdownNow()) {
            if (pending instanceof Future<?>) ((Future<?>) pending).cancel(false);
        }
    }
}
