package com.onyx.perfmonitor;

import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import androidx.annotation.RequiresApi;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbStream;
import io.github.muntashirakon.adb.OnyxPairingConnection;
import java.net.Socket;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * WADB4.1 foundation, deliberately not wired to MonitoringEngine yet.
 * All blocking operations belong to one background worker. No arbitrary host
 * or shell command is accepted from callers. A connection never creates keys.
 */
@RequiresApi(30)
final class WirelessAdbConnection implements AutoCloseable {
    private static final String HOST = "127.0.0.1";
    private static final String SHELL_END = "__ONYX_WADB_SHELL_END__";
    private final Manager manager;
    private final WadbIdentityGate.Lease identityLease;
    private final Thread owner = Thread.currentThread();
    private final int port;
    private final boolean rootShell;
    private boolean closed;
    private boolean helperOpened;

    private WirelessAdbConnection(Manager manager, int port, boolean rootShell,
                                  WadbIdentityGate.Lease identityLease) {
        this.manager = manager;
        this.identityLease = identityLease;
        this.port = port;
        this.rootShell = rootShell;
    }

    static boolean supported() { return Build.VERSION.SDK_INT >= 30; }

    private static void requireSupported() throws IOException {
        if (!supported()) throw new IOException("Wireless ADB requires Android 11 or later");
    }

    static boolean validPort(int port) { return port > 1024 && port <= 65535; }
    static boolean validCode(String code) { return code != null && code.matches("[0-9]{6}"); }

    private static void check(BooleanSupplier cancelled) throws InterruptedException {
        if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean())
            throw new InterruptedException("Wireless ADB operation cancelled");
    }

    /** Pair only after explicit user action, using a local port and a six-digit code. */
    static void pair(Context context, int port, String code, BooleanSupplier cancelled) throws Exception {
        requireSupported();
        if (!validPort(port) || !validCode(code)) throw new IOException("Invalid local pairing parameters");
        check(cancelled);
        try (WadbIdentityGate.Lease lease = acquireIdentity()) {
            Manager manager = new Manager(context.getApplicationContext(), true);
            try {
                check(cancelled);
                try (OnyxPairingConnection pairing = new OnyxPairingConnection(HOST, port,
                        code.getBytes(StandardCharsets.UTF_8), manager.privateKey, manager.certificate,
                        manager.getDeviceName());
                     WadbIoDeadline guard = new WadbIoDeadline(pairing.cancellationSocket(), 8000, cancelled)) {
                    pairing.start();
                    guard.complete();
                }
                check(cancelled);
            } finally {
                disconnect(manager);
            }
        }
    }

    static WirelessAdbConnection connect(Context context, int port, BooleanSupplier cancelled) throws Exception {
        return connect(context, port, cancelled, null);
    }

    private static WirelessAdbConnection connect(Context context, int port, BooleanSupplier cancelled,
                                                  WirelessAdbDiscoveryBudget budget) throws Exception {
        requireSupported();
        if (!validPort(port)) throw new IOException("Invalid local connection port");
        check(cancelled);
        WadbIdentityGate.Lease lease = acquireIdentity();
        Manager manager = null;
        boolean success = false;
        try {
            manager = new Manager(context.getApplicationContext(), false);
            check(cancelled);
            if (budget != null) {
                long remaining = budget.remaining(SystemClock.elapsedRealtime());
                if (remaining == 0) throw new IOException("Discovery budget exhausted");
                manager.setTimeout(Math.min(10000L, remaining), TimeUnit.MILLISECONDS);
            }
            if (!manager.connect(HOST, port)) throw new IOException("Wireless ADB connection rejected");
            BooleanSupplier withinBudget = () -> cancelled.getAsBoolean() ||
                    (budget != null && budget.remaining(SystemClock.elapsedRealtime()) == 0);
            String identity = shell(manager, "id", withinBudget);
            if (!identity.startsWith("uid=2000(shell)") && !identity.startsWith("uid=0(root)"))
                throw new IOException("Unexpected ADB shell identity");
            check(cancelled);
            if (budget != null && budget.remaining(SystemClock.elapsedRealtime()) == 0)
                throw new IOException("Discovery budget exhausted");
            WirelessAdbConnection connection = new WirelessAdbConnection(manager, port, identity.startsWith("uid=0(root)"), lease);
            success = true;
            return connection;
        } finally {
            if (!success) {
                try { if (manager != null) disconnect(manager); }
                finally { lease.close(); }
            }
        }
    }

    private static WadbIdentityGate.Lease acquireIdentity() throws IOException {
        WadbIdentityGate.Lease lease = WadbIdentityGate.INSTANCE.acquire(false);
        if (lease == null) throw new IOException("Wireless ADB identity reset in progress");
        return lease;
    }

    /** Current daemon property, last verified port, then locally verified mDNS. */
    static WirelessAdbConnection discoverAndConnect(Context context, int lastPort,
            BooleanSupplier cancelled, Consumer<String> log) throws Exception {
        return discoverAndConnect(context, lastPort, cancelled, log, null);
    }

    static WirelessAdbConnection discoverAndConnect(Context context, int lastPort,
            BooleanSupplier cancelled, Consumer<String> log,
            WirelessAdbDiscoveryBudget budget) throws Exception {
        requireSupported();
        check(cancelled);
        if (budget != null) budget.start(SystemClock.elapsedRealtime());
        int current = WirelessAdbDiscovery.readCurrentPort();
        int[] candidates = current == lastPort ? new int[]{current} : new int[]{current, lastPort};
        for (int candidate : candidates) {
            if (!validPort(candidate) || (budget != null
                    && !budget.acquire(candidate, SystemClock.elapsedRealtime()))) continue;
            try { return connect(context, candidate, cancelled, budget); }
            catch (InterruptedException interrupted) { throw interrupted; }
            catch (Exception failure) {
                check(cancelled);
                log.accept("Local connection port failed; trying next discovery source.");
            }
        }
        WirelessAdbConnection[] found = new WirelessAdbConnection[1];
        try {
            WirelessAdbDiscovery.findPort(context.getApplicationContext(), cancelled, log, port -> {
                check(cancelled);
                try {
                    found[0] = connect(context, port, cancelled, budget);
                    return true;
                } catch (InterruptedException interrupted) { throw interrupted; }
                catch (Exception failure) {
                    check(cancelled);
                    log.accept("Discovered local port unavailable.");
                    return false;
                }
            }, budget);
            check(cancelled);
            if (found[0] == null) throw new IOException("No verified Wireless ADB transport");
            return found[0];
        } catch (Exception failure) {
            if (found[0] != null) found[0].close();
            throw failure;
        }
    }

    /** Fixed read-only discovery, on the dedicated scan connection only. */
    String findScanGpuDirectories(BooleanSupplier cancelled) throws Exception {
        requireOwner();
        if (closed) throw new IOException("Wireless ADB connection closed");
        return shell(manager, "find /sys/devices -maxdepth 9 -type d "
                + "\\( -name devfreq -o -name '*.mali' \\) 2>/dev/null; echo __FIND_RC$?", cancelled);
    }

    /** One-shot diagnostic on a dedicated authenticated connection, never the live lane. */
    String fpsDiagnostic(Context context, int displayId, BooleanSupplier cancelled) throws Exception {
        requireOwner();
        if (closed || helperOpened) throw new IOException("Diagnostic requires a dedicated connection");
        check(cancelled);
        String command = FpsDiagnostics.launchCommand(context.getApplicationInfo().sourceDir, displayId);
        // Match END even if the legacy ADB shell converts LF into CRLF.
        byte[] markerName = (FpsDiagnostics.END + "=").getBytes(StandardCharsets.UTF_8);
        ByteArrayOutputStream output = new ByteArrayOutputStream(8192);
        byte[] buffer = new byte[4096];
        boolean complete = false;
        int matched = 0;
        boolean sawMarker = false;
        try (WadbIoDeadline guard = new WadbIoDeadline(transportSocket(manager),
                FpsDiagnostics.COMMAND_TIMEOUT_MS, cancelled)) {
            try (AdbStream stream = manager.openStream("shell:" + command)) {
                while (!complete) {
                    check(cancelled);
                    int available = stream.available();
                    if (available <= 0) { Thread.sleep(10); continue; }
                    int count = stream.read(buffer, 0, Math.min(buffer.length, available));
                    if (count <= 0) throw new IOException("FPS diagnostic stream ended");
                    if (output.size() + count > FpsDiagnostics.WIRE_LIMIT)
                        throw new IOException("FPS diagnostic exceeded output limit");
                    output.write(buffer, 0, count);
                    for (int i = 0; i < count; i++) {
                        byte value = buffer[i];
                        if (sawMarker) {
                            if (value == '\n') { complete = true; break; }
                        } else if (value == markerName[matched]) {
                            if (++matched == markerName.length) sawMarker = true;
                        } else matched = value == markerName[0] ? 1 : 0;
                    }
                }
            }
            guard.complete();
        }
        return FpsDiagnostics.decodeLaunch(new String(output.toByteArray(), StandardCharsets.UTF_8));
    }

    int port() { return port; }
    boolean rootShell() { return rootShell; }

    /** Launch the helper from this application's own installed APK, not the probe APK. */
    WirelessAdbHelperChannel openHelper(Context context, BooleanSupplier cancelled) throws Exception {
        requireOwner();
        if (closed || helperOpened) throw new IOException("Wireless ADB helper already opened or connection closed");
        check(cancelled);
        String apk = context.getApplicationInfo().sourceDir;
        if (apk == null || !apk.matches("/data/app/[A-Za-z0-9_./+=~-]+/base\\.apk"))
            throw new IOException("Unsupported installed ONYX APK path");
        int pid = android.os.Process.myPid();
        long ticks = HelperProcessIdentity.readStartTime(pid);
        if (ticks < 0 || HelperProcessIdentity.parseStartTime(
                shell(manager, "cat /proc/" + pid + "/stat", cancelled), pid) != ticks)
            throw new IOException("Shell cannot verify ONYX owner identity");
        String destination = "shell:CLASSPATH='" + apk + "' exec app_process /system/bin"
                + " --nice-name=onyx_wadb_helper " + RootMetricsHelper.class.getName()
                + " " + pid + " " + ticks;
        Socket socket = transportSocket(manager);
        AdbStream stream;
        try (WadbIoDeadline guard = new WadbIoDeadline(socket, 5000, cancelled)) {
            stream = manager.openStream(destination);
            guard.complete();
        }
        WirelessAdbHelperChannel channel = new WirelessAdbHelperChannel(stream, cancelled, socket);
        boolean success = false;
        try {
            if (!"OK".equals(channel.ping())) throw new IOException("Unexpected ONYX helper PING");
            helperOpened = true;
            success = true;
            return channel;
        } finally {
            if (!success) channel.close();
        }
    }

    /** Explicit consent is collected by setup; never called during recovery. */
    void enableUsbDebugging(BooleanSupplier cancelled) throws Exception {
        requireOwner();
        check(cancelled);
        if (!"1".equals(shell(manager, "settings get global adb_enabled", cancelled))) {
            check(cancelled);
            shell(manager, "settings put global adb_enabled 1", cancelled);
        }
        if (!"1".equals(shell(manager, "settings get global adb_enabled", cancelled)))
            throw new IOException("USB debugging activation not verified");
    }

    // Fixed grant to this installed app only, after explicit opt-in.
    void grantAutoBootstrap(Context context, BooleanSupplier cancelled) throws Exception {
        requireOwner();
        check(cancelled);
        if (closed || helperOpened || rootShell
                || !"com.onyx.perfmonitor".equals(context.getPackageName())
                || !WirelessAdbBackend.usbEnabled(context)
                || !WadbAutoBootstrap.claimGrant(context)) return;
        check(cancelled);
        if (!WadbAutoBootstrap.enabled(context)) return;
        shell(manager, "pm grant --user " + (android.os.Process.myUid() / 100000)
                + " com.onyx.perfmonitor android.permission.WRITE_SECURE_SETTINGS", cancelled);
        android.util.Log.i("OnyxWadb", "Optional startup permission granted="
                + WadbAutoBootstrap.granted(context));
    }

    WirelessAdbHelperChannel openOfflineHelper(Context context, BooleanSupplier cancelled) throws Exception {
        requireOwner();
        if (closed || helperOpened || rootShell) throw new IOException("Detached helper requires shell ADB");
        check(cancelled);
        WadbOfflineClient.checkPrevious();
        WadbOfflineTicket previous = WadbOfflineTicket.load(context);
        if (previous != null) {
            String stat = shell(manager, "if kill -0 " + previous.pid + " 2>/dev/null; then cat /proc/"
                    + previous.pid + "/stat 2>/dev/null || echo UNKNOWN; else echo GONE; fi", cancelled);
            long ticks = HelperProcessIdentity.parseStartTime(stat, previous.pid);
            if (!"GONE".equals(stat) && (ticks < 0 || ticks == previous.ticks))
                throw new IOException("Previous offline helper still alive; waiting for reattachment");
            WadbOfflineTicket.clear(context, previous);
        }
        String apk = context.getApplicationInfo().sourceDir;
        if (apk == null || !apk.matches("/data/app/[A-Za-z0-9_./+=~-]+/base\\.apk"))
            throw new IOException("Unsupported installed ONYX APK path");
        if (!"1".equals(shell(manager, "settings get global adb_enabled", cancelled)))
            throw new IOException("USB debugging must be enabled");
        String nonce = "onyx_offline_" + java.util.UUID.randomUUID().toString().replace("-", "");
        WadbOfflineProvider.Pending pending = WadbOfflineProvider.begin(nonce);
        WadbOfflineClient client = null;
        boolean success = false;
        try {
            String cmd = "if command -v nohup >/dev/null && command -v setsid >/dev/null; then "
                    + "umask 077; f=$(mktemp /data/local/tmp/onyx_wadb.XXXXXXXX); "
                    + "if [ -n \"$f\" ] && [ -f \"$f\" ]; then trap 'rm -f \"$f\"' EXIT; "
                    + "CLASSPATH='" + apk + "' nohup setsid /system/bin/app_process /system/bin"
                    + " --nice-name=onyx_wadb_offline " + WadbOfflineMain.class.getName()
                    + " " + nonce + " " + android.os.Process.myUid() + " " + android.os.Process.myPid()
                    + " </dev/null >\"$f\" 2>&1 & child=$!; echo LAUNCH_REQUESTED; sleep 4; "
                    + "if kill -0 \"$child\" 2>/dev/null; then echo STARTER_PID_ALIVE; fi; "
                    + "rm -f \"$f\"; fi; fi";
            String result = shell(manager, cmd, cancelled);
            if (!result.contains("LAUNCH_REQUESTED")) throw new IOException("Offline bootstrap unavailable");
            pending.await(cancelled);
            client = new WadbOfflineClient(context, pending);
            check(cancelled);
            helperOpened = true;
            close(); // release TLS transport and identity lease before retaining
            check(cancelled);
            client.retain();
            WirelessAdbHelperChannel channel = new WirelessAdbHelperChannel(client, cancelled);
            if (!"OK".equals(channel.ping())) throw new IOException("Offline helper PING failed");
            success = true;
            return channel;
        } finally {
            WadbOfflineProvider.end(pending);
            if (!success && client != null) client.close();
        }
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner)
            throw new IllegalStateException("Wireless ADB connection belongs to its worker");
    }

    @Override public void close() {
        requireOwner();
        if (closed) return;
        closed = true;
        try { disconnect(manager); }
        finally { identityLease.close(); }
    }

    private static void disconnect(Manager manager) {
        boolean interrupted = Thread.interrupted();
        try { manager.disconnect(); }
        catch (Exception failure) {
            android.util.Log.w("OnyxWadb", "Transport cleanup failed: " + failure.getClass().getSimpleName());
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static Socket transportSocket(Manager manager) throws Exception {
        io.github.muntashirakon.adb.AdbConnection connection = manager.getAdbConnection();
        if (connection == null) throw new IOException("ADB transport unavailable");
        java.lang.reflect.Field field = io.github.muntashirakon.adb.AdbConnection.class.getDeclaredField("mSocket");
        field.setAccessible(true);
        Object value = field.get(connection);
        if (!(value instanceof Socket)) throw new IOException("ADB socket unavailable");
        return (Socket) value;
    }

    private static String shell(Manager manager, String command, BooleanSupplier cancelled) throws Exception {
        check(cancelled);
        try (WadbIoDeadline guard = new WadbIoDeadline(transportSocket(manager), 10000, cancelled)) {
            String result = null;
            try (AdbStream stream = manager.openStream("shell:" + command + "; printf '\\n" + SHELL_END + "\\n'")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            long deadline = SystemClock.elapsedRealtime() + 10000;
            while (SystemClock.elapsedRealtime() < deadline && out.size() < 32768) {
                check(cancelled);
                int available = stream.available();
                if (available <= 0) { Thread.sleep(10); continue; }
                int count = stream.read(buffer, 0, Math.min(buffer.length, available));
                if (count <= 0) break;
                if (out.size() + count > 32768) throw new IOException("Shell response too large");
                out.write(buffer, 0, count);
                String text = new String(out.toByteArray(), StandardCharsets.UTF_8).replace("\r\n", "\n");
                int end = text.indexOf("\n" + SHELL_END + "\n");
                if (end >= 0) { result = text.substring(0, end).trim(); break; }
            }
            }
            guard.complete();
            if (result != null) return result;
        }
        throw new IOException("Wireless ADB shell response unavailable");
    }

    private static final class Manager extends AbsAdbConnectionManager {
        private final PrivateKey privateKey;
        private final Certificate certificate;

        Manager(Context context, boolean allowCreate) throws Exception {
            setApi(Build.VERSION.SDK_INT);
            setTimeout(10, TimeUnit.SECONDS);
            setThrowOnUnauthorised(true);
            WirelessAdbIdentity identity = allowCreate ? WirelessAdbIdentity.loadOrCreate(context)
                    : WirelessAdbIdentity.loadExisting(context);
            privateKey = identity.privateKey;
            certificate = identity.certificate;
        }
        @Override protected PrivateKey getPrivateKey() { return privateKey; }
        @Override protected Certificate getCertificate() { return certificate; }
        @Override protected String getDeviceName() { return "ONYX Wireless ADB"; }
    }
}
