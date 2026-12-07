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

/** One bounded local Binder lane. The session is never transferred to another process. */
final class WadbOfflineClient implements AutoCloseable {
    private static WadbOfflineClient unconfirmed;
    final int pid;
    private final IBinder remote, owner;
    private final WadbOfflineLane lane = new WadbOfflineLane("OnyxWadbBinder", true);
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

    static synchronized void checkPrevious() throws IOException {
        if (unconfirmed != null && unconfirmed.alive())
            throw new IOException("Previous offline helper shutdown unconfirmed");
        unconfirmed = null;
    }

    WadbOfflineClient(WadbOfflineProvider.Pending pending) throws Exception {
        remote = pending.helper;
        owner = pending.owner;
        pid = pending.helperPid;
        try { remote.linkToDeath(this::markDead, 0); }
        catch (android.os.DeadObjectException failure) { markDead(); throw failure; }
        try {
            lane.call("identity", 2500, () -> {
                transact(WadbOfflineMain.IDENTITY, null, null, reply -> {
                    if (reply.readInt() != 2000 || reply.readInt() != pid)
                        throw new SecurityException("Offline helper identity mismatch");
                    return null;
                });
                return null;
            });
        } catch (Exception failure) { close(); throw failure; }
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
        Log.i("OnyxWadb", "Offline helper Binder dead pid=" + pid);
        notifyDeath();
    }
    private interface Decode<T> { T read(Parcel reply) throws Exception; }
    private <T> T transact(int code, String request, IBinder binder, Decode<T> decode) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(WadbOfflineMain.DESCRIPTOR);
            if (code == WadbOfflineMain.READ || code == WadbOfflineMain.SCAN) data.writeString(request);
            if (code == WadbOfflineMain.EVENTS) data.writeStrongBinder(binder);
            if (!remote.transact(code, data, reply, 0)) throw new IOException("Offline request rejected");
            reply.readException();
            return decode.read(reply);
        } catch (android.os.DeadObjectException failure) {
            markDead(); throw failure;
        } finally { reply.recycle(); data.recycle(); }
    }
    void retain() throws Exception {
        lane.call("retain", 2500, () -> transact(WadbOfflineMain.RETAIN, null, null, p -> null));
    }
    String read(String command) throws Exception {
        if (closed || !alive()) throw new IOException("Offline helper unavailable");
        if (!WadbOfflineMain.valid(command)) throw new WadbRequestPolicy.LocalRejection("Unsupported offline command");
        return lane.call("Binder read", WadbRequestPolicy.REPLY_MS, () ->
                transact(WadbOfflineMain.READ, command, null, p -> {
                    String text = p.readString();
                    if (text == null || text.length() > WadbOfflineMain.MAX_CHARS)
                        throw new IOException("Invalid offline reply");
                    return text.trim();
                }));
    }
    String scan(String command) throws Exception {
        if (closed || !alive()) throw new IOException("Offline helper unavailable");
        if (!WadbOfflineMain.validScan(command)) throw new WadbRequestPolicy.LocalRejection("Invalid scan request");
        return scans.call("scan", 11500, () ->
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
            } else Log.i("OnyxWadb", "Offline helper shutdown confirmed pid=" + pid);
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}
