package com.onyx.adbprobe;

import android.content.Context;
import android.net.Credentials;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.wifi.WifiManager;
import android.os.Process;
import android.os.SystemClock;
import android.provider.Settings;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Log;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** WADB5.1: prove detached local IPC survives closing ADB and disabling Wi-Fi. */
final class OfflineHelperProbe {
    private static final String TAG = "OnyxWadbOffline";
    interface Shell { String run(String fixedCommand) throws Exception; }

    private OfflineHelperProbe() {}

    static String run(Context context, Shell shell, Runnable disconnect,
                      BooleanSupplier cancelled, Consumer<String> report) throws Exception {
        String apk = context.getApplicationInfo().sourceDir;
        if (!apk.matches("/data/app/[A-Za-z0-9_./+=~-]+/base\\.apk"))
            throw new IOException("Unsupported installed probe APK path");
        String endpoint = "onyx_offline_" + UUID.randomUUID().toString().replace("-", "");
        int uid = Process.myUid(), pid = Process.myPid();
        try (LocalServerSocket server = new LocalServerSocket(endpoint)) {
            // Launch in a separate session, with all standard streams detached.
            // No file writes, remote socket, root access, or general shell endpoint.
            String cmd = "if command -v nohup >/dev/null && command -v setsid >/dev/null; then "
                    + "CLASSPATH='" + apk + "' nohup setsid /system/bin/app_process /system/bin"
                    + " --nice-name=onyx_wadb_offline_probe com.onyx.adbprobe.OfflineHelperMain "
                    + endpoint + " " + uid + " " + pid
                    + " </dev/null >/dev/null 2>&1 & echo LAUNCH_REQUESTED; "
                    + "else echo DETACH_UNAVAILABLE; fi";
            String launch = shell.run(cmd);
            if (!launch.contains("LAUNCH_REQUESTED")) throw new IOException("Detach tools unavailable");
            try (LocalSocket socket = acceptShell(server, cancelled)) {
                // The helper is the only connection needed for the rest of the test.
                socket.setSoTimeout(3000);
                Credentials peer = socket.getPeerCredentials();
                int helperPid = peer.getPid();
                DataInputStream in = new DataInputStream(socket.getInputStream());
                DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                try {
                    ping(in, out, helperPid);
                    emit(report, "Baseline PASS: shell UID 2000, helper PID " + helperPid);
                    disconnect.run();
                    emit(report, "ADB transport closed deliberately. TURN OFF WIFI NOW. Stay on the probe; test runs for 90 seconds.");
                    long start = SystemClock.elapsedRealtime();
                    int passed = 0, offline = 0;
                    WifiManager wifi = context.getApplicationContext().getSystemService(WifiManager.class);
                    while (SystemClock.elapsedRealtime() - start < 90000) {
                        check(cancelled);
                        long t = SystemClock.elapsedRealtime();
                        ping(in, out, helperPid);
                        int debugging;
                        try { debugging = Settings.Global.getInt(context.getContentResolver(), "adb_wifi_enabled", -1); }
                        catch (RuntimeException unavailable) { debugging = -1; }
                        String wifiState = "unknown";
                        try { if (wifi != null) wifiState = wifi.isWifiEnabled() ? "on" : "off"; }
                        catch (RuntimeException unavailable) { /* report unknown */ }
                        passed++;
                        if ("off".equals(wifiState) && debugging == 0) offline++;
                        emit(report, "PING " + passed + " OK pid=" + helperPid
                                + " wifi=" + wifiState + " adb_wifi_enabled=" + debugging
                                + " elapsed=" + (t - start) / 1000 + "s"
                                + " reply=" + (SystemClock.elapsedRealtime() - t) + "ms");
                        Thread.sleep(2000);
                    }
                    return "Detached helper test finished. " + passed + " valid replies; "
                            + offline + " with Wi-Fi and Wireless debugging both off. "
                            + (offline > 0 ? "OFFLINE SURVIVAL PASS" : "INCONCLUSIVE: no verified offline interval.");
                } finally {
                    try { out.writeByte(OfflineHelperMain.STOP); out.flush(); }
                    catch (IOException ignored) { /* closing the socket also ends the helper */ }
                }
            }
        }
    }

    private static LocalSocket acceptShell(LocalServerSocket server, BooleanSupplier cancelled) throws Exception {
        long deadline = SystemClock.elapsedRealtime() + 10000;
        StructPollfd poll = new StructPollfd();
        poll.fd = server.getFileDescriptor();
        poll.events = (short) OsConstants.POLLIN;
        while (SystemClock.elapsedRealtime() < deadline) {
            check(cancelled);
            if (Os.poll(new StructPollfd[]{poll}, 200) <= 0) continue;
            if ((poll.revents & OsConstants.POLLIN) == 0) throw new IOException("Local listener failed");
            LocalSocket peer = server.accept();
            boolean verified = false;
            try {
                Credentials credentials = peer.getPeerCredentials();
                verified = credentials.getUid() == 2000 && credentials.getPid() > 0;
                if (verified) return peer;
            } finally {
                if (!verified) peer.close();
            }
        }
        throw new IOException("No shell-UID helper connected (detach or SELinux restriction)");
    }

    private static void ping(DataInputStream in, DataOutputStream out, int pid) throws IOException {
        out.writeByte(OfflineHelperMain.PING);
        out.flush();
        if (in.readInt() != OfflineHelperMain.MAGIC || in.readInt() != 2000
                || in.readInt() != pid || !in.readUTF().startsWith("cpu "))
            throw new IOException("Invalid shell helper reply");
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
