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
import android.os.Handler;
import android.os.Looper;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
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
    static final String LIVE = "fps_live";
    static final String DURATION = "fps_duration";
    private static final String ACTION_CANCEL = "com.onyx.adbprobe.CANCEL_FPS_TEST";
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
    private boolean startingTest;
    private boolean live;
    private long durationMs = 180000;
    private final Runnable liveDeadline = () -> {
        if (!completed.get()) {
            finish("Live FPS test exceeded service deadline; stopping.");
            stopSelf();
        }
    };
    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager overlayManager;
    private TextView overlay;
    private final Runnable attachTimeout = () -> {
        if (startingTest && worker == null) {
            finish("Visible overlay did not attach; test not started.");
            stopSelf();
        }
    };

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_CANCEL.equals(intent.getAction())) {
            finish("FPS test cancelled from notification.");
            stopSelf();
            return START_NOT_STICKY;
        }
        if (worker != null || startingTest) return START_NOT_STICKY;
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
        live = intent.getBooleanExtra(LIVE, false);
        durationMs = intent.getLongExtra(DURATION, 180000) == 600000 ? 600000 : 180000;
        try {
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                    "Wireless ADB FPS test", NotificationManager.IMPORTANCE_LOW));
            PendingIntent open = PendingIntent.getActivity(this, ID,
                    new Intent(this, ProbeActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            PendingIntent cancel = PendingIntent.getService(this, ID + 1,
                    new Intent(this, FpsProbeService.class).setAction(ACTION_CANCEL),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification notice = new Notification.Builder(this, CHANNEL)
                    .setSmallIcon(android.R.drawable.ic_menu_info_details)
                    .setContentTitle(live ? "ONYX live telemetry test (" + durationMs / 60000 + " min)" : "ONYX FPS test running")
                    .setContentText("Visible FPS test overlay active during test. Return when notification disappears.")
                    .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
                    .addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,
                            "Stop test", cancel).build()).build();
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(ID, notice);
        } catch (RuntimeException failure) {
            finish("Foreground promotion failed: " + failure.getClass().getSimpleName());
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        report("WADB3.4.1.1 foreground service active: "
                + (Build.VERSION.SDK_INT >= 34 ? "specialUse" : "legacy")
                + ", separate process PID " + android.os.Process.myPid());
        startingTest = true;
        if (live) main.postDelayed(liveDeadline, durationMs + 30000);
        try {
            attachTestOverlay(port, startId);
        } catch (RuntimeException failure) {
            finish("Visible overlay failed: " + ProbeActivity.describeFailure(failure));
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void attachTestOverlay(int port, int startId) {
        if (!Settings.canDrawOverlays(this)) {
            throw new SecurityException("Overlay permission is missing");
        }
        overlayManager = getSystemService(WindowManager.class);
        if (overlayManager == null) throw new IllegalStateException("WindowManager unavailable");
        TextView view = new TextView(this);
        view.setText(live ? "WADB · -- FPS" : "ONYX · FPS TEST");
        view.setTextColor(Color.WHITE);
        view.setTextSize(12);
        view.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xff182332);
        background.setCornerRadius(dp(6));
        view.setBackground(background);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = dp(12);
        params.y = dp(96);
        params.setTitle("ONYX WADB FPS test");
        // Match the permitted touch-through opacity of the production overlay.
        float alpha = .8f;
        if (Build.VERSION.SDK_INT >= 31) {
            android.hardware.input.InputManager input =
                    getSystemService(android.hardware.input.InputManager.class);
            if (input != null) alpha = Math.min(alpha, input.getMaximumObscuringOpacityForTouch());
        }
        params.alpha = alpha;
        overlay = view;
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                main.post(() -> {
                    if (cancelled || overlay != v || worker != null || !v.isAttachedToWindow()) return;
                    main.removeCallbacks(attachTimeout);
                    report("Visible TYPE_APPLICATION_OVERLAY attached in FPS service process; alpha=" + params.alpha);
                    worker = new Thread(() -> execute(port, startId), "OnyxWadbFpsWorker");
                    worker.start();
                });
            }
            @Override public void onViewDetachedFromWindow(View v) {
                if (!cancelled && overlay == v) {
                    report("Test overlay unexpectedly detached; aborting.");
                    stopSelf();
                }
            }
        });
        main.postDelayed(attachTimeout, 3000);
        overlayManager.addView(view, params);
    }

    private void removeTestOverlay() {
        main.removeCallbacks(attachTimeout);
        TextView view = overlay;
        overlay = null;
        if (view != null && overlayManager != null) {
            try { overlayManager.removeViewImmediate(view); }
            catch (RuntimeException ignored) {}
        }
        overlayManager = null;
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
            result = PersistentHelperProbe.test(manager, apk, pid, ticks, this::isCancelled,
                    this::report, true, live ? this::updateLiveOverlay : null, durationMs,
                    live ? new LiveTelemetry(getApplicationContext()) : null);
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
        stopSelf();
    }

    private void updateLiveOverlay(String text) {
        main.post(() -> {
            if (!cancelled && !completed.get() && overlay != null && overlay.isAttachedToWindow())
                if (!text.contentEquals(overlay.getText())) overlay.setText(text);
        });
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
        main.removeCallbacksAndMessages(null);
        removeTestOverlay();
        if (worker != null) worker.interrupt();
        finish("FPS service stopped before completion.");
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
