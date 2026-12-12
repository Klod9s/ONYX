package com.onyx.perfmonitor;

import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.Process;
import android.util.Log;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** One bounded local Binder lane, scoped to this app process. */
@androidx.annotation.RequiresApi(30)
final class WadbOfflineClient implements AutoCloseable {
    private static WadbOfflineClient unconfirmed;
    final int pid;
    private final android.content.Context context;
    private volatile WadbOfflineTicket ticket;
    private long ticks;
    private boolean attached;
    private final IBinder remote, owner;
    private final WadbOfflineLane lane = new WadbOfflineLane("OnyxWadbBinder", true);
    private final WadbOfflineLane metricsLane = new WadbOfflineLane("OnyxWadbMetricsBinder", true);
    private volatile boolean separateMetrics, gpuDiscovery;
    boolean supportsMetricsLane() { return separateMetrics; }
    boolean supportsGpuDiscovery() { return gpuDiscovery; }
    private final WadbOfflineLane scans = new WadbOfflineLane("OnyxWadbScanBinder");
    private final CountDownLatch dead = new CountDownLatch(1);
    private volatile Runnable deathCallback, taskCallback;
    private final java.util.concurrent.atomic.AtomicBoolean notified = new java.util.concurrent.atomic.AtomicBoolean();
    private volatile boolean closed;
    private final Binder event = new Binder() {
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws RemoteException {
            if (code != WadbOfflineMain.SIGNAL) return super.onTransact(code, data, reply, flags);
            int callingPid = Binder.getCallingPid();
            if (Binder.getCallingUid() != 2000 || (callingPid != 0 && callingPid != pid))
                throw new SecurityException("Invalid task signal");
            data.enforceInterface(WadbOfflineMain.CALLBACK);
            if (data.dataAvail() != 0) throw new SecurityException("Unexpected signal payload");
            Runnable callback = taskCallback;
            if (callback != null) callback.run();
            return true;
        }
    };

    static synchronized boolean shutdownUnconfirmed() { return unconfirmed != null && unconfirmed.alive(); }

    private final java.util.concurrent.atomic.AtomicBoolean stopRetried =
            new java.util.concurrent.atomic.AtomicBoolean();

    // One bounded retry against the original authenticated Binder, not an
    // arbitrary PID. Never spawn repeated workers behind a blocked STOP.
    static void retryPreviousStop() {
        WadbOfflineClient previous;
        synchronized (WadbOfflineClient.class) { previous = unconfirmed; }
        if (previous == null) return;
        if (previous.alive() && previous.stopRetried.compareAndSet(false, true)) {
            try (WadbOfflineLane cleanup = new WadbOfflineLane("OnyxWadbStopRetry")) {
                cleanup.call("STOP retry", 1000, () ->
                        previous.transact(WadbOfflineMain.STOP, null, null, p -> null));
                if (previous.alive()) previous.dead.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } catch (Exception failure) {
                Log.w("OnyxWadb", "Bounded stop retry: " + failure.getClass().getSimpleName());
            }
        }
        synchronized (WadbOfflineClient.class) {
            if (unconfirmed == previous && !previous.alive()) unconfirmed = null;
        }
    }

    static void checkPrevious() throws IOException {
        retryPreviousStop();
        synchronized (WadbOfflineClient.class) {
            if (unconfirmed != null && unconfirmed.alive())
                throw new IOException("Existing helper still exiting");
            unconfirmed = null;
        }
    }

    WadbOfflineClient(android.content.Context context, WadbOfflineProvider.Pending pending) throws Exception {
        this.context = context.getApplicationContext();
        this.ticket = pending.ticket;
        remote = pending.helper;
        owner = pending.owner;
        pid = pending.helperPid;
        try { remote.linkToDeath(this::markDead, 0); }
        catch (android.os.DeadObjectException failure) { markDead(); throw failure; }
        try {
            if (ticket != null) {
                // Owner must have died, and the helper validates the private capability.
                lane.call("reattach", 2500, () -> transact(WadbOfflineMain.ATTACH, ticket.secret, owner, p -> null));
            }
            attached = true;
            lane.call("identity", 2500, () -> {
                transact(WadbOfflineMain.IDENTITY, null, null, reply -> {
                    if (reply.readInt() != 2000 || reply.readInt() != pid)
                        throw new SecurityException("Offline helper identity mismatch");
                    ticks = reply.readLong();
                    if (ticks < 0 || (ticket != null && ticks != ticket.ticks))
                        throw new SecurityException("Helper process start time mismatch");
                    separateMetrics = reply.dataAvail() >= 4 && reply.readInt() == 1;
                    gpuDiscovery = reply.dataAvail() >= 4 && reply.readInt() == 1;
                    return null;
                });
                return null;
            });
        } catch (Exception failure) {
            if (attached) close(); else { lane.close(); metricsLane.close(); scans.close(); }
            throw failure;
        }
    }
    boolean alive() { return dead.getCount() != 0 && remote.isBinderAlive(); }
    void onDeath(Runnable callback) {
        deathCallback = callback;
        if (!remote.isBinderAlive()) markDead();
        notifyDeath();
    }
    private void notifyDeath() {
        Runnable callback = deathCallback;
        if (dead.getCount() == 0 && callback != null && notified.compareAndSet(false, true)) callback.run();
    }
    private void markDead() {
        dead.countDown();
        WadbOfflineTicket.clear(context, ticket);
        Log.i("OnyxWadb", "Offline helper Binder dead pid=" + pid);
        notifyDeath();
    }
    private interface Decode<T> { T read(Parcel reply) throws Exception; }
    private <T> T transact(int code, String request, IBinder binder, Decode<T> decode) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(WadbOfflineMain.DESCRIPTOR);
            if (code == WadbOfflineMain.READ || code == WadbOfflineMain.SCAN) data.writeString(request);
            if (code == WadbOfflineMain.RETAIN || code == WadbOfflineMain.ATTACH) data.writeString(request);
            if (code == WadbOfflineMain.EVENTS || code == WadbOfflineMain.ATTACH) data.writeStrongBinder(binder);
            if (!remote.transact(code, data, reply, 0)) throw new IOException("Offline request rejected");
            reply.readException();
            return decode.read(reply);
        } catch (android.os.DeadObjectException failure) {
            markDead(); throw failure;
        } finally { reply.recycle(); data.recycle(); }
    }
    void retain() throws Exception {
        ticket = WadbOfflineTicket.create(context, pid, ticks);
        boolean persistent = lane.call("retain", 2500, () ->
                transact(WadbOfflineMain.RETAIN, ticket.secret, null, p -> p.readInt() == 1));
        if (!persistent) {
            WadbOfflineTicket.clear(context, ticket);
            ticket = null;
            Log.w("OnyxWadb", "Helper retained only for current app process");
        }
    }
    String read(String command) throws Exception {
        if (closed || !alive()) throw new IOException("Offline helper unavailable");
        if (!WadbOfflineMain.valid(command)) throw new WadbRequestPolicy.LocalRejection("Unsupported offline command");
        WadbOfflineLane selected = WadbRequestPolicy.separateMetricsLane(
                WadbRequestPolicy.isMetricsCommand(command), separateMetrics) ? metricsLane : lane;
        java.util.concurrent.Callable<String> transaction = () ->
                transact(WadbOfflineMain.READ, command, null, p -> {
                    String text = p.readString();
                    if (text == null || text.length() > WadbOfflineMain.MAX_CHARS)
                        throw new IOException("Invalid offline reply");
                    return text.trim();
                });
        return selected == metricsLane
                ? selected.callDraining("Binder read", WadbRequestPolicy.REPLY_MS, transaction)
                : selected.call("Binder read", WadbRequestPolicy.REPLY_MS, transaction);
    }
    String scan(String command) throws Exception {
        if (closed || !alive()) throw new IOException("Offline helper unavailable");
        if (!WadbOfflineMain.validScan(command)) throw new WadbRequestPolicy.LocalRejection("Invalid scan request");
        return scans.call("scan", WadbOfflineMain.fpsDiagnostic(command)
                ? FpsDiagnostics.COMMAND_TIMEOUT_MS + 1500 : 11500, () ->
                transact(WadbOfflineMain.SCAN, command, null, p -> {
                    String text = p.readString();
                    if (text == null || text.length() > WadbOfflineMain.MAX_CHARS)
                        throw new IOException("Invalid scan reply");
                    return text.trim();
                }));
    }
    void events(Runnable callback) throws Exception {
        taskCallback = callback;
        lane.call("events", 2500, () ->
                transact(WadbOfflineMain.EVENTS, null, callback == null ? null : event, p -> null));
    }
    @Override public void close() {
        if (closed) return;
        closed = true;
        taskCallback = null;
        lane.close();
        metricsLane.close();
        scans.close();
        boolean interrupted = Thread.interrupted();
        try {
            if (alive()) {
                try (WadbOfflineLane cleanup = new WadbOfflineLane("OnyxWadbStop")) {
                    cleanup.call("STOP", 1000, () -> transact(WadbOfflineMain.STOP, null, null, p -> null));
                }
                if (alive()) dead.await(5, TimeUnit.SECONDS);
            }
        } catch (Exception failure) {
            Log.w("OnyxWadb", "Offline helper stop: " + failure.getClass().getSimpleName());
        } finally {
            if (alive()) {
                synchronized (WadbOfflineClient.class) { unconfirmed = this; }
                Log.w("OnyxWadb", "Offline helper death unconfirmed pid=" + pid);
            } else {
                WadbOfflineTicket.clear(context, ticket);
                Log.i("OnyxWadb", "Offline helper shutdown confirmed pid=" + pid);
            }
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}
