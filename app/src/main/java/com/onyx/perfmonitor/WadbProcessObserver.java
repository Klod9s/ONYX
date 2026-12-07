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
final class WadbProcessObserver {
    static final String PACKAGE = "com.onyx.perfmonitor";
    private static final String DESCRIPTOR = "android.app.IProcessObserver";
    static Object register(int uid, IntConsumer foreground) throws Exception {
        Class<?> iface = Class.forName(DESCRIPTOR);
        Class<?> stub = Class.forName(DESCRIPTOR + "$Stub");
        Field field = stub.getDeclaredField("TRANSACTION_onForegroundActivitiesChanged");
        field.setAccessible(true);
        int transaction = field.getInt(null);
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
        return observer;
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
            return app != null && app.uid == uid && apk != null && apk.equals(app.sourceDir)
                    && (app.flags & ApplicationInfo.FLAG_STOPPED) == 0;
        } catch (Exception | LinkageError unavailable) { return false; }
    }
}
