package com.onyx.perfmonitor;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import androidx.annotation.RequiresApi;
import java.io.IOException;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One serial transport lane shared by the Activity and overlay engine. A
 * sampling owner retires its lease asynchronously; all stream access and
 * cleanup stay on the same worker. No request runs on the UI thread.
 */
@RequiresApi(30)
final class WirelessAdbBackend {
    static final String PREFS = "wadb_setup";
    static final String ENABLED = "live_experimental";
    static final String PORT = "last_verified_port";
    static final String MODE = "WADB";
    private static final long RETRY_MS = 5000;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "OnyxWadbTransport");
        t.setDaemon(true);
        return t;
    });
    private final Context context;
    private volatile Lease lease;
    private long retryAt;

    WirelessAdbBackend(Context context) { this.context = context.getApplicationContext(); }

    static boolean requested(Context context) {
        return Build.VERSION.SDK_INT >= 30 &&
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ENABLED, false);
    }

    /** Selection is independent of lease readiness, including during owner handoff. */
    static boolean selectedForDisplay(Context context) {
        return requested(context) && OverlayMetricsStore.displayScope().id < 0;
    }

    private static final class Lease {
        final int owner;
        final AtomicBoolean cancelled = new AtomicBoolean();
        volatile boolean ready;
        WirelessAdbConnection connection;
        WirelessAdbHelperChannel channel;
        Lease(int owner) { this.owner = owner; }
        boolean current() {
            return !cancelled.get() && (owner == 0 || OverlayMetricsStore.isCurrentGeneration(owner));
        }
        void cleanup() {
            ready = false;
            try { if (channel != null) channel.close(); }
            finally {
                channel = null;
                if (connection != null) connection.close();
                connection = null;
            }
        }
    }

    synchronized boolean ensure(int owner) {
        if (owner != 0 && !OverlayMetricsStore.isCurrentGeneration(owner)) return false;
        Lease old = lease;
        if (old != null && old.current() && old.owner == owner) return old.ready;
        if (old != null) retire(old);
        if (SystemClock.elapsedRealtime() < retryAt) return false;
        Lease next = new Lease(owner);
        lease = next;
        IO.execute(() -> {
            try {
                if (!next.current() || !requested(context)) throw new InterruptedException();
                int port = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(PORT, -1);
                next.connection = WirelessAdbConnection.discoverAndConnect(context, port,
                        () -> !next.current() || !requested(context), ignored -> {});
                next.channel = next.connection.openHelper(context,
                        () -> !next.current() || !requested(context));
                if (!next.current() || !requested(context)) throw new InterruptedException();
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                        .putInt(PORT, next.connection.port()).apply();
                next.ready = true;
                android.util.Log.i("OnyxWadb", "Live transport ready owner=" + owner
                        + " uid=" + (next.connection.rootShell() ? "root" : "shell"));
            } catch (Exception | LinkageError failure) {
                fail(next, failure);
            }
        });
        return false;
    }

    boolean ready() { return readyToken() != null; }

    // Opaque identity: direct Binder proof and frame baselines belong to this
    // authenticated helper, not just the string "WADB".
    Object readyToken() {
        Lease current = lease;
        return current != null && current.ready && current.current() && requested(context)
                ? current : null;
    }

    interface Read<T> { T get(WirelessAdbHelperChannel channel) throws Exception; }

    <T> T read(Read<T> read) throws Exception {
        Lease current = lease;
        if (current == null || !current.ready || !current.current() || !requested(context))
            throw new IOException("WADB transport unavailable");
        Future<T> task = IO.submit(() -> {
            if (!current.current() || !current.ready || !requested(context))
                throw new IOException("WADB lease retired");
            try {
                T value = read.get(current.channel);
                if (!current.current() || !requested(context)) throw new InterruptedException();
                return value;
            } catch (Exception | LinkageError failure) {
                fail(current, failure);
                throw failure;
            }
        });
        try { return task.get(6500, TimeUnit.MILLISECONDS); }
        catch (InterruptedException interrupted) {
            // A retired FPS consumer must not tear down a healthy shared lane.
            task.cancel(false);
            throw interrupted;
        } catch (TimeoutException timeout) {
            task.cancel(false);
            synchronized (this) {
                if (lease == current) {
                    retryAt = SystemClock.elapsedRealtime() + RETRY_MS;
                    retire(current);
                }
            }
            throw new IOException("WADB request deadline", timeout);
        } catch (ExecutionException failed) {
            throw new IOException("WADB request failed", failed.getCause());
        }
    }

    private void fail(Lease current, Throwable failure) {
        current.cancelled.set(true);
        current.ready = false;
        synchronized (this) {
            if (lease == current) {
                lease = null;
                retryAt = SystemClock.elapsedRealtime() + RETRY_MS;
            }
        }
        current.cleanup();
        android.util.Log.w("OnyxWadb", "Live transport closed: " + failure.getClass().getSimpleName());
    }

    private void retire(Lease current) {
        current.cancelled.set(true);
        current.ready = false;
        if (lease == current) lease = null;
        IO.execute(current::cleanup);
    }

    synchronized void stop() {
        if (lease != null) retire(lease);
        retryAt = 0;
    }
}
