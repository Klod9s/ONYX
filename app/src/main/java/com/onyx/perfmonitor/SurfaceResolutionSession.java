package com.onyx.perfmonitor;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.LongSupplier;

/** One visible overlay lifetime. Existing sampling events drive all requests and retries. */
final class SurfaceResolutionSession {
    static final long REFRESH_MS = 5000, EXPIRE_MS = 8000, TIMEOUT_MS = 3000;
    interface Transport { String read(String command) throws Exception; }

    final int display;
    private final long scopeId;
    private final LongSupplier clock;
    private final Runnable changed;
    private final ExecutorService worker;
    private String pkg = "", mode = "", value = SurfaceResolution.NA, request;
    private Object backend;
    private int generation, layer;
    private long foregroundEpoch, issuedAt, lastGood, next, serial;
    private boolean busy, closed;
    private int failures;
    private final Object hintLock = new Object();
    private Object layerResult;
    private String layerName = "";

    // FPS publishes only a reference. Parse the sequence ID on the sampling worker.
    void rememberLayer(Object result, String name) {
        synchronized (hintLock) {
            layerName = name;
            layerResult = result;
        }
    }

    int layerFor(Object result) {
        String name;
        synchronized (hintLock) {
            if (result == null || result != layerResult) return -1;
            name = layerName;
        }
        return SurfaceResolution.layerId(name);
    }

    SurfaceResolutionSession(int display, long scopeId, LongSupplier clock, Runnable changed,
                             ExecutorService worker) {
        this.display = display;
        this.scopeId = scopeId;
        this.clock = clock;
        this.changed = changed;
        this.worker = worker;
    }

    synchronized void close() {
        closed = true;
        request = null;
        backend = null;
        value = SurfaceResolution.NA;
        // Let any already-framed transport operation drain normally.
        worker.shutdown();
    }

    synchronized String value(String app, long epoch, int owner) {
        long age = clock.getAsLong() - lastGood;
        return !closed && pkg.equals(app) && foregroundEpoch == epoch && generation == owner
                && age >= 0 && age < EXPIRE_MS ? value : SurfaceResolution.NA;
    }

    private void publish(String result) {
        if (value.equals(result)) return;
        value = result;
        changed.run();
    }

    synchronized void observe(String app, long epoch, int owner, String access, Object token,
                              int preferred, Transport transport) {
        if (closed) return;
        long now = clock.getAsLong();
        if (!pkg.equals(app) || epoch != foregroundEpoch || generation != owner
                || !mode.equals(access) || token != backend || preferred != layer) {
            pkg = app; foregroundEpoch = epoch; generation = owner;
            mode = access; backend = token; layer = preferred;
            request = null;
            failures = 0;
            next = 0;
            publish(SurfaceResolution.NA);
        }
        if (busy || app.isEmpty() || token == null || now < next) return;
        if (request == null) {
            issuedAt = now;
            request = "RS\t" + (++serial) + "\t" + scopeId + "\t" + display + "\t" + pkg + "\t" + layer;
        } else if (now - issuedAt >= TIMEOUT_MS) {
            unavailable(now);
            return;
        }
        String key = request;
        busy = true;
        try {
            worker.execute(() -> {
                String result = null;
                try {
                    synchronized (this) { if (closed || request != key) return; }
                    result = transport.read(key);
                } catch (Exception | LinkageError ignored) {
                    // Never fall back to display geometry or disturb the FPS source.
                } finally {
                    complete(key, result);
                }
            });
        } catch (RejectedExecutionException ignored) { busy = false; }
    }

    private synchronized void complete(String key, String result) {
        busy = false;
        if (closed || request != key) return;
        long now = clock.getAsLong();
        if (now < issuedAt || now - issuedAt >= TIMEOUT_MS) {
            unavailable(now);
        } else if (ResolutionQuery.WAIT.equals(result)) {
            next = now + 100;
        } else {
            if (result != null && result.length() <= 13) {
                int split = result.indexOf(" × ");
                if (split > 0) try {
                    String checked = SurfaceResolution.size(Integer.parseInt(result.substring(0, split)),
                            Integer.parseInt(result.substring(split + 3)));
                    if (checked.equals(result)) {
                        lastGood = issuedAt;
                        next = issuedAt + REFRESH_MS;
                        failures = 0;
                        request = null;
                        publish(checked);
                        return;
                    }
                } catch (NumberFormatException ignored) { }
            }
            unavailable(now);
        }
    }

    private void unavailable(long now) {
        request = null;
        failures++;
        next = now + (failures == 1 ? 2000 : failures == 2 ? 5000 : 30000);
        publish(SurfaceResolution.NA);
    }
}
