package com.onyx.perfmonitor;

import java.util.concurrent.Executor;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/** Same nonblocking command on all privileged helpers. No shell arguments or raw layer data. */
final class ResolutionQuery {
    private static final Pattern COMMAND = Pattern.compile(
            "RS\\t[0-9]{1,19}\\t[0-9]{1,19}\\t[0-9]{1,10}\\t[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+\\t(?:-1|[0-9]{1,10})");
    static final String WAIT = "WAIT";
    interface Reader {
        int stack(int display);
        String buffer(int stack, String pkg, int layer);
    }

    private final Executor worker;
    private final Reader reader;
    private String pending, last, answer;
    private String cachedScope;
    private int cachedDisplay, cachedStack = -1;
    private long mappedAt;

    ResolutionQuery(Executor worker, Reader reader) {
        this.worker = worker;
        this.reader = reader;
    }

    static ThreadPoolExecutor worker(String name) {
        return new ThreadPoolExecutor(0, 1, 12, TimeUnit.SECONDS, new SynchronousQueue<>(), work -> {
            Thread t = new Thread(work, name);
            t.setDaemon(true);
            return t;
        });
    }

    static boolean valid(String request) {
        if (request == null || request.length() > 340 || !COMMAND.matcher(request).matches()) return false;
        String[] parts = request.split("\\t");
        try {
            return Long.parseLong(parts[1]) > 0 && Long.parseLong(parts[2]) > 0
                    && Integer.parseInt(parts[3]) >= 0 && parts[4].length() <= 256
                    && Integer.parseInt(parts[5]) >= -1;
        } catch (NumberFormatException badNumber) { return false; }
    }

    synchronized String request(String key, long now) {
        if (!valid(key)) return SurfaceResolution.NA;
        if (key.equals(last)) return answer;
        if (pending != null) return WAIT;
        pending = key;
        try {
            worker.execute(() -> {
                String value = SurfaceResolution.NA;
                try {
                    String[] parts = key.split("\\t");
                    int display = Integer.parseInt(parts[3]);
                    if (!parts[2].equals(cachedScope) || cachedDisplay != display
                            || cachedStack < 0 || now < mappedAt || now - mappedAt >= 30000) {
                        cachedStack = reader.stack(display);
                        cachedScope = parts[2];
                        cachedDisplay = display;
                        mappedAt = now;
                    }
                    if (cachedStack >= 0)
                        value = reader.buffer(cachedStack, parts[4], Integer.parseInt(parts[5]));
                } catch (RuntimeException | LinkageError ignored) {
                    // Unsupported ROM or lost permission. Do not retry on the FPS lane.
                } finally {
                    synchronized (ResolutionQuery.this) {
                        last = key;
                        answer = value;
                        pending = null;
                    }
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            pending = null;
        }
        return WAIT;
    }
}
