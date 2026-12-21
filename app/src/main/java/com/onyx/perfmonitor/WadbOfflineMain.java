package com.onyx.perfmonitor;

import android.os.Binder;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Parcel;
import android.os.Process;
import android.os.RemoteException;
import android.os.SystemClock;
import android.util.Log;
import java.io.IOException;
import java.lang.reflect.Method;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** Detached shell-only telemetry with an authenticated, replaceable app owner. No arbitrary shell API. */
@androidx.annotation.RequiresApi(30)
public final class WadbOfflineMain {
    static final String TAG = "OnyxWadb";
    static final String DESCRIPTOR = "com.onyx.perfmonitor.WadbOffline";
    static final String CALLBACK = DESCRIPTOR + ".Task";
    static final int IDENTITY = IBinder.FIRST_CALL_TRANSACTION, RETAIN = IDENTITY + 1,
            READ = IDENTITY + 2, EVENTS = IDENTITY + 3, STOP = IDENTITY + 4, SCAN = IDENTITY + 5, ATTACH = IDENTITY + 6,
            SIGNAL = IBinder.FIRST_CALL_TRANSACTION;
    static final int MAX_CHARS = 400 * 1024;
    private static final WadbUsbDiagnostics USB = new WadbUsbDiagnostics();

    public static void main(String[] args) {
        int result = 1;
        try {
            if (Process.myUid() != 2000 || args == null || args.length != 3
                    || !args[0].matches("onyx_offline_[a-f0-9]{32}"))
                throw new SecurityException("Invalid shell launch");
            final int uid = Integer.parseInt(args[1]), pid = Integer.parseInt(args[2]);
            if (uid % 100000 < 10000 || pid <= 0) throw new SecurityException("Invalid owner");
            CountDownLatch retained = new CountDownLatch(1), stop = new CountDownLatch(1);
            Thread deadline = new Thread(() -> {
                try { if (retained.await(120, TimeUnit.SECONDS)) return; }
                catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
                System.exit(1);
            }, "OnyxWadbStartupDeadline");
            deadline.setDaemon(true);
            deadline.start();
            ShizukuShellService reader = new ShizukuShellService(false);
            SurfaceFlingerBinderDump heavy = new SurfaceFlingerBinderDump();
            WadbLegacyQuery legacy = new WadbLegacyQuery();
            AtomicReference<IBinder> events = new AtomicReference<>();
            final String apk = System.getenv("CLASSPATH");
            final Object ownerLock = new Object();
            final java.util.concurrent.atomic.AtomicInteger ownerPid = new java.util.concurrent.atomic.AtomicInteger(pid);
            final AtomicReference<IBinder> ownerToken = new AtomicReference<>();
            final AtomicReference<String> capability = new AtomicReference<>();
            final java.util.concurrent.atomic.AtomicInteger activeReads = new java.util.concurrent.atomic.AtomicInteger();
            final AtomicReference<IBinder> endpoint = new AtomicReference<>();
            final java.util.concurrent.atomic.AtomicBoolean deliveryBusy = new java.util.concurrent.atomic.AtomicBoolean();
            final java.util.concurrent.atomic.AtomicBoolean usbRevoked = new java.util.concurrent.atomic.AtomicBoolean();
            final java.util.concurrent.ExecutorService delivery = new java.util.concurrent.ThreadPoolExecutor(
                    0, 1, 15, TimeUnit.SECONDS, new java.util.concurrent.SynchronousQueue<>(),
                    r -> { Thread t = new Thread(r, "OnyxWadbReattach"); t.setDaemon(true); return t; });
            final java.util.function.Consumer<IBinder> ownerDied = token -> {
                synchronized (ownerLock) {
                    if (ownerToken.get() != token) return;
                    ownerToken.set(null);
                    ownerPid.set(0);
                    events.set(null);
                    reader.releaseForegroundEvents(SystemClock.elapsedRealtime() + 1);
                    if (capability.get() == null || retained.getCount() != 0) stop.countDown();
                    else Log.i(TAG, "Owner died; offline helper idle pid=" + Process.myPid());
                }
                // Never retain after explicit revocation. The detached watchdog
                // also checks package identity and stopped state after owner death.
                if (!WadbProcessObserver.validInstall(uid, apk)) stop.countDown();
            };
            Object observer = null;
            Object usbObserver = null;
            final Runnable revokeUsb = () -> {
                if (!usbRevoked.compareAndSet(false, true)) return;
                capability.set(null);
                Log.i(TAG, "USB debugging revoked or unavailable; shell helper stopping");
                stop.countDown();
            };
            try {
                usbObserver = WadbProcessObserver.observeUsb(() -> {
                    if (!usbEnabled()) revokeUsb.run();
                });
            } catch (Exception | LinkageError unavailable) {
                Log.w(TAG, "USB observer unavailable: " + WadbProcessObserver.describe(unavailable)
                        + "; using read-only revocation watchdog");
            }
            final boolean initialUsb = usbEnabled();
            final boolean adbCallback = initialUsb && USB.registerCallback(revokeUsb);
            // Close the startup registration window with a fresh real setting
            // read; neither callback registration nor an enable event authorizes.
            final boolean usbVerified = initialUsb && usbEnabled() && !usbRevoked.get();
            if (!usbVerified) {
                revokeUsb.run();
                return;
            }
            try {
                if (usbVerified && WadbProcessObserver.validInstall(uid, apk)) {
                    observer = WadbProcessObserver.register(uid, foregroundPid -> {
                        if (capability.get() == null || stop.getCount() == 0
                                || foregroundPid == ownerPid.get()
                                || !deliveryBusy.compareAndSet(false, true)) return;
                        try {
                            delivery.execute(() -> {
                                try {
                                    long foregroundStart = HelperProcessIdentity.readStartTime(foregroundPid);
                                    if (foregroundStart < 0) return;
                                    if (!WadbProcessObserver.validInstall(uid, apk)) { stop.countDown(); return; }
                                    if (!usbEnabled()) { revokeUsb.run(); return; }
                                    // Only follow a real, still-existing foreground process. Allow the
                                    // previous owner's death and in-flight work to drain first.
                                    for (int attempt = 0; attempt < 12 && stop.getCount() != 0; attempt++) {
                                        if (!HelperProcessIdentity.matches(foregroundPid, foregroundStart)) return;
                                        if (ownerPid.get() == foregroundPid) return;
                                        IBinder old = ownerToken.get();
                                        if (old != null && !old.isBinderAlive()) ownerDied.accept(old);
                                        if (ownerPid.get() == 0 && activeReads.get() == 0
                                                && capability.get() != null && attempt % 4 == 0) {
                                            try {
                                                if (!WadbProcessObserver.validInstall(uid, apk)) { stop.countDown(); return; }
                                                if (!usbEnabled()) { revokeUsb.run(); return; }
                                                deliver(WadbOfflineProvider.AUTHORITY, capability.get(), uid / 100000, endpoint.get(), true);
                                            } catch (Exception unavailable) {
                                                Log.w(TAG, "Reattach delivery failed: " + unavailable.getClass().getSimpleName());
                                            }
                                        }
                                        SystemClock.sleep(250);
                                    }
                                } finally { deliveryBusy.set(false); }
                            });
                        } catch (java.util.concurrent.RejectedExecutionException busy) { deliveryBusy.set(false); }
                    });
                }
            } catch (Exception | LinkageError unavailable) {
                Log.w(TAG, "Foreground process observer unavailable: "
                        + WadbProcessObserver.describe(unavailable) + "; owner-bound fallback");
            }
            final boolean persistentSupported = observer != null && usbVerified;
            final boolean usbEventDriven = usbObserver != null;
            Log.i(TAG, "Independent lifetime supported=" + persistentSupported
                    + " usbObserver=" + usbEventDriven + " adbCallback=" + adbCallback
                    + " processObserver=" + (observer != null)
                    + " usbWatchdog=" + (persistentSupported && !usbEventDriven)
                    + " detachedWatchdog=" + persistentSupported);
            if (persistentSupported) {
                // A denied observer never grants access: the already-authorized shell
                // reads the real setting. Fail closed on 0 or an unavailable read.
                // No wake lock, no telemetry, no reconnects, no setting writes.
                Thread guard = new Thread(() -> {
                    try {
                        while (!stop.await(10, TimeUnit.SECONDS)) {
                            boolean detached = ownerPid.get() == 0;
                            if (WadbUsbRevocationPolicy.needsPeriodicRead(usbEventDriven, detached)
                                    && !usbEnabled()) {
                                revokeUsb.run();
                                return;
                            }
                            if (detached && !WadbProcessObserver.validInstall(uid, apk)) {
                                capability.set(null);
                                Log.i(TAG, "Detached helper package no longer valid; stopping");
                                stop.countDown();
                                return;
                            }
                        }
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        stop.countDown();
                    } catch (RuntimeException | LinkageError failure) {
                        Log.w(TAG, "Revocation watchdog failed; stopping");
                        stop.countDown();
                    }
                }, "OnyxWadbRevocation");
                guard.setDaemon(true);
                guard.start();
            }
            IOnyxTaskChangeCallback callback = new IOnyxTaskChangeCallback.Stub() {
                @Override public void onTaskChanged() {
                    IBinder target = events.get();
                    if (target == null) return;
                    Parcel data = Parcel.obtain();
                    try {
                        data.writeInterfaceToken(CALLBACK);
                        target.transact(SIGNAL, data, null, IBinder.FLAG_ONEWAY);
                    } catch (RemoteException | RuntimeException ignored) {
                    } finally { data.recycle(); }
                }
            };
            try (WadbOfflineLane commands = new WadbOfflineLane("OnyxWadbShellRead");
                 WadbOfflineLane metrics = new WadbOfflineLane("OnyxWadbShellMetrics");
                 WadbOfflineLane scans = new WadbOfflineLane("OnyxWadbShellScan")) {
                Binder helper = new Binder() {
                    @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                            throws RemoteException {
                        if (code < IDENTITY || code > ATTACH) return super.onTransact(code, data, reply, flags);
                        final int caller = Binder.getCallingPid();
                        if (Binder.getCallingUid() != uid || caller <= 0)
                            throw new SecurityException("Owner UID mismatch");
                        data.enforceInterface(DESCRIPTOR);
                        if (code == ATTACH) {
                            String secret = data.readString();
                            IBinder token = data.readStrongBinder();
                            synchronized (ownerLock) {
                                if (data.dataAvail() != 0 || token == null || stop.getCount() == 0
                                        || usbRevoked.get() || retained.getCount() != 0 || ownerPid.get() != 0 || activeReads.get() != 0
                                        || !WadbOfflineTicket.matches(capability.get(), secret)
                                        || !WadbProcessObserver.validInstall(uid, apk))
                                    throw new SecurityException("Reattach rejected");
                                token.linkToDeath(() -> ownerDied.accept(token), 0);
                                ownerToken.set(token);
                                ownerPid.set(caller);
                                if (!token.isBinderAlive()) { ownerDied.accept(token); throw new SecurityException("Owner died"); }
                            }
                            reply.writeNoException();
                            Log.i(TAG, "Offline helper reattached pid=" + Process.myPid() + " owner=" + caller);
                            return true;
                        }
                        if (caller != ownerPid.get() || stop.getCount() == 0)
                            throw new SecurityException("Owner PID mismatch");
                        if (code == IDENTITY) {
                            if (data.dataAvail() != 0) throw new SecurityException("Invalid identity request");
                            reply.writeNoException(); reply.writeInt(Process.myUid()); reply.writeInt(Process.myPid());
                            reply.writeLong(HelperProcessIdentity.readStartTime(Process.myPid()));
                            // Optional trailing capabilities. Older clients ignore them.
                            reply.writeInt(1); // separate metrics lane
                            reply.writeInt(1); // GPU discovery on the scan lane
                        } else if (code == RETAIN) {
                            String secret = data.readString();
                            if (data.dataAvail() != 0 || secret == null || !secret.matches("[0-9a-f]{64}"))
                                throw new SecurityException("Invalid retain capability");
                            synchronized (ownerLock) {
                                if (ownerPid.get() != caller || ownerToken.get() == null || retained.getCount() == 0)
                                    throw new SecurityException("Invalid retain owner");
                                if (persistentSupported && !usbRevoked.get()) capability.set(secret);
                                retained.countDown();
                            }
                            reply.writeNoException(); reply.writeInt(capability.get() != null ? 1 : 0);
                        } else if (code == STOP) {
                            if (data.dataAvail() != 0) throw new SecurityException("Invalid stop request");
                            capability.set(null); stop.countDown(); reply.writeNoException();
                        } else {
                            if (retained.getCount() != 0 || stop.getCount() == 0)
                                throw new SecurityException("Helper not active");
                            if (code == EVENTS) {
                                IBinder target = data.readStrongBinder();
                                if (data.dataAvail() != 0) throw new SecurityException("Invalid callback");
                                synchronized (ownerLock) {
                                    if (ownerPid.get() != caller) throw new SecurityException("Owner retired");
                                    events.set(target);
                                    if (target == null) reader.releaseForegroundEvents(SystemClock.elapsedRealtime() + 1);
                                }
                                reply.writeNoException();
                            } else {
                                String request = data.readString();
                                boolean scan = code == SCAN;
                                if (data.dataAvail() != 0 || !(scan ? validScan(request) : valid(request)))
                                    throw new SecurityException("Unsupported read");
                                try {
                                    java.util.concurrent.Callable<String> work = () -> {
                                        synchronized (ownerLock) {
                                            if (ownerPid.get() != caller || stop.getCount() == 0)
                                                throw new SecurityException("Retired owner");
                                            activeReads.incrementAndGet();
                                        }
                                        try { return scan ? scan(reader, request) : dispatch(reader, heavy, legacy, callback, request); }
                                        finally {
                                            synchronized (ownerLock) {
                                                activeReads.decrementAndGet();
                                                if (ownerPid.get() == 0) reader.releaseForegroundEvents(SystemClock.elapsedRealtime() + 1);
                                            }
                                        }
                                    };
                                    // Only already-validated M/P reads can run independently.
                                    // Owner accounting and revocation apply to both lanes.
                                    String value = scan ? scans.call("scan",
                                            fpsDiagnostic(request) ? FpsDiagnostics.COMMAND_TIMEOUT_MS : 10000, work)
                                            : WadbRequestPolicy.isMetricsCommand(request)
                                                ? metrics.call("metrics", 4400, work)
                                                : commands.call("read", 4400, work);
                                    if (value == null) value = "";
                                    if (value.length() > MAX_CHARS)
                                        value = ExperimentalLatencyTransport.ERROR_PREFIX + "reply too large";
                                    reply.writeNoException();
                                    reply.writeString(value);
                                } catch (Exception failure) {
                                    throw new IllegalStateException("Bounded helper read failed", failure);
                                }
                            }
                        }
                        return true;
                    }
                };
                endpoint.set(helper);
                if (usbRevoked.get() || stop.getCount() == 0)
                    throw new SecurityException("USB revoked before delivery");
                IBinder owner = deliver(WadbOfflineProvider.AUTHORITY, args[0], uid / 100000, helper, false);
                synchronized (ownerLock) {
                    owner.linkToDeath(() -> ownerDied.accept(owner), 0);
                    ownerToken.set(owner);
                    if (!owner.isBinderAlive()) ownerDied.accept(owner);
                }
                // An update/uninstall invalidates the launch APK even without an app process.
                android.os.FileObserver apkObserver = new android.os.FileObserver(
                        new java.io.File(apk).getParent(), android.os.FileObserver.DELETE
                        | android.os.FileObserver.MOVED_FROM | android.os.FileObserver.DELETE_SELF
                        | android.os.FileObserver.MOVE_SELF) {
                    @Override public void onEvent(int event, String path) {
                        if (path == null || "base.apk".equals(path)) stop.countDown();
                    }
                };
                apkObserver.startWatching();
                Log.i(TAG, "Offline helper attached pid=" + Process.myPid() + " owner=" + pid);
                stop.await();
                apkObserver.stopWatching();
                delivery.shutdownNow();
                events.set(null);
                SystemClock.sleep(100);
                result = 0;
            }
        } catch (Throwable failure) {
            Log.w(TAG, "Offline helper exited: " + failure.getClass().getSimpleName());
        } finally {
            Log.i(TAG, "Offline helper stopped pid=" + Process.myPid());
            System.exit(result);
        }
    }

    static boolean valid(String request) {
        if (request == null || request.isEmpty() || request.length() > 400002) return false;
        for (int i = 0, n = request.length(); i < n; i++) {
            char c = request.charAt(i);
            if (c == '\n' || c == '\r' || c == '\0') return false;
        }
        // Scoped display queries are fixed, read-only and bounded by the normal command lane.
        if (request.startsWith("RS\t")) return ResolutionQuery.valid(request);
        if (WadbDisplayCommand.valid(request)) return true;
        // Check hot paths first (profiled metrics, latency, raw metrics, foreground events).
        if (request.startsWith("P\t")) return request.indexOf('\t', 2) < 0;
        if (request.startsWith("L\t")) {
            return request.length() > 2 && request.charAt(2) != '-'
                    && WirelessAdbHelperChannel.validLayer(request.substring(2));
        }
        if (request.startsWith("M\t")) {
            int t1 = 1;
            int t2 = request.indexOf('\t', t1 + 1);
            int t3 = t2 < 0 ? -1 : request.indexOf('\t', t2 + 1);
            int t4 = t3 < 0 ? -1 : request.indexOf('\t', t3 + 1);
            int t5 = t4 < 0 ? -1 : request.indexOf('\t', t4 + 1);
            if (t5 < 0 || request.indexOf('\t', t5 + 1) >= 0) return false;
            if (t4 - t3 != 1) return false; // p[3] must be empty
            if (t5 - t4 != 2 || request.charAt(t4 + 1) != '0') return false; // p[4] must be "0"
            if (!WirelessAdbHelperChannel.validPath(request.substring(t1 + 1, t2))) return false;
            if (!WirelessAdbHelperChannel.validPath(request.substring(t2 + 1, t3))) return false;
            try {
                int bits = Integer.parseInt(request.substring(t5 + 1));
                return bits >= 0 && (bits & ~MetricMask.ALL_BITS) == 0;
            } catch (NumberFormatException invalid) {
                return false;
            }
        }
        if (request.startsWith("WFG\t")) {
            int len = request.length();
            if (len == 7 && request.regionMatches(4, "OFF", 0, 3)) return true;
            if (len == 6 && request.charAt(4) == 'W') {
                char c = request.charAt(5);
                return c == 'E' || c == 'Q' || c == 'V' || c == 'W';
            }
            return false;
        }
        if (request.startsWith("H\t")) {
            return RootFpsReplyCodec.validCommand(request.substring(2))
                    && !request.startsWith("H\tD\t");
        }
        switch (request) {
            case "PING":
            case "T":
            case "F":
            case "WF":
            case "WL":
            case "WHL":
            case "WTS":
                return true;
            default:
                break;
        }
        if (request.startsWith("WT\t")) {
            return request.length() > 3 && request.charAt(3) != '-'
                    && WirelessAdbHelperChannel.validLayer(request.substring(3));
        }
        if (request.startsWith("WC\t") || request.startsWith("WG\t")) {
            int pkgLen = request.length() - 3;
            if (pkgLen < 1 || pkgLen > 256) return false;
            for (int i = 3, n = request.length(); i < n; i++) {
                char c = request.charAt(i);
                if (!((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')
                        || (c >= '0' && c <= '9') || c == '_' || c == '.')) return false;
            }
            return true;
        }
        return false;
    }

    static boolean validScan(String request) {
        return fpsDiagnostic(request) || gpuScanBits(request) != 0 || "FIND".equals(request) || (request != null
                && (request.startsWith("WR\t") || request.startsWith("WD\t"))
                && ProbePaths.isSafe(request.substring(3)));
    }

    // Fixed GPU-only commands: never accept a caller-supplied shell script,
    // arbitrary metric bits or paths on this discovery operation.
    static int gpuScanBits(String request) {
        if ("GPU:F".equals(request)) return MetricMask.GPU_FREQUENCY;
        if ("GPU:L".equals(request)) return MetricMask.GPU_USAGE;
        if ("GPU:FL".equals(request)) return MetricMask.GPU_FREQUENCY | MetricMask.GPU_USAGE;
        return 0;
    }

    static String gpuScanCommand(int bits) {
        switch (bits) {
            case MetricMask.GPU_FREQUENCY: return "GPU:F";
            case MetricMask.GPU_USAGE: return "GPU:L";
            case MetricMask.GPU_FREQUENCY | MetricMask.GPU_USAGE: return "GPU:FL";
            default: return "";
        }
    }

    static boolean fpsDiagnostic(String request) {
        return request != null && request.startsWith("WFD\t")
                && WadbDisplayCommand.validId(request.substring(4));
    }

    private static String scan(ShizukuShellService reader, String request) throws Exception {
        if (fpsDiagnostic(request)) return FpsDiagnostics.collect(Integer.parseInt(request.substring(4)));
        int gpuBits = gpuScanBits(request);
        if (gpuBits != 0) {
            // Exactly the Shizuku discovery script, with a deadline below
            // the scan Binder lane's 10-second limit. No live metrics lock.
            String script = ShizukuShellService.buildMetricsShellScript(
                    "", "", "", true, new MetricMask(gpuBits));
            return ShizukuShellService.run(new String[]{"sh", "-c", script}, 8, 100 * 1024);
        }
        if ("FIND".equals(request)) {
            return ShizukuShellService.run(new String[]{"sh", "-c",
                    "find /sys/devices -maxdepth 9 -type d \\( -name devfreq -o -name '*.mali' \\) 2>/dev/null; echo __FIND_RC$?"},
                    8, 32768);
        }
        return request.startsWith("WR\t") ? reader.probeRead(request.substring(3), PathReader.MAX_BYTES)
                : "OK:" + reader.probeList(request.substring(3));
    }

    private static String dispatch(ShizukuShellService reader, SurfaceFlingerBinderDump heavy,
                                   WadbLegacyQuery legacy, IOnyxTaskChangeCallback callback, String request) throws Exception {
        // Calls arrive on Binder threads; perform work as shell, never as caller.
        if (request.startsWith("H\t")) {
            String cmd = request.substring(2);
            return cmd.equals("S") ? heavy.layers() : heavy.counter(cmd.substring(2));
        }
        if (request.startsWith("WFG\t")) {
            String cmd = request.substring(4);
            if (cmd.equals("OFF")) {
                reader.releaseForegroundEvents(SystemClock.elapsedRealtime() + 1);
                return WirelessAdbForegroundPolicy.eventReply(false, "OK");
            }
            String pkg = reader.getWadbForegroundPackage(callback,
                    cmd.equals("WQ") || cmd.equals("WW"), cmd.equals("WV") || cmd.equals("WW"));
            return WirelessAdbForegroundPolicy.eventReply(reader.wadbListenerActive(), pkg);
        }
        return WadbLegacyQuery.handles(request)
                ? legacy.read(() -> RootMetricsHelper.handle(reader, request, callback))
                : RootMetricsHelper.handle(reader, request, callback);
    }

    private static boolean usbEnabled() {
        return USB.enabled();
    }

    /** Framework provider acquisition; reflect only the platform interface in the shell process. */
    private static IBinder deliver(String authority, String nonce, int user, IBinder helper, boolean reattach) throws Exception {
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
                reply = (Bundle) modern.invoke(provider, source, authority, reattach ? WadbOfflineProvider.REATTACH : WadbOfflineProvider.METHOD, nonce, extras);
            } else {
                Log.i(TAG, "Calling legacy provider API");
                reply = (Bundle) iface.getMethod("call", String.class, String.class, String.class,
                        String.class, String.class, Bundle.class).invoke(provider, "com.android.shell",
                        null, authority, reattach ? WadbOfflineProvider.REATTACH : WadbOfflineProvider.METHOD, nonce, extras);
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
