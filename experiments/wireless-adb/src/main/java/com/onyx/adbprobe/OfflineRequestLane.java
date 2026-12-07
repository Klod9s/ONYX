package com.onyx.adbprobe;

import android.os.SystemClock;
import android.util.Log;
import java.io.IOException;
import java.util.concurrent.*;

/** Single outstanding request, no queued retries behind a blocked Binder call. */
final class OfflineRequestLane implements AutoCloseable {
    private final ThreadPoolExecutor executor;
    private final String name;
    private final java.util.concurrent.atomic.AtomicBoolean busy = new java.util.concurrent.atomic.AtomicBoolean();
    OfflineRequestLane(String name) {
        this.name = name;
        executor = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(1), task -> {
                    Thread t = new Thread(task, name);
                    t.setDaemon(true);
                    return t;
                });
    }

    <T> T call(String operation, long timeout, Callable<T> task) throws Exception {
        long start = SystemClock.elapsedRealtime();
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
            return future.get(timeout, TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeoutError) {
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
            long elapsed = SystemClock.elapsedRealtime() - start;
            if (elapsed >= 200) Log.w("OnyxWadbOffline", name + " " + operation + " elapsed=" + elapsed + "ms");
        }
    }
    @Override public void close() { executor.shutdownNow(); }
}
