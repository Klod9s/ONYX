package com.onyx.perfmonitor;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** Overlay-only TCP handshake latency. No DNS, HTTP request or privileged access. */
final class InternetLatencyProbe implements AutoCloseable {
    private static final int TIMEOUT_MS = 1500, INTERVAL_MS = 2000;
    private ScheduledThreadPoolExecutor worker;
    private ScheduledFuture<?> pending;
    private Socket socket;
    private long generation;
    private boolean active, closed;
    private volatile String value = "-- ms";

    String value() { return value; }

    synchronized void setActive(boolean enabled) {
        if (closed || enabled == active) return;
        active = enabled;
        long epoch = ++generation;
        value = "-- ms";
        if (!enabled) {
            if (pending != null) pending.cancel(true);
            pending = null;
            closeSocket();
            if (worker != null) { worker.shutdownNow(); worker = null; }
            return;
        }
        worker = new ScheduledThreadPoolExecutor(1, task -> {
            Thread thread = new Thread(task, "OnyxInternetLatency");
            thread.setDaemon(true);
            return thread;
        });
        worker.setRemoveOnCancelPolicy(true);
        pending = worker.scheduleWithFixedDelay(() -> probe(epoch), 0, INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    private void probe(long epoch) {
        Socket connection = new Socket();
        synchronized (this) {
            if (!active || epoch != generation) { close(connection); return; }
            socket = connection;
        }
        String result = "-- ms";
        try {
            InetSocketAddress target = new InetSocketAddress(InetAddress.getByAddress(new byte[]{1, 1, 1, 1}), 443);
            long start = System.nanoTime();
            connection.connect(target, TIMEOUT_MS);
            result = Math.max(1, Math.round((System.nanoTime() - start) / 1_000_000.0)) + " ms";
        } catch (Exception ignored) {
            // Offline, blocked or timed out is unavailable, not a fabricated ping.
        } finally {
            close(connection);
            synchronized (this) {
                if (socket == connection) socket = null;
                if (active && epoch == generation) value = result;
            }
        }
    }

    private static void close(Socket socket) {
        try { socket.close(); } catch (Exception ignored) {}
    }

    private void closeSocket() {
        if (socket != null) { close(socket); socket = null; }
    }

    @Override public synchronized void close() {
        setActive(false);
        closed = true;
    }
}
