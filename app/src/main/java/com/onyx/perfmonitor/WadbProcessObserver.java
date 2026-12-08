package com.onyx.perfmonitor;

import android.content.pm.ApplicationInfo;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.lang.reflect.Field;
import java.util.function.IntConsumer;

/** Shell-side, event-driven observation; no timer, no process restart request. */
@androidx.annotation.RequiresApi(30)
final class WadbProcessObserver {
    static final String PACKAGE = "com.onyx.perfmonitor";
    private static final String DESCRIPTOR = "android.app.IProcessObserver";
    // This hidden transaction is resolved only inside the UID-2000 app_process helper.
    // Hidden API availability is not guaranteed: registration failure is handled by
    // WadbOfflineMain's owner-bound fallback. Do not suppress this lint check globally.
    @android.annotation.SuppressLint("SoonBlockedPrivateApi")
    static Object register(int uid, IntConsumer foreground) throws Exception {
        if (android.os.Process.myUid() != 2000) throw new SecurityException("Shell observer required");
        Class<?> iface = Class.forName(DESCRIPTOR);
        Class<?> stub = Class.forName(DESCRIPTOR + "$Stub");
        Field field = stub.getDeclaredField("TRANSACTION_onForegroundActivitiesChanged");
        field.setAccessible(true);
        int transaction = field.getInt(null);
        final int serviceTransaction = foregroundServiceTransaction(stub);
        Binder endpoint = new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                    throws RemoteException {
                if (code == INTERFACE_TRANSACTION) {
                    if (reply != null) reply.writeString(DESCRIPTOR);
                    return true;
                }
                if (Binder.getCallingUid() != 1000) throw new SecurityException("Not system observer");
                if (code == transaction) {
                    data.enforceInterface(DESCRIPTOR);
                    int pid = data.readInt(), appUid = data.readInt();
                    boolean active = data.readInt() != 0;
                    if (active && appUid == uid && pid > 0) foreground.accept(pid);
                } else if (code == serviceTransaction) {
                    data.enforceInterface(DESCRIPTOR);
                    int pid = data.readInt(), appUid = data.readInt(), types = data.readInt();
                    if (types != 0 && appUid == uid && pid > 0) foreground.accept(pid);
                }
                return true;
            }
        };
        Object observer = Proxy.newProxyInstance(iface.getClassLoader(), new Class<?>[]{iface},
                (proxy, method, args) -> {
                    if ("asBinder".equals(method.getName())) return endpoint;
                    if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                    if ("equals".equals(method.getName())) return proxy == args[0];
                    if ("toString".equals(method.getName())) return DESCRIPTOR;
                    return null;
                });
        Object am = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null);
        Class.forName("android.app.IActivityManager").getMethod("registerProcessObserver", iface).invoke(am, observer);
        android.util.Log.i("OnyxWadb", "Foreground process observer registered; services=" + (serviceTransaction >= 0));
        return observer;
    }
    // Optional shell-only transaction. API 37 blocks this member for ordinary
    // apps; the detached UID-2000 helper must still tolerate runtime denial.
    @android.annotation.SuppressLint("BlockedPrivateApi")
    private static int foregroundServiceTransaction(Class<?> stub) {
        if (android.os.Process.myUid() != 2000) return -1;
        try {
            Field services = stub.getDeclaredField("TRANSACTION_onForegroundServicesChanged");
            services.setAccessible(true);
            return services.getInt(null);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            android.util.Log.w("OnyxWadb", "Foreground service observer transaction unavailable");
            return -1;
        }
    }

    static Object observeUsb(Runnable changed) throws Exception {
        // Framework's own ContentObserver transport handles the platform-specific wire format.
        android.database.ContentObserver observer = new android.database.ContentObserver(null) {
            @Override public void onChange(boolean selfChange) { changed.run(); }
        };
        Class<?> iface = Class.forName("android.database.IContentObserver");
        Object transport = android.database.ContentObserver.class.getMethod("getContentObserver").invoke(observer);
        Object service = android.content.ContentResolver.class.getMethod("getContentService").invoke(null);
        Class<?> content = Class.forName("android.content.IContentService");
        android.net.Uri uri = android.provider.Settings.Global.getUriFor(android.provider.Settings.Global.ADB_ENABLED);
        int target = android.os.Build.VERSION.SDK_INT;
        try {
            Method modern = content.getMethod("registerContentObserver",
                    android.net.Uri.class, boolean.class, iface, int.class, int.class, String.class);
            modern.invoke(service, uri, false, transport, 0, target, "com.android.shell");
            android.util.Log.i("OnyxWadb", "USB observer registered (6-argument API)");
        } catch (NoSuchMethodException old) {
            content.getMethod("registerContentObserver", android.net.Uri.class,
                    boolean.class, iface, int.class, int.class)
                    .invoke(service, uri, false, transport, 0, target);
            android.util.Log.i("OnyxWadb", "USB observer registered (5-argument API)");
        }
        return observer;
    }

    static String describe(Throwable failure) {
        Throwable cause = failure;
        while (cause instanceof java.lang.reflect.InvocationTargetException
                && cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
        return cause.getClass().getSimpleName() + ": " + String.valueOf(cause.getMessage());
    }

    static boolean validInstall(int uid, String apk) {
        try {
            Object pm = Class.forName("android.app.AppGlobals").getMethod("getPackageManager").invoke(null);
            Class<?> iface = Class.forName("android.content.pm.IPackageManager");
            Method method;
            Object info;
            try {
                method = iface.getMethod("getApplicationInfo", String.class, long.class, int.class);
                info = method.invoke(pm, PACKAGE, 0L, uid / 100000);
            } catch (NoSuchMethodException old) {
                method = iface.getMethod("getApplicationInfo", String.class, int.class, int.class);
                info = method.invoke(pm, PACKAGE, 0, uid / 100000);
            }
            ApplicationInfo app = (ApplicationInfo) info;
            boolean valid = app != null && app.uid == uid && apk != null && apk.equals(app.sourceDir)
                    && (app.flags & ApplicationInfo.FLAG_STOPPED) == 0;
            if (!valid) android.util.Log.w("OnyxWadb", "Package identity rejected: info=" + (app != null)
                    + " uidMatch=" + (app != null && app.uid == uid)
                    + " apkMatch=" + (app != null && apk != null && apk.equals(app.sourceDir))
                    + " stopped=" + (app != null && (app.flags & ApplicationInfo.FLAG_STOPPED) != 0));
            return valid;
        } catch (Exception | LinkageError unavailable) {
            android.util.Log.w("OnyxWadb", "Package identity verification failed: " + describe(unavailable));
            return false;
        }
    }
}
