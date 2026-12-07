package com.onyx.adbprobe;

import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import java.io.BufferedReader;
import java.io.FileReader;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Detached shell-UID test helper; fixed read-only transactions, no arbitrary commands. */
public final class OfflineHelperMain {
    private static final String TAG = "OnyxWadbOffline";
    static final String DESCRIPTOR = "com.onyx.adbprobe.OfflineProbe";
    static final int MAGIC = 0x4f4e5935;
    static final int PING = IBinder.FIRST_CALL_TRANSACTION;
    static final int STOP = PING + 1;
    static final int METRICS = PING + 2;
    static final int FOREGROUND = PING + 3, LAYERS = PING + 4, LATENCY = PING + 5;
    static final int EVENT_START = PING + 6, EVENT_FG = PING + 7;
    static final int RETAIN = PING + 8, IDLE_STATS = PING + 9, EVENT_STOP = PING + 10;
    static final int TASK_SIGNAL = IBinder.FIRST_CALL_TRANSACTION;
    static final String TASK_DESCRIPTOR = DESCRIPTOR + ".TaskSignal";

    public static void main(String[] args) {
        Log.i(TAG, "Helper main entered pid=" + Process.myPid() + " uid=" + Process.myUid());
        final boolean extended = args != null && args.length == 5
                && "600000".equals(args[4]) && OfflineBinderProvider.FPS_AUTHORITY.equals(args[3]);
        final boolean persistent = args != null && args.length == 5
                && "0".equals(args[4]) && OfflineBinderProvider.AUTHORITY.equals(args[3]);
        final java.util.concurrent.CountDownLatch retained = new CountDownLatch(1);
        final long lifetimeMs = extended ? 660000L : 120000L;
        Thread watchdog = new Thread(() -> {
            if (persistent) {
                try {
                    if (retained.await(120, TimeUnit.SECONDS)) return;
                } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                Log.w(TAG, "Persistent helper startup not acknowledged; exiting");
                System.exit(1);
                return;
            }
            long end = SystemClock.elapsedRealtime() + lifetimeMs;
            while (SystemClock.elapsedRealtime() < end)
                SystemClock.sleep(Math.max(1L, Math.min(1000L, end - SystemClock.elapsedRealtime())));
            Log.w(TAG, "Helper hard deadline reached");
            System.exit(1);
        }, "offline-probe-deadline");
        watchdog.setDaemon(true);
        watchdog.start();
        int result = 1;
        String stage = "validate";
        try {
            if (Process.myUid() != 2000 || args.length != 5
                    || !args[0].matches("onyx_offline_[a-f0-9]{32}"))
                throw new IOException("Expected shell UID and valid launch arguments");
            String authority = args[3];
            if (!OfflineBinderProvider.AUTHORITY.equals(authority)
                    && !OfflineBinderProvider.FPS_AUTHORITY.equals(authority))
                throw new IOException("Unexpected provider authority");
            if (!"90000".equals(args[4]) && !extended && !persistent)
                throw new IOException("Invalid diagnostic duration");
            int ownerUid = Integer.parseInt(args[1]);
            int ownerPid = Integer.parseInt(args[2]);
            if (ownerUid < 10000 || ownerPid <= 0) throw new IOException("Invalid owner");
            stage = "telemetry reader initialization";
            // Load the installed ONYX implementation from the second classpath APK.
            // No production source changes and no separate privileged subprocess.
            Class<?> readerType = Class.forName("com.onyx.perfmonitor.ShizukuShellService");
            java.lang.reflect.Constructor<?> ctor = readerType.getDeclaredConstructor(boolean.class);
            ctor.setAccessible(true);
            final Object reader = ctor.newInstance(false);
            final Method metrics = readerType.getMethod("readMetrics", String.class, String.class,
                    String.class, boolean.class, int.class);
            final Object readerLock = new Object();
            final OfflineRequestLane layerLane = new OfflineRequestLane("OfflineSFList");
            final OfflineRequestLane latencyLane = new OfflineRequestLane("OfflineSFLatency");
            final Method foreground = readerType.getMethod("getForegroundPackageStructured");
            final Method latency = readerType.getMethod("getSurfaceFlingerLatencyDirect", String.class);
            Class<?> dumpType = Class.forName("com.onyx.perfmonitor.SurfaceFlingerBinderDump");
            java.lang.reflect.Constructor<?> dumpCtor = dumpType.getDeclaredConstructor();
            dumpCtor.setAccessible(true);
            final Object dump = dumpCtor.newInstance();
            final Method layers = dumpType.getDeclaredMethod("layers");
            layers.setAccessible(true);
            final java.util.concurrent.atomic.AtomicReference<IBinder> eventClient =
                    new java.util.concurrent.atomic.AtomicReference<>();
            final Class<?> callbackType = Class.forName("com.onyx.perfmonitor.IOnyxTaskChangeCallback");
            final Method eventForeground = readerType.getDeclaredMethod("getWadbForegroundPackage",
                    callbackType, boolean.class, boolean.class);
            eventForeground.setAccessible(true);
            final Method listenerActive = readerType.getDeclaredMethod("wadbListenerActive");
            listenerActive.setAccessible(true);
            final Method releaseEvents = readerType.getMethod("releaseForegroundEvents", long.class);
            final Binder localToken = new Binder();
            // Production WADB uses a process-local callback, not a remote AIDL stub.
            final Object eventCallback = java.lang.reflect.Proxy.newProxyInstance(
                    callbackType.getClassLoader(), new Class<?>[]{callbackType}, (proxy, method, values) -> {
                        switch (method.getName()) {
                            case "asBinder": return localToken;
                            case "hashCode": return System.identityHashCode(proxy);
                            case "equals": return proxy == values[0];
                            case "toString": return "OfflineTaskCallback";
                            case "onTaskChanged":
                                IBinder target = eventClient.get();
                                if (target != null) {
                                    Parcel signal = Parcel.obtain();
                                    try {
                                        signal.writeInterfaceToken(TASK_DESCRIPTOR);
                                        signal.writeLong(SystemClock.elapsedRealtime());
                                        target.transact(TASK_SIGNAL, signal, null, IBinder.FLAG_ONEWAY);
                                    } catch (RemoteException | RuntimeException failure) {
                                        Log.w(TAG, "Task signal delivery failed", failure);
                                    } finally { signal.recycle(); }
                                }
                                return null;
                            default: throw new UnsupportedOperationException(method.getName());
                        }
                    });
            Log.i(TAG, "Existing ONYX telemetry reader ready");
            Log.i(TAG, "Creating helper Binder");
            CountDownLatch stop = new CountDownLatch(1);
            final java.util.concurrent.atomic.AtomicLong reads = new java.util.concurrent.atomic.AtomicLong();
            final java.util.concurrent.atomic.AtomicLong pings = new java.util.concurrent.atomic.AtomicLong();
            final java.util.concurrent.atomic.AtomicLong fpsReads = new java.util.concurrent.atomic.AtomicLong();
            final long born = SystemClock.elapsedRealtime();
            Binder helper = new Binder() {
                @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                        throws RemoteException {
                    if (code != PING && code != STOP && code != METRICS && code != FOREGROUND && code != LAYERS && code != LATENCY && code != EVENT_START && code != EVENT_FG && code != RETAIN && code != IDLE_STATS && code != EVENT_STOP) return super.onTransact(code, data, reply, flags);
                    if (Binder.getCallingUid() != ownerUid || Binder.getCallingPid() != ownerPid)
                        throw new SecurityException("Owner mismatch");
                    data.enforceInterface(DESCRIPTOR);
                    if (code == RETAIN || code == IDLE_STATS) {
                        if (!persistent || data.dataAvail() != 0)
                            throw new SecurityException("Persistent probe only");
                        if (code == RETAIN) {
                            retained.countDown();
                            Log.i(TAG, "Persistent helper acknowledged; owner-bound lifetime pid=" + Process.myPid());
                            reply.writeNoException();
                        } else {
                            reply.writeNoException();
                            reply.writeInt(Process.myPid());
                            reply.writeLong(SystemClock.elapsedRealtime() - born);
                            reply.writeLong(reads.get());
                            reply.writeLong(pings.get());
                            reply.writeLong(fpsReads.get());
                            reply.writeInt(eventClient.get() == null ? 0 : 1);
                        }
                        return true;
                    }
                    if (code == EVENT_STOP) {
                        if (!persistent || data.dataAvail() != 0)
                            throw new SecurityException("Invalid monitoring stop");
                        synchronized (readerLock) {
                            eventClient.set(null);
                            try { releaseEvents.invoke(reader, SystemClock.elapsedRealtime() + 1L); }
                            catch (Exception e) { throw new IllegalStateException("Listener release failed", e); }
                        }
                        Log.i(TAG, "Persistent monitoring detached pid=" + Process.myPid());
                        reply.writeNoException();
                        return true;
                    }
                    if (code == EVENT_START || code == EVENT_FG) {
                        if (!OfflineBinderProvider.FPS_AUTHORITY.equals(authority) && (!persistent || retained.getCount() != 0))
                            throw new SecurityException("Event probe not requested");
                        if (code == EVENT_START) {
                            IBinder target = data.readStrongBinder();
                            if (target == null || data.dataAvail() != 0
                                    || !eventClient.compareAndSet(null, target))
                                throw new SecurityException("Invalid or duplicate event client");
                            reply.writeNoException();
                            return true;
                        }
                        int fresh = data.readInt();
                        if ((fresh != 0 && fresh != 1) || data.dataAvail() != 0 || eventClient.get() == null)
                            throw new SecurityException("Invalid foreground event request");
                        fpsReads.incrementAndGet();
                        try {
                            String pkg;
                            boolean active;
                            synchronized (readerLock) {
                                pkg = (String) eventForeground.invoke(reader, eventCallback, true, fresh == 1);
                                active = (Boolean) listenerActive.invoke(reader);
                                if (!active || pkg == null || pkg.isEmpty() || pkg.startsWith("__ONYX_BINDER_ERROR__:")) {
                                    // Preserve the production listener when possible; a forced
                                    // event read is the normal verification path.
                                    if (active && fresh == 0)
                                        pkg = (String) eventForeground.invoke(reader, eventCallback, true, true);
                                    if (pkg == null || pkg.isEmpty() || pkg.startsWith("__ONYX_BINDER_ERROR__:")) {
                                        pkg = (String) foreground.invoke(reader);
                                        active = false;
                                    }
                                }
                            }
                            if (pkg == null || pkg.length() > 4096) throw new IOException("Invalid foreground reply");
                            reply.writeNoException();
                            reply.writeInt(active ? 1 : 0);
                            reply.writeString(pkg);
                        } catch (Exception e) {
                            Log.w(TAG, "Event foreground invocation failed", e);
                            throw new IllegalStateException("Event foreground read failed", e);
                        }
                        return true;
                    }
                    if (code == FOREGROUND || code == LAYERS || code == LATENCY) {
                        if (!OfflineBinderProvider.FPS_AUTHORITY.equals(authority) && (!persistent || eventClient.get() == null))
                            throw new SecurityException("FPS probe not requested");
                        String layer = code == LATENCY ? data.readString() : null;
                        if (data.dataAvail() != 0 || (code == LATENCY &&
                                (layer == null || layer.isEmpty() || layer.length() > 512
                                || layer.startsWith("-") || layer.indexOf('\n') >= 0
                                || layer.indexOf('\r') >= 0 || layer.indexOf('\t') >= 0
                                || layer.indexOf('\0') >= 0)))
                            throw new SecurityException("Invalid FPS request");
                        fpsReads.incrementAndGet();
                        try {
                            String raw;
                            if (code == FOREGROUND) {
                                synchronized (readerLock) { raw = (String) foreground.invoke(reader); }
                            } else {
                                // Separate SF workers: an OEM dumpAsync can block before
                                // its existing pipe-read deadline is reached.
                                OfflineRequestLane lane = code == LAYERS ? layerLane : latencyLane;
                                String operation = code == LAYERS ? "list" : "latency " + layer;
                                try {
                                    raw = lane.call(operation, 1000, () -> (String)
                                            (code == LAYERS ? layers.invoke(dump) : latency.invoke(reader, layer)));
                                } catch (IOException unavailable) {
                                    Log.w(TAG, unavailable.getMessage());
                                    raw = "__ONYX_BINDER_ERROR__:" + unavailable.getMessage();
                                }
                            }
                            if (raw == null || raw.length() > 100 * 1024)
                                throw new IOException("FPS reply missing or oversized");
                            reply.writeNoException();
                            reply.writeString(raw);
                        } catch (Exception e) {
                            Log.w(TAG, "FPS invocation failed", e);
                            throw new IllegalStateException("FPS read failed", e);
                        }
                        return true;
                    }
                    if (code == METRICS) {
                        String freq = data.readString(), load = data.readString();
                        int bits = data.readInt();
                        if (!LiveTelemetry.validProbePaths(freq, load) || bits < 0
                                || (bits & ~LiveTelemetry.MASK) != 0 || data.dataAvail() != 0)
                            throw new SecurityException("Invalid diagnostic metrics request");
                        reads.incrementAndGet();
                        try {
                            String raw;
                            synchronized (readerLock) {
                                raw = (String) metrics.invoke(reader, freq, load, "", false, bits);
                            }
                            if (raw == null || raw.length() > 100 * 1024)
                                throw new IOException("Metrics reply missing or oversized");
                            reply.writeNoException();
                            reply.writeString(raw);
                        } catch (Exception e) {
                            Log.w(TAG, "Metrics invocation failed", e);
                            throw new IllegalStateException("Metrics read failed", e);
                        }
                        return true;
                    }
                    if (code == STOP) {
                        reply.writeNoException();
                        stop.countDown();
                        return true;
                    }
                    pings.incrementAndGet();
                    try (BufferedReader reader = new BufferedReader(new FileReader("/proc/stat"))) {
                        String cpu = reader.readLine();
                        if (cpu == null || !cpu.startsWith("cpu ")) throw new IOException("CPU stat unavailable");
                        reply.writeNoException();
                        reply.writeInt(MAGIC);
                        reply.writeInt(Process.myUid());
                        reply.writeInt(Process.myPid());
                        reply.writeString(cpu);
                        Runtime runtime = Runtime.getRuntime();
                        reply.writeLong(runtime.totalMemory() - runtime.freeMemory());
                        reply.writeLong(runtime.totalMemory());
                    } catch (IOException e) {
                        throw new IllegalStateException("CPU read failed", e);
                    }
                    return true;
                }
            };
            Log.i(TAG, "Helper Binder constructed");
            stage = "provider delivery";
            IBinder owner = deliver(authority, args[0], ownerUid / 100000, helper);
            stage = "owner death link";
            owner.linkToDeath(stop::countDown, 0);
            Log.i(TAG, "Binder attached pid=" + Process.myPid() + " owner=" + ownerPid);
            if (persistent) stop.await();
            else stop.await(lifetimeMs - 5000L, TimeUnit.MILLISECONDS);
            eventClient.set(null);
            layerLane.close();
            latencyLane.close();
            // Allow the STOP transaction to return before process exit.
            SystemClock.sleep(100);
            result = 0;
        } catch (Throwable failure) {
            Throwable cause = failure;
            while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
            Log.w(TAG, "Helper failed stage=" + stage + ": " + cause.getClass().getSimpleName()
                    + ": " + cause.getMessage());
        } finally {
            Log.i(TAG, "Helper stopped pid=" + Process.myPid());
            System.exit(result);
        }
    }

    /** Framework provider acquisition; reflect only the platform interface in the shell process. */
    private static IBinder deliver(String authority, String nonce, int user, IBinder helper) throws Exception {
        Log.i(TAG, "Resolving ActivityManager");
        Class<?> am = Class.forName("android.app.IActivityManager");
        Object manager = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        Log.i(TAG, "Acquiring provider user=" + user);
        Object holder = am.getMethod("getContentProviderExternal", String.class, int.class,
                IBinder.class, String.class).invoke(manager, authority, user, null, authority);
        if (holder == null) throw new IOException("Provider holder missing");
        Log.i(TAG, "Provider holder acquired");
        try {
            Object provider = holder.getClass().getField("provider").get(holder);
            if (provider == null) throw new IOException("Provider missing");
            Class<?> iface = Class.forName("android.content.IContentProvider");
            Bundle extras = new Bundle();
            extras.putBinder("helper", helper);
            Bundle reply;
            // Android 12+ attribution-based signature; Android 11 string-based signature.
            Method modern = null;
            Class<?> attribution = null;
            try {
                attribution = Class.forName("android.content.AttributionSource");
                modern = iface.getMethod("call", attribution, String.class, String.class,
                        String.class, Bundle.class);
            } catch (ClassNotFoundException | NoSuchMethodException oldPlatform) { /* use Android 11 signature */ }
            if (modern != null) {
                Log.i(TAG, "Calling attribution-based provider API");
                Class<?> builderClass = Class.forName("android.content.AttributionSource$Builder");
                Object builder = builderClass.getConstructor(int.class).newInstance(Process.myUid());
                builderClass.getMethod("setPackageName", String.class).invoke(builder, "com.android.shell");
                Object source = builderClass.getMethod("build").invoke(builder);
                reply = (Bundle) modern.invoke(provider, source, authority, OfflineBinderProvider.METHOD, nonce, extras);
            } else {
                Log.i(TAG, "Calling legacy provider API");
                reply = (Bundle) iface.getMethod("call", String.class, String.class, String.class,
                        String.class, String.class, Bundle.class).invoke(provider, "com.android.shell",
                        null, authority, OfflineBinderProvider.METHOD, nonce, extras);
            }
            Log.i(TAG, "Provider call returned");
            IBinder owner = reply == null ? null : reply.getBinder("owner");
            if (owner == null) throw new IOException("Owner acknowledgement missing");
            return owner;
        } finally {
            try {
                am.getMethod("removeContentProviderExternal", String.class, IBinder.class)
                        .invoke(manager, authority, null);
            } catch (Exception e) { Log.w(TAG, "Provider release failed", e); }
        }
    }
}
