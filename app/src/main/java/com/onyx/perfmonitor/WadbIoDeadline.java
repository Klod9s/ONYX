package com.onyx.perfmonitor;

import java.io.IOException;
import java.net.Socket;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** Abort the actual socket, not just the caller's wait. Owner retains cleanup. */
final class WadbIoDeadline implements AutoCloseable {
    private static final ScheduledThreadPoolExecutor WATCH = new ScheduledThreadPoolExecutor(1, r -> {
        Thread t = new Thread(r, "OnyxWadbDeadline");
        t.setDaemon(true);
        return t;
    });
    static { WATCH.setRemoveOnCancelPolicy(true); }
    private final Thread owner = Thread.currentThread();
    private final Socket socket;
    private final ScheduledFuture<?> timeout;
    private final ScheduledFuture<?> cancellation;
    private boolean finished, aborted;

    WadbIoDeadline(Socket socket, long ms, BooleanSupplier cancelled) {
        this.socket = socket;
        timeout = WATCH.schedule(this::abort, ms, TimeUnit.MILLISECONDS);
        cancellation = cancelled == null ? null : WATCH.scheduleWithFixedDelay(() -> {
            if (cancelled.getAsBoolean()) abort();
        }, 0, 100, TimeUnit.MILLISECONDS);
    }

    private synchronized void abort() {
        if (finished || aborted) return;
        aborted = true;
        owner.interrupt();
        try { socket.close(); } catch (IOException ignored) {}
    }

    /** Complete and disarm under the same lock used by abort. */
    synchronized void complete() throws IOException {
        if (aborted) throw new IOException("WADB I/O deadline or cancellation");
        disarm();
    }

    private void disarm() {
        finished = true;
        timeout.cancel(false);
        if (cancellation != null) cancellation.cancel(false);
    }

    @Override public synchronized void close() {
        disarm();
        if (aborted && Thread.currentThread() == owner) Thread.interrupted();
    }
}
