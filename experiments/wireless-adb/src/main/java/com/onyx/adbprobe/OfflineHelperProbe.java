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

/** WADB5.3.3: prove detached local IPC survives closing ADB and disabling Wi-Fi. */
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
        Session session = launch(context, shell, cancelled, report, authority, durationMs);
        IBinder helper = session.helper;
        int helperPid = session.pid;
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
                        try (OfflineRequestLane requests = new OfflineRequestLane("OfflineClient", true)) {
                            return live(context, helper, helperPid, telemetry, requests, cancelled, report, display, durationMs);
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
                try { session.stop(); }
                catch (Exception failure) { Log.w(TAG, "STOP not confirmed; hard helper deadline remains", failure); }
            }
    }

    private static String live(Context context, IBinder helper, int helperPid,
                               LiveTelemetry telemetry, OfflineRequestLane requests,
                               BooleanSupplier cancelled, Consumer<String> report,
                               Consumer<String> display, long durationMs) throws Exception {
                        WifiManager wifi = context.getApplicationContext().getSystemService(WifiManager.class);
                        android.os.PowerManager power = context.getSystemService(android.os.PowerManager.class);
                        TaskEvents events = new TaskEvents(helperPid);
                        requests.call("event start", 2500, () -> { registerEvents(helper, events); return null; });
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

    static Session startPersistent(Context context, Shell shell, Runnable disconnect,
                                   BooleanSupplier cancelled, Consumer<String> report) throws Exception {
        Session session = launch(context, shell, cancelled, report, OfflineBinderProvider.AUTHORITY, 0L);
        boolean success = false;
        try {
            session.read(context, report);
            check(cancelled);
            disconnect.run();
            check(cancelled);
            // Only now remove the bounded bootstrap deadline.
            session.lane.call("RETAIN", 2500, () -> request(session.helper, OfflineHelperMain.RETAIN, session.pid));
            success = true;
            emit(report, "Persistent helper ready; ADB transport closed; no background sampling scheduled. PID " + session.pid);
            return session;
        } finally {
            if (!success) {
                try { session.stop(); } catch (Exception failure) { Log.w(TAG, "Startup cleanup failed", failure); }
            }
        }
    }

    static final class Session {
        final IBinder helper;
        final int pid;
        // Hold the owner token until explicit cleanup or process death.
        final IBinder owner;
        final OfflineRequestLane lane = new OfflineRequestLane("PersistentOfflineClient", true);
        private LiveTelemetry telemetry;
        private long previousReads = -1, previousPings = -1, previousAge = -1, previousFps = -1;
        private final java.util.concurrent.atomic.AtomicBoolean monitoring = new java.util.concurrent.atomic.AtomicBoolean();
        private volatile boolean reusable = true;
        private final java.util.concurrent.CountDownLatch death = new java.util.concurrent.CountDownLatch(1);
        private final java.util.concurrent.atomic.AtomicBoolean dead = new java.util.concurrent.atomic.AtomicBoolean();
        private volatile boolean stopping;
        private volatile Runnable deathCallback;
        private final java.util.concurrent.atomic.AtomicBoolean deathDelivered = new java.util.concurrent.atomic.AtomicBoolean();
        private final java.util.concurrent.atomic.AtomicBoolean revocationCleanup = new java.util.concurrent.atomic.AtomicBoolean();
        private volatile boolean revoked;

        boolean canMonitor() { return alive() && reusable && !revoked && !monitoring.get(); }
        boolean stopping() { return stopping; }
        boolean revoked() { return revoked; }
        void revoke() {
            if (!revoked) Log.i(TAG, "USB debugging revoked; invalidate helper pid=" + pid);
            revoked = true;
            reusable = false;
        }
        boolean claimRevocationCleanup() { return revocationCleanup.compareAndSet(false, true); }
        Session(IBinder helper, int pid, IBinder owner) throws android.os.RemoteException {
            this.helper = helper; this.pid = pid; this.owner = owner;
            try {
                // isBinderAlive alone can remain stale until a transaction fails.
                helper.linkToDeath(this::markDead, 0);
            } catch (android.os.DeadObjectException alreadyDead) {
                markDead();
            } catch (android.os.RemoteException failure) {
                lane.close();
                throw failure;
            }
        }

        private void markDead() {
            if (!dead.compareAndSet(false, true)) return;
            death.countDown();
            Log.i(TAG, "Helper Binder death observed pid=" + pid);
            reusable = false;
            lane.close();
            notifyDeath();
        }

        private void notifyDeath() {
            Runnable callback = deathCallback;
            if (dead.get() && callback != null && deathDelivered.compareAndSet(false, true)) callback.run();
        }

        void onDeath(Runnable callback) {
            deathCallback = callback;
            if (!helper.isBinderAlive()) markDead();
            notifyDeath();
        }

        void observeFailure(Throwable failure) {
            for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
                if (cause instanceof android.os.DeadObjectException) { markDead(); return; }
                if (cause.getCause() == cause) break;
            }
            if (!helper.isBinderAlive()) markDead();
        }

        boolean alive() { return !dead.get() && helper.isBinderAlive(); }

        private long[] stats() throws Exception {
            Parcel data = Parcel.obtain(), reply = Parcel.obtain();
            try {
                data.writeInterfaceToken(OfflineHelperMain.DESCRIPTOR);
                if (!helper.transact(OfflineHelperMain.IDLE_STATS, data, reply, 0))
                    throw new IOException("Idle statistics rejected");
                reply.readException();
                if (reply.readInt() != pid) throw new IOException("Helper identity mismatch");
                return new long[] {reply.readLong(), reply.readLong(), reply.readLong(), reply.readLong(), reply.readInt()};
            } finally { reply.recycle(); data.recycle(); }
        }

        String read(Context context, Consumer<String> report) throws Exception {
            if (!canMonitor()) throw new IOException("Helper unavailable, busy or needs explicit stop");
            if (Settings.Global.getInt(context.getContentResolver(), Settings.Global.ADB_ENABLED, -1) != 1)
                throw new IOException("USB debugging disabled or unavailable; stop helper and restart explicitly");
            long[] before = lane.call("idle stats", 2500, this::stats);
            String idle = previousReads < 0 ? "Initial reading" :
                    "Idle interval=" + (before[0] - previousAge) + "ms; extra metrics reads="
                            + (before[1] - previousReads) + "; extra pings=" + (before[2] - previousPings)
                            + "; extra FPS/foreground reads=" + (before[3] - previousFps)
                            + "; callback attached=" + (before[4] != 0)
                            + ((before[1] == previousReads && before[2] == previousPings
                                    && before[3] == previousFps && before[4] == 0) ? "; IDLE QUIESCENCE PASS" : "; unexpected requests");
            if (telemetry == null) {
                telemetry = new LiveTelemetry(context.getApplicationContext());
                for (int i = 0; i < telemetry.gpuProbeCount() && telemetry.needsGpuDiscovery(); i++) {
                    final String command = telemetry.gpuProbeCommand(i);
                    emit(report, telemetry.acceptGpuProbe(lane.call("GPU probe", 2500, () -> metrics(helper, command))));
                }
                emit(report, telemetry.gpuSources());
            }
            telemetry.resetCpuBaseline();
            final String command = telemetry.command();
            String first = lane.call("metrics baseline", 2500, () -> metrics(helper, command));
            telemetry.read(first);
            Thread.sleep(500);
            if (revoked || Settings.Global.getInt(context.getContentResolver(), Settings.Global.ADB_ENABLED, -1) != 1)
                throw new IOException("USB debugging disabled during telemetry read");
            String second = lane.call("metrics fresh", 2500, () -> metrics(helper, command));
            if (cpuRow(first).equals(cpuRow(second))) throw new IOException("CPU counters did not advance");
            String readings = telemetry.read(second);
            String identity = lane.call("PING", 2500, () -> ping(helper, pid));
            long[] after = lane.call("idle stats", 2500, this::stats);
            checkpoint(after);
            WifiManager wifi = context.getApplicationContext().getSystemService(WifiManager.class);
            boolean offline = wifi != null && !wifi.isWifiEnabled()
                    && Settings.Global.getInt(context.getContentResolver(), "adb_wifi_enabled", -1) == 0;
            String summary = idle + "\n" + identity + "; age=" + after[0] + "ms; total metrics reads=" + after[1]
                    + "; total pings=" + after[2] + "; offline=" + offline + readings
                    + "\n" + (offline ? "PERSISTENT OFFLINE READ PASS" : "Read PASS (not fully offline)");
            emit(report, summary);
            return summary;
        }

        private void checkpoint(long[] after) {
            previousAge = after[0]; previousReads = after[1]; previousPings = after[2]; previousFps = after[3];
        }

        String monitor(Context context, BooleanSupplier cancelled, Consumer<String> report,
                       Consumer<String> display, long durationMs) throws Exception {
            if (!alive() || !reusable || !monitoring.compareAndSet(false, true))
                throw new IOException("Retained helper unavailable or busy");
            String result;
            boolean attempted = false;
            try {
                if (Settings.Global.getInt(context.getContentResolver(), Settings.Global.ADB_ENABLED, -1) != 1)
                    throw new IOException("USB debugging must remain enabled");
                check(cancelled);
                long[] before = lane.call("monitor idle stats", 2500, this::stats);
                emit(report, "Monitoring start pid=" + pid + "; idle ms=" + (before[0] - previousAge)
                        + "; idle metrics delta=" + (before[1] - previousReads)
                        + "; idle ping delta=" + (before[2] - previousPings)
                        + "; idle FPS delta=" + (before[3] - previousFps)
                        + "; callback attached=" + (before[4] != 0));
                emit(report, lane.call("verify retained identity", 2500, () -> ping(helper, pid)));
                telemetry.resetCpuBaseline();
                attempted = true;
                result = live(context, helper, pid, telemetry, lane,
                        () -> cancelled.getAsBoolean() || revoked || !alive(), report, display, durationMs);
            } catch (InterruptedException stopped) {
                if (revoked) result = "Monitoring stopped: USB debugging disabled.";
                else if (!alive()) result = "Monitoring stopped: helper lost.";
                else if (cancelled.getAsBoolean()) result = "Monitoring stopped by request.";
                else throw stopped;
            } catch (Exception failure) {
                observeFailure(failure);
                throw failure;
            } finally {
                Thread.interrupted();
                try {
                    if (alive()) {
                        if (attempted)
                            lane.call("event stop", 3000, () -> request(helper, OfflineHelperMain.EVENT_STOP, pid));
                        long[] after = lane.call("monitor idle checkpoint", 2500, this::stats);
                        if (after[4] != 0) throw new IOException("Callback still attached");
                        checkpoint(after);
                        emit(report, "Monitoring stopped; helper retained pid=" + pid
                                + "; total metrics=" + after[1] + "; pings=" + after[2]
                                + "; FPS/foreground requests=" + after[3] + "; callback attached=false");
                    } else {
                        markDead();
                        emit(report, "Monitoring cleanup: helper gone pid=" + pid);
                    }
                } catch (Exception failure) {
                    observeFailure(failure);
                    reusable = false;
                    if (alive()) {
                        emit(report, "Monitoring cleanup unconfirmed; explicit helper stop required: " + failure.getMessage());
                        throw failure;
                    }
                    emit(report, "Monitoring cleanup: helper gone pid=" + pid);
                } finally { monitoring.set(false); }
            }
            if (!alive()) throw new IOException("Persistent helper lost; start again using saved pairing");
            if (revoked) return "Monitoring stopped: USB debugging disabled; retained helper invalidated.";
            return result + "\nRETAINED HELPER MONITOR STOP PASS; pid=" + pid;
        }

        void stop() throws Exception {
            stopping = true;
            reusable = false;
            lane.close();
            if (!alive()) {
                markDead();
                Log.i(TAG, "Helper already stopped pid=" + pid);
                return;
            }
            // Independent bounded STOP can release an idle helper even if a previous read failed.
            try (OfflineRequestLane cleanup = new OfflineRequestLane("OfflineCleanup")) {
                cleanup.call("STOP", 1000, () -> request(helper, OfflineHelperMain.STOP, pid));
                Log.i(TAG, "STOP acknowledged pid=" + pid + "; awaiting Binder death");
            } catch (android.os.DeadObjectException alreadyDead) {
                markDead();
            } catch (Exception failure) {
                if (alive()) throw failure;
                markDead();
            }
            if (alive()) death.await(5, java.util.concurrent.TimeUnit.SECONDS);
            if (alive()) throw new IOException("Shutdown requested; waiting for Binder death notification");
            markDead();
            Log.i(TAG, "Helper shutdown verified pid=" + pid);
        }
    }

    private static Session launch(Context context, Shell shell, BooleanSupplier cancelled,
                                  Consumer<String> report, String authority, long durationMs) throws Exception {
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
            return new Session(helper, helperPid, pending.owner);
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
