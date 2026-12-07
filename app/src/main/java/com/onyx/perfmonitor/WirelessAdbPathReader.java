package com.onyx.perfmonitor;

import android.content.Context;
import android.os.SystemClock;
import androidx.annotation.RequiresApi;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** A scan-only connection. Never sends scan requests to the live FPS/metrics lane. */
@RequiresApi(30)
final class WirelessAdbPathReader implements PathReader {
    private final Context context;
    private final BooleanSupplier cancelled;
    private final long deadline;
    private final long identityEpoch = WadbIdentityGate.INSTANCE.epoch();
    private final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "OnyxWadbScan");
        t.setDaemon(true);
        return t;
    });
    private volatile boolean broken, closed;
    // Only touched on io, including cleanup.
    private WirelessAdbConnection connection;
    private WirelessAdbHelperChannel channel;
    private boolean borrowedOffline;

    WirelessAdbPathReader(Context context, BooleanSupplier cancelled) {
        this(context, cancelled, HardwareScanController.SCAN_TIMEOUT_MS);
    }

    WirelessAdbPathReader(Context context, BooleanSupplier cancelled, long timeoutMs) {
        this.context = context.getApplicationContext();
        this.cancelled = cancelled;
        this.deadline = SystemClock.elapsedRealtime() + timeoutMs;
    }

    private boolean stopped() {
        return closed || broken || cancelled.getAsBoolean()
                || !WadbIdentityGate.INSTANCE.current(identityEpoch)
                || !WirelessAdbBackend.selectedForDisplay(context)
                || SystemClock.elapsedRealtime() >= deadline;
    }

    private void connect() throws Exception {
        if (channel != null) return;
        if (stopped()) throw new InterruptedException();
        WirelessAdbHelperChannel retained = WirelessAdbBackend.scanChannel(context);
        if (retained != null) {
            channel = retained;
            borrowedOffline = true;
            return;
        }
        int port = context.getSharedPreferences(WirelessAdbBackend.PREFS, Context.MODE_PRIVATE)
                .getInt(WirelessAdbBackend.PORT, -1);
        connection = WirelessAdbConnection.discoverAndConnect(context, port, this::stopped, ignored -> {});
        channel = connection.openHelper(context, this::stopped);
    }

    private <T> T call(Callable<T> work) {
        if (stopped()) { broken = true; return null; }
        Future<T> future;
        try {
            future = io.submit(() -> { connect(); return work.call(); });
        } catch (RejectedExecutionException e) {
            broken = true;
            return null;
        }
        try {
            while (!stopped()) {
                try { return future.get(100, TimeUnit.MILLISECONDS); }
                catch (TimeoutException ignored) { }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            android.util.Log.w("OnyxWadbScan", "Scan transport failed", e.getCause());
        }
        broken = true;
        future.cancel(true);
        return null;
    }

    private String request(String command, Callable<String> legacy) throws Exception {
        return borrowedOffline ? WirelessAdbBackend.scanRead(context, channel, command) : legacy.call();
    }

    @Override public Result read(String path) {
        if (!ProbePaths.isSafe(path)) return Result.of(Status.ERROR);
        String reply = call(() -> request("WR\t" + path, () -> channel.probeRead(path)));
        if (reply == null) return Result.of(Status.TIMEOUT);
        if (!reply.matches("(?s)(OK|EMPTY|DENIED|MISSING|ERROR):.*")) {
            broken = true;
            return Result.of(Status.ERROR);
        }
        return ShizukuPathReader.parseReply(reply);
    }

    @Override public List<String> list(String dir) {
        if (!ProbePaths.isSafe(dir)) return Collections.emptyList();
        String reply = call(() -> request("WD\t" + dir, () -> channel.probeList(dir)));
        if (reply == null || !reply.startsWith("OK:")) {
            broken = true;
            return Collections.emptyList();
        }
        List<String> names = new ArrayList<>();
        for (String name : reply.substring(3).split("\n")) {
            if (!name.isEmpty() && ProbePaths.isSafe(ProbePaths.join(dir, name))) names.add(name);
        }
        return names;
    }

    @Override public List<String> findDeepGpuDirs() {
        String reply = call(() -> request("FIND", () -> connection.findScanGpuDirectories(this::stopped)));
        if (reply == null) return Collections.emptyList();
        List<String> dirs = new ArrayList<>();
        boolean success = false;
        for (String line : reply.split("\n")) {
            String path = line.trim();
            if (path.equals("__FIND_RC0")) success = true;
            else if (path.startsWith("/sys/devices/") && ProbePaths.isSafe(path)) dirs.add(path);
        }
        return dirs.isEmpty() && !success ? null : dirs;
    }

    @Override public int maxConcurrency() { return 1; }
    @Override public boolean isBroken() { return broken || (!closed && stopped()); }

    @Override public synchronized void close() {
        if (closed) return;
        closed = true;
        io.execute(() -> {
            try { if (channel != null && !borrowedOffline) channel.close(); }
            finally { if (connection != null) connection.close(); }
        });
        io.shutdown();
    }
}
