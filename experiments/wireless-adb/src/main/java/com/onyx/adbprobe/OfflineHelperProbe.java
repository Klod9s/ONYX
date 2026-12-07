package com.onyx.adbprobe;

import android.content.Context;
import android.os.IBinder;
import android.os.Parcel;
import android.net.wifi.WifiManager;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import java.io.IOException;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** WADB5.2.4a: prove detached local IPC survives closing ADB and disabling Wi-Fi. */
final class OfflineHelperProbe {
    private static final String TAG = "OnyxWadbOffline";
    interface Shell { String run(String fixedCommand) throws Exception; }

    private OfflineHelperProbe() {}

    static String run(Context context, Shell shell, Runnable disconnect,
                      BooleanSupplier cancelled, Consumer<String> report) throws Exception {
        return run(context, shell, disconnect, cancelled, report, null, 90000L);
    }

    static String run(Context context, Shell shell, Runnable disconnect,
                      BooleanSupplier cancelled, Consumer<String> report,
                      Consumer<String> display, long durationMs) throws Exception {
        if (durationMs != 90000L && (display == null || durationMs != 600000L))
            throw new IOException("Unsupported diagnostic duration");
        String authority = display == null ? OfflineBinderProvider.AUTHORITY : OfflineBinderProvider.FPS_AUTHORITY;
        String apk = context.getApplicationInfo().sourceDir;
        if (!apk.matches("/data/app/[A-Za-z0-9_./+=~-]+/base\\.apk"))
            throw new IOException("Unsupported installed probe APK path");
        String onyxApk = null;
        for (String line : shell.run("pm path com.onyx.perfmonitor").split("\\r?\\n")) {
            if (line.startsWith("package:") && line.endsWith("/base.apk")) {
                onyxApk = line.substring("package:".length()).trim();
                break;
            }
        }
        if (onyxApk == null || !onyxApk.matches("/data/app/[A-Za-z0-9_./+=~-]+/base\\.apk"))
            throw new IOException("Install the current production ONYX APK first");
        emit(report, "Using installed ONYX hardware reader");
        String endpoint = "onyx_offline_" + UUID.randomUUID().toString().replace("-", "");
        int uid = Process.myUid(), pid = Process.myPid();
        OfflineBinderProvider.Pending pending = OfflineBinderProvider.begin(endpoint);
        emit(report, "Probe startup requested app pid=" + pid + " uid=" + uid);
        try {
            // Keep the bootstrap shell alive briefly, and capture early runtime errors.
            // The temporary file is shell-private, randomly named, and removed by the trap.
            // Only a bounded preview is returned; the launch nonce is never reported.
            String cmd = "if command -v nohup >/dev/null && command -v setsid >/dev/null; then "
                    + "umask 077; f=$(mktemp /data/local/tmp/onyx_wadb_probe.XXXXXXXX); "
                    + "if [ -n \"$f\" ] && [ -f \"$f\" ]; then "
                    + "trap 'rm -f \"$f\"' EXIT; "
                    + "log -t OnyxWadbOffline 'Bootstrap shell reached launch'; "
                    + "CLASSPATH='" + apk + ":" + onyxApk + "' nohup setsid /system/bin/app_process /system/bin"
                    + " --nice-name=onyx_wadb_offline_probe com.onyx.adbprobe.OfflineHelperMain "
                    + endpoint + " " + uid + " " + pid + " " + authority + " " + durationMs
                    + " </dev/null >\"$f\" 2>&1 & child=$!; "
                    + "echo LAUNCH_REQUESTED; sleep 4; "
                    + "if kill -0 \"$child\" 2>/dev/null; then echo STARTER_PID_ALIVE; "
                    + "else echo STARTER_PID_EXITED; fi; "
                    + "if [ -s \"$f\" ]; then echo RUNTIME_OUTPUT; head -c 2048 \"$f\"; echo; fi; "
                    + "rm -f \"$f\"; else echo TEMPFILE_UNAVAILABLE; fi; "
                    + "else echo DETACH_UNAVAILABLE; fi";
            String launch = shell.run(cmd);
            emit(report, "Bootstrap result: " + launch.replace(endpoint, "[redacted]"));
            if (!launch.contains("LAUNCH_REQUESTED")) throw new IOException("Bootstrap launch unavailable");
            emit(report, "Waiting for Binder delivery");
            pending.await(cancelled);
            emit(report, "Binder delivery received");
            IBinder helper = pending.helper;
            int helperPid = pending.helperPid;
            OfflineBinderProvider.end(pending);
            try {
                    ping(helper, helperPid);
                    emit(report, "Baseline PASS: shell UID 2000, helper PID " + helperPid);
                    LiveTelemetry telemetry = new LiveTelemetry(context.getApplicationContext());
                    for (int i = 0; i < telemetry.gpuProbeCount() && telemetry.needsGpuDiscovery(); i++) {
                        check(cancelled);
                        String raw = metrics(helper, telemetry.gpuProbeCommand(i));
                        emit(report, telemetry.acceptGpuProbe(raw));
                    }
                    emit(report, telemetry.gpuSources());
                    String first = metrics(helper, telemetry.command());
                    String previousCpu = cpuRow(first);
                    emit(report, "Telemetry baseline PASS:" + telemetry.read(first));
                    disconnect.run();
                    if (display != null) {
                        emit(report, "ADB transport closed deliberately. Turn off Wi-Fi and switch to a rendering game now.");
                        display.accept("WADB Binder · Turn off Wi-Fi & open game");
                        WifiManager wifi = context.getApplicationContext().getSystemService(WifiManager.class);
                        android.os.PowerManager power = context.getSystemService(android.os.PowerManager.class);
                        TaskEvents events = new TaskEvents(helperPid);
                        registerEvents(helper, events);
                        try (OfflineRequestLane requests = new OfflineRequestLane("OfflineClient", true)) {
                        return PersistentHelperProbe.testLiveFps(new PersistentHelperProbe.LiveChannel() {
                            private int listenerStatus = -1;
                            @Override public boolean interactive() { return power == null || power.isInteractive(); }
                            @Override public String diagnostics() throws Exception {
                                return requests.call("identity/heap", 2500, () -> ping(helper, helperPid));
                            }
                            private long retryAt;
                            @Override public long taskEvents() { return events.count(); }
                            @Override public void awaitTick(long delay, long seen) throws InterruptedException {
                                events.await(delay, seen);
                            }
                            @Override public boolean listenerActive() { return listenerStatus == 1; }
                            private String eventRead(boolean fresh) throws Exception {
                                long now = SystemClock.elapsedRealtime();
                                if (listenerStatus == 0 && now < retryAt)
                                    return fpsQuery(helper, OfflineHelperMain.FOREGROUND, null);
                                Parcel data = Parcel.obtain(), reply = Parcel.obtain();
                                try {
                                    data.writeInterfaceToken(OfflineHelperMain.DESCRIPTOR);
                                    data.writeInt(fresh ? 1 : 0);
                                    if (!helper.transact(OfflineHelperMain.EVENT_FG, data, reply, 0))
                                        throw new IOException("Foreground event request rejected");
                                    reply.readException();
                                    int active = reply.readInt();
                                    String pkg = reply.readString();
                                    if ((active != 0 && active != 1) || pkg == null || pkg.length() > 4096)
                                        throw new IOException("Invalid event reply");
                                    if (active != listenerStatus)
                                        emit(report, "Offline TaskStackListener active=" + (active == 1)
                                                + (active == 0 ? "; using structured polling" : ""));
                                    listenerStatus = active;
                                    if (active == 0) retryAt = now + 30000;
                                    return pkg;
                                } finally { reply.recycle(); data.recycle(); }
                            }
                            @Override public String verifyForeground() throws Exception {
                                check(cancelled);
                                return requests.call("foreground fresh", 3000, () -> eventRead(true));
                            }
                            @Override public void checkCancelled() throws InterruptedException { check(cancelled); }
                            @Override public String heavy(String command) throws Exception {
                                check(cancelled);
                                if (!"S".equals(command)) throw new IOException("Unsupported FPS command");
                                return requests.call("layer list", 2500, () -> fpsQuery(helper, OfflineHelperMain.LAYERS, null));
                            }
                            @Override public String request(String command) throws Exception {
                                check(cancelled);
                                if ("T".equals(command)) return requests.call("foreground cached", 3000, () -> eventRead(false));
                                if (command.startsWith("L\t")) return requests.call("latency " + command.substring(2), 2500,
                                        () -> fpsQuery(helper, OfflineHelperMain.LATENCY, command.substring(2)));
                                if (command.startsWith("M\t")) return requests.call("metrics", 2500, () -> metrics(helper, command));
                                throw new IOException("Unsupported offline request");
                            }
                        }, report, display, durationMs, telemetry, () -> {
                            try {
                                return wifi != null && !wifi.isWifiEnabled()
                                        && Settings.Global.getInt(context.getContentResolver(), "adb_wifi_enabled", -1) == 0;
                            } catch (RuntimeException unavailable) { return false; }
                        });
                        }
                    }
                    emit(report, "ADB transport closed deliberately. TURN OFF WIFI NOW. Stay on the probe; test runs for 90 seconds.");
                    long start = SystemClock.elapsedRealtime();
                    int passed = 0, offline = 0, advanced = 0, offlineAdvanced = 0;
                    long totalMetricsMs = 0, maxMetricsMs = 0;
                    WifiManager wifi = context.getApplicationContext().getSystemService(WifiManager.class);
                    while (SystemClock.elapsedRealtime() - start < 90000) {
                        check(cancelled);
                        long t = SystemClock.elapsedRealtime();
                        ping(helper, helperPid);
                        long pingMs = SystemClock.elapsedRealtime() - t;
                        long metricStart = SystemClock.elapsedRealtime();
                        String raw = metrics(helper, telemetry.command());
                        long metricMs = SystemClock.elapsedRealtime() - metricStart;
                        totalMetricsMs += metricMs;
                        maxMetricsMs = Math.max(maxMetricsMs, metricMs);
                        String currentCpu = cpuRow(raw);
                        boolean fresh = !currentCpu.equals(previousCpu);
                        previousCpu = currentCpu;
                        if (fresh) advanced++;
                        String values = telemetry.read(raw);
                        int debugging;
                        try { debugging = Settings.Global.getInt(context.getContentResolver(), "adb_wifi_enabled", -1); }
                        catch (RuntimeException unavailable) { debugging = -1; }
                        int usb;
                        try { usb = Settings.Global.getInt(context.getContentResolver(), Settings.Global.ADB_ENABLED, -1); }
                        catch (RuntimeException unavailable) { usb = -1; }
                        String wifiState = "unknown";
                        try { if (wifi != null) wifiState = wifi.isWifiEnabled() ? "on" : "off"; }
                        catch (RuntimeException unavailable) { /* report unknown */ }
                        passed++;
                        if ("off".equals(wifiState) && debugging == 0) {
                            offline++;
                            if (fresh) offlineAdvanced++;
                        }
                        emit(report, "PING " + passed + " OK pid=" + helperPid
                                + " wifi=" + wifiState + " adb_wifi_enabled=" + debugging + " adb_enabled=" + usb
                                + " elapsed=" + (t - start) / 1000 + "s"
                                + " ping=" + pingMs + "ms metrics=" + metricMs + "ms cpuAdvanced=" + fresh);
                        if (passed == 1 || passed % 5 == 0) emit(report, values);
                        Thread.sleep(2000);
                    }
                    return "Detached helper test finished. " + passed + " valid replies; "
                            + offline + " with Wi-Fi and Wireless debugging both off. "
                            + "\nTelemetry samples: " + passed + "; advancing CPU counters: " + advanced
                            + "; offline advancing samples: " + offlineAdvanced
                            + "\nMetrics mean: " + (passed == 0 ? 0 : totalMetricsMs / (double) passed)
                            + " ms; max: " + maxMetricsMs + " ms"
                            + "\n" + (offlineAdvanced >= 2 ? "OFFLINE TELEMETRY PASS"
                                    : "INCONCLUSIVE: insufficient fresh offline telemetry.");
            } finally {
                try (OfflineRequestLane cleanup = new OfflineRequestLane("OfflineCleanup")) {
                    cleanup.call("STOP", 1000, () -> {
                        request(helper, OfflineHelperMain.STOP, helperPid);
                        return null;
                    });
                } catch (Exception failure) {
                    Log.w(TAG, "STOP not confirmed; hard helper deadline remains: " + failure.getMessage());
                }
            }
        } finally { OfflineBinderProvider.end(pending); }
    }

    private static String ping(IBinder helper, int pid) throws Exception {
        return request(helper, OfflineHelperMain.PING, pid);
    }

    private static String request(IBinder helper, int code, int pid) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(OfflineHelperMain.DESCRIPTOR);
            if (!helper.transact(code, data, reply, 0)) throw new IOException("Binder request rejected");
            reply.readException();
            if (code == OfflineHelperMain.PING) {
                if (reply.readInt() != OfflineHelperMain.MAGIC || reply.readInt() != 2000
                        || reply.readInt() != pid) throw new IOException("Helper identity mismatch");
                String cpu = reply.readString();
                if (cpu == null || !cpu.startsWith("cpu ")) throw new IOException("Invalid CPU reply");
                long used = reply.readLong(), committed = reply.readLong();
                if (used < 0 || committed < used) throw new IOException("Invalid helper heap reply");
                Runtime app = Runtime.getRuntime();
                return "helperPid=" + pid + "; helperJavaHeapKiB=" + used / 1024 + "/" + committed / 1024
                        + "; clientJavaHeapKiB=" + (app.totalMemory() - app.freeMemory()) / 1024
                        + "/" + app.totalMemory() / 1024;
            }
            return "";
        } finally { reply.recycle(); data.recycle(); }
    }

    private static String metrics(IBinder helper, String command) throws Exception {
        String[] parts = command.split("\\t", -1);
        if (parts.length != 6 || !"M".equals(parts[0]) || !parts[3].isEmpty()
                || !"0".equals(parts[4]) || !LiveTelemetry.validProbePaths(parts[1], parts[2]))
            throw new IOException("Invalid local telemetry command");
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(OfflineHelperMain.DESCRIPTOR);
            data.writeString(parts[1]);
            data.writeString(parts[2]);
            data.writeInt(Integer.parseInt(parts[5]));
            if (!helper.transact(OfflineHelperMain.METRICS, data, reply, 0))
                throw new IOException("Metrics transaction rejected");
            reply.readException();
            String raw = reply.readString();
            if (raw == null || raw.length() > 100 * 1024
                    || !raw.contains("__PROC_STAT__") || !raw.contains("__CPU_FREQ__")
                    || !raw.contains("__END__")) throw new IOException("Invalid telemetry reply");
            return raw;
        } finally { reply.recycle(); data.recycle(); }
    }

    private static final class TaskEvents extends android.os.Binder {
        private final int helperPid;
        private long count;
        TaskEvents(int helperPid) { this.helperPid = helperPid; }
        synchronized long count() { return count; }
        synchronized void await(long delay, long seen) throws InterruptedException {
            if (delay > 0 && count == seen) wait(delay);
        }
        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags)
                throws android.os.RemoteException {
            if (code != OfflineHelperMain.TASK_SIGNAL) return super.onTransact(code, data, reply, flags);
            // One-way Binder calls can report PID 0. The callback capability
            // is handed only to the authenticated helper; check UID and any
            // available PID rather than rejecting valid asynchronous delivery.
            int callerPid = android.os.Binder.getCallingPid();
            if (android.os.Binder.getCallingUid() != 2000 || (callerPid != 0 && callerPid != helperPid))
                return false;
            data.enforceInterface(OfflineHelperMain.TASK_DESCRIPTOR);
            long sent = data.readLong();
            if (data.dataAvail() != 0) return false;
            synchronized (this) { count++; notifyAll(); }
            Log.i(TAG, "Offline task notification received; Binder delivery="
                    + (SystemClock.elapsedRealtime() - sent) + "ms");
            return true;
        }
    }

    private static void registerEvents(IBinder helper, TaskEvents events) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(OfflineHelperMain.DESCRIPTOR);
            data.writeStrongBinder(events);
            if (!helper.transact(OfflineHelperMain.EVENT_START, data, reply, 0))
                throw new IOException("Task event registration rejected");
            reply.readException();
        } finally { reply.recycle(); data.recycle(); }
    }

    private static String fpsQuery(IBinder helper, int code, String layer) throws Exception {
        Parcel data = Parcel.obtain(), reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(OfflineHelperMain.DESCRIPTOR);
            if (code == OfflineHelperMain.LATENCY) data.writeString(layer);
            if (!helper.transact(code, data, reply, 0)) throw new IOException("FPS transaction rejected");
            reply.readException();
            String raw = reply.readString();
            if (raw == null || raw.length() > 100 * 1024) throw new IOException("Invalid FPS reply");
            return raw;
        } finally { reply.recycle(); data.recycle(); }
    }

    private static String cpuRow(String raw) throws IOException {
        for (String line : raw.split("\\r?\\n")) {
            if (line.matches("cpu\\s+[0-9]+(?:\\s+[0-9]+)+\\s*")) return line;
        }
        throw new IOException("Missing aggregate CPU counters");
    }

    private static void check(BooleanSupplier cancelled) throws InterruptedException {
        if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())
            throw new InterruptedException("Offline probe cancelled");
    }

    private static void emit(Consumer<String> report, String message) {
        Log.i(TAG, message);
        report.accept(message);
    }
}
