package com.onyx.perfmonitor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory PathReader for scanner tests. Records every path it is asked for. */
class FakePathReader implements PathReader {
    final Map<String, Result> files = new ConcurrentHashMap<>();
    final Map<String, List<String>> dirs = new ConcurrentHashMap<>();
    final List<String> readLog = Collections.synchronizedList(new ArrayList<String>());
    final List<String> listLog = Collections.synchronizedList(new ArrayList<String>());
    volatile boolean broken;
    volatile long readDelayMs;
    volatile Runnable onFirstRead;
    int concurrency = 1;
    boolean closed;

    FakePathReader file(String path, String text) {
        files.put(path, Result.ok(text));
        return this;
    }

    FakePathReader status(String path, Status status) {
        files.put(path, Result.of(status));
        return this;
    }

    FakePathReader dir(String path, String... names) {
        dirs.put(path, Arrays.asList(names));
        return this;
    }

    int reads(String path) {
        int n = 0;
        synchronized (readLog) {
            for (String p : readLog) if (p.equals(path)) n++;
        }
        return n;
    }

    @Override
    public Result read(String path) {
        readLog.add(path);
        Runnable hook = onFirstRead;
        if (hook != null) {
            onFirstRead = null;
            hook.run();
        }
        if (readDelayMs > 0) {
            try {
                Thread.sleep(readDelayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        Result r = files.get(path);
        return r != null ? r : Result.of(Status.MISSING);
    }

    @Override
    public List<String> list(String dir) {
        listLog.add(dir);
        List<String> names = dirs.get(dir);
        return names != null ? names : Collections.<String>emptyList();
    }

    @Override
    public int maxConcurrency() {
        return concurrency;
    }

    @Override
    public boolean isBroken() {
        return broken;
    }

    @Override
    public void close() {
        closed = true;
    }
}
