package com.onyx.adbprobe;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.ResultReceiver;
import android.os.SystemClock;
import android.util.Log;

import io.github.muntashirakon.adb.AdbStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/** Separate process owns the ADB transport, helper, test and foreground notification. */
public final class FpsProbeService extends Service {
    static final String SESSION = "fps_session";
    static final String PORT = "fps_port";
    static final String RECEIVER = "fps_receiver";
    static final String MESSAGE = "fps_message";
    static final int DONE = 1;
    private static final String CHANNEL = "wadb_fps_test";
    private static final String TAG = "OnyxWadbFps";
    private static final int ID = 311;
    private static final String MARKER = "ONYX_WADB_FPS_SHELL_END";
    private final AtomicBoolean completed = new AtomicBoolean();
    private volatile boolean cancelled;
    private Thread worker;
    private ResultReceiver receiver;
    private long started;

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (worker != null) return START_NOT_STICKY;
        String session = intent == null ? null : intent.getStringExtra(SESSION);
        int port = intent == null ? -1 : intent.getIntExtra(PORT, -1);
        if (session == null || port <= 0 || port > 65535) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        receiver = Build.VERSION.SDK_INT >= 33
                ? intent.getParcelableExtra(RECEIVER, ResultReceiver.class)
                : intent.getParcelableExtra(RECEIVER);
        started = SystemClock.elapsedRealtime();
        try {
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                    "Wireless ADB FPS test", NotificationManager.IMPORTANCE_LOW));
            PendingIntent open = PendingIntent.getActivity(this, ID,
                    new Intent(this, ProbeActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification notice = new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_menu_info_details)
                    .setContentTitle("ONYX FPS test running")
                    .setContentText("Switch to your game. Return when this notification disappears.")
                    .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).build();
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(ID, notice);
        } catch (RuntimeException failure) {
            finish("Foreground promotion failed: " + failure.getClass().getSimpleName());
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        report("WADB3.2.3 foreground service active: "
                + (Build.VERSION.SDK_INT >= 34 ? "specialUse" : "legacy")
                + ", separate process PID " + android.os.Process.myPid());
        worker = new Thread(() -> execute(port, startId), "OnyxWadbFpsWorker");
        worker.start();
        return START_NOT_STICKY;
    }

    private void execute(int port, int startId) {
        ProbeActivity.Manager manager = null;
        String result;
        try {
            checkCancelled();
            // The UI must already have connected. Never create a new key in this process.
            manager = new ProbeActivity.Manager(getApplicationContext(), false);
            if (!manager.connect("127.0.0.1", port)) throw new IOException("Service connection rejected");
            String uid = shell(manager, "id");
            if (!uid.startsWith("uid=2000(shell)") && !uid.startsWith("uid=0(root)"))
                throw new IOException("Unexpected shell identity");
            report("Service ADB transport verified on port " + port);
            String apk = null;
            for (String line : shell(manager, "pm path com.onyx.perfmonitor").split("\\r?\\n")) {
                if (line.startsWith("package:") && line.endsWith("/base.apk")) {
                    apk = line.substring("package:".length()).trim();
                    break;
                }
            }
            if (apk == null || !apk.matches("/data/app/[A-Za-z0-9_./+=~-]+/base\\.apk"))
                throw new IOException("Installed ONYX helper APK unavailable");
            int pid = android.os.Process.myPid();
            long ticks = PersistentHelperProbe.ownerStart(pid);
            if (PersistentHelperProbe.parseStart(shell(manager, "cat /proc/" + pid + "/stat"), pid) != ticks)
                throw new IOException("Shell cannot verify service owner identity");
            result = PersistentHelperProbe.test(manager, apk, pid, ticks, this::isCancelled, this::report, true);
        } catch (Exception failure) {
            result = isCancelled() ? "FPS test cancelled." : "FPS test FAILED: " + ProbeActivity.describeFailure(failure);
        } finally {
            Thread.interrupted();
            if (manager != null) {
                try { manager.disconnect(); }
                catch (Exception ignored) { Log.w(TAG, "Service transport cleanup failed"); }
            }
        }
        finish(result);
        stopSelf(startId);
    }

    private String shell(ProbeActivity.Manager manager, String command) throws Exception {
        checkCancelled();
        String destination = "shell:" + command + "; printf '\\n" + MARKER + "\\n'";
        try (AdbStream stream = manager.openStream(destination)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            long deadline = SystemClock.elapsedRealtime() + 10000;
            while (SystemClock.elapsedRealtime() < deadline && out.size() < 32768) {
                checkCancelled();
                int available = stream.available();
                if (available <= 0) { Thread.sleep(10); continue; }
                int count = stream.read(buffer, 0, Math.min(buffer.length, available));
                if (count <= 0) break;
                out.write(buffer, 0, count);
                String text = new String(out.toByteArray(), StandardCharsets.UTF_8);
                int end = text.indexOf(MARKER);
                if (end >= 0) return text.substring(0, end).trim();
            }
        }
        throw new IOException("Service shell reply unavailable");
    }

    private boolean isCancelled() { return cancelled || Thread.currentThread().isInterrupted(); }
    private void checkCancelled() throws InterruptedException {
        if (isCancelled()) throw new InterruptedException("FPS service cancelled");
    }

    private void report(String message) {
        if (!completed.get()) send(0, message);
    }

    private void finish(String message) {
        if (completed.compareAndSet(false, true))
            send(DONE, message + "\nService elapsed: " + (SystemClock.elapsedRealtime() - started) + " ms");
    }

    private void send(int code, String message) {
        Log.i(TAG, message);
        if (receiver != null) {
            Bundle data = new Bundle();
            data.putString(MESSAGE, message);
            receiver.send(code, data);
        }
    }

    @Override public IBinder onBind(Intent intent) { return null; }
    @Override public void onTimeout(int startId) { stopSelf(startId); }
    @Override public void onDestroy() {
        cancelled = true;
        if (worker != null) worker.interrupt();
        finish("FPS service stopped before completion.");
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
