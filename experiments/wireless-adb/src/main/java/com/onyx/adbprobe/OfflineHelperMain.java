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

    public static void main(String[] args) {
        Log.i(TAG, "Helper main entered pid=" + Process.myPid() + " uid=" + Process.myUid());
        Thread watchdog = new Thread(() -> {
            SystemClock.sleep(120000);
            Log.w(TAG, "Helper hard deadline reached");
            System.exit(1);
        }, "offline-probe-deadline");
        watchdog.setDaemon(true);
        watchdog.start();
        int result = 1;
        String stage = "validate";
        try {
            if (Process.myUid() != 2000 || args.length != 3
                    || !args[0].matches("onyx_offline_[a-f0-9]{32}"))
                throw new IOException("Expected shell UID and valid launch arguments");
            int ownerUid = Integer.parseInt(args[1]);
            int ownerPid = Integer.parseInt(args[2]);
            if (ownerUid < 10000 || ownerPid <= 0) throw new IOException("Invalid owner");
            Log.i(TAG, "Creating helper Binder");
            CountDownLatch stop = new CountDownLatch(1);
            Binder helper = new Binder() {
                @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                        throws RemoteException {
                    if (code != PING && code != STOP) return super.onTransact(code, data, reply, flags);
                    if (Binder.getCallingUid() != ownerUid || Binder.getCallingPid() != ownerPid)
                        throw new SecurityException("Owner mismatch");
                    data.enforceInterface(DESCRIPTOR);
                    if (code == STOP) {
                        reply.writeNoException();
                        stop.countDown();
                        return true;
                    }
                    try (BufferedReader reader = new BufferedReader(new FileReader("/proc/stat"))) {
                        String cpu = reader.readLine();
                        if (cpu == null || !cpu.startsWith("cpu ")) throw new IOException("CPU stat unavailable");
                        reply.writeNoException();
                        reply.writeInt(MAGIC);
                        reply.writeInt(Process.myUid());
                        reply.writeInt(Process.myPid());
                        reply.writeString(cpu);
                    } catch (IOException e) {
                        throw new IllegalStateException("CPU read failed", e);
                    }
                    return true;
                }
            };
            Log.i(TAG, "Helper Binder constructed");
            stage = "provider delivery";
            IBinder owner = deliver(args[0], ownerUid / 100000, helper);
            stage = "owner death link";
            owner.linkToDeath(stop::countDown, 0);
            Log.i(TAG, "Binder attached pid=" + Process.myPid() + " owner=" + ownerPid);
            stop.await(115, TimeUnit.SECONDS);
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
    private static IBinder deliver(String nonce, int user, IBinder helper) throws Exception {
        String authority = OfflineBinderProvider.AUTHORITY;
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
