package com.onyx.perfmonitor;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Overlay-only Internet latency; direct ICMP, shell ICMP and TCP compatibility paths. */
final class InternetLatencyProbe implements AutoCloseable {
    private static final int TIMEOUT_MS = 2000, INTERVAL_MS = 2000;
    private static final byte[] PRIMARY = {1, 1, 1, 1}, SECONDARY = {8, 8, 8, 8};
    private static final Pattern PING_TIME = Pattern.compile("\\btime[=<]([0-9]+(?:\\.[0-9]+)?)\\s*ms");
    private ScheduledThreadPoolExecutor worker;
    private ScheduledFuture<?> pending;
    private Socket socket;
    private Process ping;
    private long generation;
    private boolean active, closed;
    private final RouteState route = new RouteState();
    private int loggedRoute = -1;
    private final ReadingState state = new ReadingState();
    private volatile String value = "-- ms";
    private volatile Runnable valueListener;

    void setValueListener(Runnable listener) { valueListener = listener; }

    /** Pure policy: no fabricated zero and at most two stale probe results. */
    static final class ReadingState {
        private long last = -1;
        private int failures;
        String accept(long ms) {
            if (ms >= 0) { last = Math.max(1, ms); failures = 0; return last + " ms"; }
            failures = Math.min(3, failures + 1);
            return last >= 0 && failures < 3 ? "~" + last + " ms" : "-- ms";
        }
        void reset() { last = -1; failures = 0; }
    }

    /** One bounded network attempt per cycle; keep a working route until it
     * fails twice. Skip unsupported direct sockets for this active session. */
    static final class RouteState {
        static final int DIRECT = 0, SHELL = 1, TCP = 2;
        private int index, failures;
        private boolean proven, noDirect;
        int method() { return index / 2; }
        int target() { return index % 2; }
        void reset() { index = failures = 0; proven = noDirect = false; }
        void accept(long ms) {
            if (ms >= 0) { proven = true; failures = 0; return; }
            if (ms == DirectIcmpProbe.UNSUPPORTED && method() == DIRECT) {
                noDirect = true;
                advance();
            } else if (!proven || ++failures >= 2) advance();
        }
        private void advance() {
            do { index = (index + 1) % 6; } while (noDirect && method() == DIRECT);
            proven = false;
            failures = 0;
        }
    }

    static long parsePing(String output) {
        Matcher m = PING_TIME.matcher(output == null ? "" : output);
        if (!m.find()) return -1;
        try {
            double ms = Double.parseDouble(m.group(1));
            return Double.isFinite(ms) && ms >= 0 ? Math.max(1, Math.round(ms)) : -1;
        } catch (NumberFormatException ignored) { return -1; }
    }

    String value() { return value; }

    synchronized void setActive(boolean enabled) {
        if (closed || enabled == active) return;
        active = enabled;
        long epoch = ++generation;
        state.reset(); route.reset(); loggedRoute = -1;
        value = "-- ms";
        if (!enabled) {
            if (pending != null) pending.cancel(true);
            pending = null;
            if (socket != null) { close(socket); socket = null; }
            if (ping != null) { ping.destroyForcibly(); ping = null; }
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

    private synchronized boolean current(long epoch) {
        return active && generation == epoch && !Thread.currentThread().isInterrupted();
    }

    private void probe(long epoch) {
        int method, target;
        synchronized (this) {
            if (!current(epoch)) return;
            method = route.method();
            target = route.target();
        }
        byte[] address = target == 0 ? PRIMARY : SECONDARY;
        long ms = method == RouteState.DIRECT
                ? DirectIcmpProbe.measure(address, TIMEOUT_MS, () -> current(epoch))
                : method == RouteState.SHELL ? icmp(address, epoch) : tcp(address, epoch);
        synchronized (this) {
            if (!current(epoch)) return;
            route.accept(ms);
            String previous = value;
            value = state.accept(ms);
            Runnable listener = valueListener;
            if (listener != null && !value.equals(previous)) {
                try { listener.run(); } catch (RuntimeException ignored) { }
            }
            int routeId = method * 2 + target;
            if (ms >= 0 && loggedRoute != routeId) {
                loggedRoute = routeId;
                String label = method == RouteState.DIRECT ? "direct ICMP"
                        : method == RouteState.SHELL ? "system ICMP" : "TCP";
                android.util.Log.i("OnyxInternetLatency", "Working route: " + label
                        + " to " + (target == 0 ? "1.1.1.1" : "8.8.8.8"));
            }
            if (method != route.method() || target != route.target())
                android.util.Log.d("OnyxInternetLatency", "Probe route " + method + "/" + target
                        + " -> " + route.method() + "/" + route.target()
                        + (ms == DirectIcmpProbe.UNSUPPORTED ? " (direct ICMP unavailable)" : " (failed)"));
        }
    }

    private long icmp(byte[] address, long epoch) {
        Process process = null;
        try {
            synchronized (this) {
                if (!current(epoch)) return -1;
                process = new ProcessBuilder("/system/bin/ping", "-n", "-c", "1", "-w", "2",
                        InetAddress.getByAddress(address).getHostAddress())
                        .redirectErrorStream(true).start();
                ping = process;
            }
            // A single reply has bounded output. Deadline also covers unsupported ping variants.
            if (!process.waitFor(TIMEOUT_MS + 250L, TimeUnit.MILLISECONDS)) return -1;
            if (process.exitValue() != 0) return -1;
            try (InputStream in = process.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream(512);
                byte[] buffer = new byte[512];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    if (out.size() + n > 4096) return -1;
                    out.write(buffer, 0, n);
                }
                return parsePing(new String(out.toByteArray(), StandardCharsets.UTF_8));
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return -1;
        } catch (Exception ignored) {
            return -1;
        } finally {
            if (process != null) process.destroyForcibly();
            synchronized (this) { if (ping == process) ping = null; }
        }
    }

    private long tcp(byte[] address, long epoch) {
        Socket connection = new Socket();
        synchronized (this) {
            if (!current(epoch)) { close(connection); return -1; }
            socket = connection;
        }
        try {
            InetSocketAddress target = new InetSocketAddress(InetAddress.getByAddress(address), 443);
            long start = System.nanoTime();
            connection.connect(target, TIMEOUT_MS);
            return Math.max(1, Math.round((System.nanoTime() - start) / 1_000_000.0));
        } catch (Exception ignored) {
            return -1;
        } finally {
            close(connection);
            synchronized (this) { if (socket == connection) socket = null; }
        }
    }

    private static void close(Socket socket) {
        try { socket.close(); } catch (Exception ignored) {}
    }

    @Override public synchronized void close() {
        setActive(false);
        closed = true;
    }
}
