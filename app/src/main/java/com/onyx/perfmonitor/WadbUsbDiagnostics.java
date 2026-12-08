package com.onyx.perfmonitor;

import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/** Shell-only, read-only revocation diagnostics. Registration alone is not proof
 * of event delivery; the original watchdog stays enabled during validation. */
@androidx.annotation.RequiresApi(30)
final class WadbUsbDiagnostics {
    private static final String TAG = "OnyxWadbUsb";
    private static final String AUTHORITY = "settings";
    private static final String CALLBACK = "android.debug.IAdbCallback";
    private final WadbOfflineLane reads = new WadbOfflineLane("OnyxWadbUsbRead");
    private boolean initialized, direct;
    private volatile Object callback;
    private volatile IBinder adbService;

    // Only this fixed read, under the actual shell identity. No setting writes,
    // no fabricated UID or identity and no cached authorization value.
    private static String directValue() throws Exception {
        if (Process.myUid() != 2000) throw new SecurityException("Shell required");
        Class<?> am = Class.forName("android.app.IActivityManager");
        Object manager = Class.forName("android.app.ActivityManager")
                .getMethod("getService").invoke(null);
        Object holder = am.getMethod("getContentProviderExternal", String.class, int.class,
                IBinder.class, String.class).invoke(manager, AUTHORITY, 0, null, AUTHORITY);
        if (holder == null) throw new java.io.IOException("Settings provider unavailable");
        try {
            Object provider = holder.getClass().getField("provider").get(holder);
            if (provider == null) throw new java.io.IOException("Settings provider missing");
            Class<?> iface = Class.forName("android.content.IContentProvider");
            Bundle args = new Bundle();
            Bundle reply;
            Method modern = null;
            Class<?> attribution = null;
            try {
                attribution = Class.forName("android.content.AttributionSource");
                modern = iface.getMethod("call", attribution, String.class, String.class,
                        String.class, Bundle.class);
            } catch (ClassNotFoundException | NoSuchMethodException old) { }
            if (modern != null) {
                Class<?> builderClass = Class.forName("android.content.AttributionSource$Builder");
                Object builder = builderClass.getConstructor(int.class).newInstance(Process.myUid());
                builderClass.getMethod("setPackageName", String.class).invoke(builder, "com.android.shell");
                Object source = builderClass.getMethod("build").invoke(builder);
                reply = (Bundle) modern.invoke(provider, source, AUTHORITY, "GET_global",
                        "adb_enabled", args);
            } else {
                reply = (Bundle) iface.getMethod("call", String.class, String.class, String.class,
                        String.class, String.class, Bundle.class).invoke(provider,
                        "com.android.shell", null, AUTHORITY, "GET_global", "adb_enabled", args);
            }
            return reply == null ? null : reply.getString("value");
        } finally {
            am.getMethod("removeContentProviderExternal", String.class, IBinder.class)
                    .invoke(manager, AUTHORITY, null);
        }
    }

    private static String shellValue() {
        return ShizukuShellService.run(new String[]{"settings", "get", "global", "adb_enabled"},
                2, 64).trim();
    }

    private static boolean binary(String value) {
        return "0".equals(value) || "1".equals(value);
    }

    synchronized boolean enabled() {
        if (!initialized) {
            initialized = true;
            long start = SystemClock.elapsedRealtime();
            String shell = shellValue();
            long shellMs = SystemClock.elapsedRealtime() - start;
            try {
                start = SystemClock.elapsedRealtime();
                String value = reads.call("settings probe", 2000, WadbUsbDiagnostics::directValue);
                direct = binary(value) && value.equals(shell);
                Log.i(TAG, "Direct settings probe matched=" + direct
                        + " directMs=" + (SystemClock.elapsedRealtime() - start)
                        + " shellMs=" + shellMs + " mode=" + (direct ? "direct" : "shell"));
            } catch (Exception | LinkageError unavailable) {
                Log.w(TAG, "Direct settings probe unavailable: " + WadbProcessObserver.describe(unavailable));
            }
            if (!direct) reads.close();
            return "1".equals(shell);
        }
        if (direct) {
            try {
                String value = reads.call("settings read", 2000, WadbUsbDiagnostics::directValue);
                if (binary(value)) {
                    if ("0".equals(value)) Log.i(TAG, "Direct settings observed USB disabled");
                    return "1".equals(value);
                }
                throw new java.io.IOException("Non-binary settings reply");
            } catch (Exception | LinkageError unavailable) {
                direct = false;
                reads.close();
                Log.w(TAG, "Direct settings fallback to shell: " + WadbProcessObserver.describe(unavailable));
            }
        }
        return "1".equals(shellValue());
    }

    /** Probe actual callback delivery, without using the callback to authorize
     * or change the lifetime of the helper. System-only caller and fixed payload. */
    void probeCallback() {
        if (Process.myUid() != 2000) return;
        try (WadbOfflineLane probe = new WadbOfflineLane("OnyxWadbAdbCallbackProbe")) {
            probe.call("ADB callback registration", 2000, () -> {
                Class<?> serviceManager = Class.forName("android.os.ServiceManager");
                IBinder service = (IBinder) serviceManager.getMethod("getService", String.class)
                        .invoke(null, "adb");
                if (service == null) throw new java.io.IOException("ADB service missing");
                Class<?> manager = Class.forName("android.debug.IAdbManager");
                Object proxy = Class.forName("android.debug.IAdbManager$Stub")
                        .getMethod("asInterface", IBinder.class).invoke(null, service);
                Class<?> iface = Class.forName(CALLBACK);
                Binder endpoint = new Binder() {
                    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                            throws RemoteException {
                        if (code == INTERFACE_TRANSACTION) {
                            if (reply != null) reply.writeString(CALLBACK);
                            return true;
                        }
                        // IAdbCallback has one oneway method on supported AOSP versions.
                        if (code != FIRST_CALL_TRANSACTION) return super.onTransact(code, data, reply, flags);
                        if (Binder.getCallingUid() != 1000) throw new SecurityException("Not system ADB service");
                        data.enforceInterface(CALLBACK);
                        int enabled = data.readInt();
                        int transport = data.readInt();
                        if (data.dataAvail() != 0 || (enabled != 0 && enabled != 1)
                                || (transport != 0 && transport != 1)) return false;
                        Log.i(TAG, "ADB callback transport=" + (transport == 0 ? "USB" : "Wi-Fi")
                                + " enabled=" + (enabled == 1));
                        return true;
                    }
                };
                Object listener = Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface},
                        (obj, method, args) -> {
                            if ("asBinder".equals(method.getName())) return endpoint;
                            if ("hashCode".equals(method.getName())) return System.identityHashCode(obj);
                            if ("equals".equals(method.getName())) return obj == args[0];
                            if ("toString".equals(method.getName())) return CALLBACK;
                            return null;
                        });
                service.linkToDeath(() -> Log.w(TAG, "ADB callback service died; watchdog unchanged"), 0);
                manager.getMethod("registerCallback", iface).invoke(proxy, listener);
                adbService = service;
                callback = listener;
                Log.i(TAG, "ADB callback registered; watchdog retained for validation");
                return null;
            });
        } catch (Exception | LinkageError unavailable) {
            Log.w(TAG, "ADB callback unavailable: " + WadbProcessObserver.describe(unavailable));
        }
    }
}
