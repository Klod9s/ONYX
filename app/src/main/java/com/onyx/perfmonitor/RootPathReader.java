package com.onyx.perfmonitor;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Reads nodes through a dedicated, short-lived root shell that only this scan
 * uses (never the sampling shell). If a read blocks, the whole process is
 * killed and a fresh one is started, which is the only way to reliably get rid
 * of a blocked kernel read. After a few restarts the reader reports itself
 * broken and the scan stops.
 */
final class RootPathReader implements PathReader {
    private static final long TIMEOUT_MS = 2500;
    private static final int MAX_RESTARTS = 3;

    private final Object lock = new Object();
    private Process process;
    private BufferedWriter writer;
    private LinkedBlockingQueue<String> lines;
    private int restarts;
    private long counter;
    private volatile boolean broken;

    @Override
    public int maxConcurrency() {
        return 1;
    }

    @Override
    public boolean isBroken() {
        return broken;
    }

    @Override
    public Result read(String path) {
        if (!ProbePaths.isSafe(path)) return Result.of(Status.ERROR);
        // Read-only: existence/type/readability tests, then head. No redirects
        // into any path and no command that changes configuration.
        String script = "P='" + path + "'; "
                + "if [ ! -e \"$P\" ]; then echo __ST_MISSING; "
                + "elif [ -d \"$P\" ]; then echo __ST_ERROR; "
                + "elif [ ! -r \"$P\" ]; then echo __ST_DENIED; "
                + "else head -c " + MAX_BYTES + " -- \"$P\" 2>/dev/null; RC=$?; "
                + "echo; echo __ST_RC$RC; fi";
        List<String> out = exec(script);
        if (out == null) return Result.of(Status.TIMEOUT);
        return parseRead(out);
    }

    @Override
    public List<String> findDeepGpuDirs() {
        List<String> out = exec(
                "find /sys/devices -maxdepth 9 -type d "
                        + "\\( -name devfreq -o -name '*.mali' \\) 2>/dev/null; "
                        + "echo __FIND_RC$?");
        if (out == null) return null;
        int rc = -1;
        List<String> dirs = new ArrayList<>();
        for (String line : out) {
            String trimmed = line.trim();
            if (trimmed.startsWith("__FIND_RC")) {
                try {
                    rc = Integer.parseInt(trimmed.substring("__FIND_RC".length()).trim());
                } catch (NumberFormatException ignored) {
                    rc = -1;
                }
                continue;
            }
            if (trimmed.startsWith("/sys/devices/") && ProbePaths.isSafe(trimmed)) {
                dirs.add(trimmed);
            }
        }
        // Only fall back to BFS if find failed AND produced no GPU dirs.
        // On Android /sys/devices, find can return 1 on a single unreadable node
        // while still finding every valid GPU directory.
        if (dirs.isEmpty() && rc != 0) return null;
        return dirs;
    }

    @Override
    public List<String> list(String dir) {
        if (!ProbePaths.isSafe(dir)) return Collections.emptyList();
        List<String> out = exec("D='" + dir + "'; "
                + "if [ -d \"$D\" ]; then "
                + "for F in \"$D\"/*; do "
                + "[ -e \"$F\" ] || [ -L \"$F\" ] || continue; "
                + "echo \"${F##*/}\"; done; fi");
        if (out == null) return Collections.emptyList();
        List<String> names = new ArrayList<>();
        for (String line : out) {
            String name = line.trim();
            if (!name.isEmpty() && !name.startsWith("__")) names.add(name);
        }
        return names;
    }

    static Result parseRead(List<String> out) {
        StringBuilder text = new StringBuilder();
        for (String line : out) {
            if ("__ST_MISSING".equals(line)) return Result.of(Status.MISSING);
            if ("__ST_ERROR".equals(line)) return Result.of(Status.ERROR);
            if ("__ST_DENIED".equals(line)) return Result.of(Status.DENIED);
            if (line.startsWith("__ST_RC")) {
                int rc;
                try {
                    rc = Integer.parseInt(line.substring("__ST_RC".length()).trim());
                } catch (NumberFormatException e) {
                    return Result.of(Status.ERROR);
                }
                if (rc != 0) return Result.of(Status.ERROR);
                String value = text.toString();
                return value.trim().isEmpty() ? Result.of(Status.EMPTY) : Result.ok(value);
            }
            text.append(line).append('\n');
        }
        return Result.of(Status.ERROR);
    }

    @Override
    public void close() {
        synchronized (lock) {
            killLocked(true);
        }
    }

    private List<String> exec(String script) {
        synchronized (lock) {
            if (broken || !ensureLocked()) return null;
            final String marker = "__DONE_" + (++counter);
            try {
                writer.write(script);
                writer.write("\necho " + marker + "\n");
                writer.flush();
            } catch (IOException e) {
                return failLocked();
            }

            List<String> collected = new ArrayList<>();
            long deadline = System.nanoTime() + TIMEOUT_MS * 1_000_000L;
            while (true) {
                long remainingMs = (deadline - System.nanoTime()) / 1_000_000L;
                if (remainingMs <= 0) return failLocked();
                try {
                    String line = lines.poll(remainingMs, TimeUnit.MILLISECONDS);
                    if (line == null) return failLocked();
                    if (marker.equals(line)) return collected;
                    collected.add(line);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return failLocked();
                }
            }
        }
    }

    /** A read timed out or the pipe broke: kill the process and allow a restart. */
    private List<String> failLocked() {
        killLocked(false);
        restarts++;
        if (restarts > MAX_RESTARTS) broken = true;
        return null;
    }

    private boolean ensureLocked() {
        if (process != null && process.isAlive()) return true;
        killLocked(false);
        try {
            Process p = new ProcessBuilder("su").redirectErrorStream(true).start();
            final BufferedReader reader = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8));
            final LinkedBlockingQueue<String> queue = new LinkedBlockingQueue<>();
            Thread pump = new Thread(() -> {
                try {
                    String line;
                    while ((line = reader.readLine()) != null) queue.add(line);
                } catch (IOException ignored) {
                    // Process was killed.
                }
            }, "OnyxProbeRootPump");
            pump.setDaemon(true);
            pump.start();
            process = p;
            lines = queue;
            writer = new BufferedWriter(
                    new OutputStreamWriter(p.getOutputStream(), StandardCharsets.UTF_8));
            return true;
        } catch (IOException e) {
            broken = true;
            return false;
        }
    }

    private void killLocked(boolean polite) {
        Process p = process;
        process = null;
        if (p == null) return;
        if (polite) {
            try {
                writer.write("exit\n");
                writer.flush();
            } catch (Exception ignored) {
                // Fall through to destroy.
            }
        }
        try {
            p.destroyForcibly();
        } catch (Exception ignored) {
            // Already gone.
        }
    }
}
