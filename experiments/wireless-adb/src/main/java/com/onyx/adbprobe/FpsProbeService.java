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
import java.util.function.Consumer;

/** Separate process owns the ADB transport, helper, test and foreground notification. */
public class FpsProbeService extends Service {
    static final String SESSION = "fps_session";
    static final String PORT = "fps_port";
    static final String RECEIVER = "fps_receiver";
    static final String MESSAGE = "fps_message";
    static final String LIVE = "fps_live";
    static final String OFFLINE = "fps_offline";
    static final String DURATION = "fps_duration";
    static final String ACTION_CANCEL = "com.onyx.adbprobe.CANCEL_FPS_TEST";
    private static final String ACTION_HIDE = "com.onyx.adbprobe.HIDE_FPS_TEST";
    private static final String ACTION_SHOW = "com.onyx.adbprobe.SHOW_FPS_TEST";
    static final int DONE = 1;
    static final int VERIFIED_PORT = 2;
    static final int RECOVERING = 3;
    private static final long RECOVERY_LIMIT_MS = 60000;
    private static final String WIFI_DEBUG = "adb_wifi_enabled";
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
    private String sessionId;
    private volatile boolean hidden;
    private boolean overlayReady;
    private final HiddenProbeStats hiddenStats = new HiddenProbeStats();
    private boolean live, offline;
    private OfflineHelperProbe.Session retainedSession;
    private volatile boolean offlineSampling;
    private long durationMs = 180000;
    private volatile boolean transportInvalidated;
    private android.database.ContentObserver wirelessObserver;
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
        if (startingTest && !overlayReady && overlay != null) {
            if (hidden && worker != null) {
                removeTestOverlay();
                report("Overlay restore timed out; monitoring remains hidden. Try Show overlay again.");
                refreshNotice();
            } else {
                finish("Visible overlay did not attach; test not started.");
                stopSelf();
            }
        }
    };

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_CANCEL.equals(action) || ACTION_HIDE.equals(action) || ACTION_SHOW.equals(action)) {
            if (sessionId == null) {
                stopSelf(startId);
                return START_NOT_STICKY;
            }
            if (!sessionId.equals(intent.getStringExtra(SESSION)) || cancelled || completed.get())
                return START_NOT_STICKY;
            if (ACTION_CANCEL.equals(action)) {
                cancelled = true;
                if (retainedSession != null && worker != null) {
                    Log.i(TAG, "Retained monitoring stop requested; waiting for worker cleanup");
                } else {
                    finish("FPS test cancelled from notification.");
                    stopSelf();
                }
            } else if (live && worker != null && (!offline || offlineSampling)) {
                if (ACTION_HIDE.equals(action)) hideOverlay();
                else showOverlay();
            }
            return START_NOT_STICKY;
        }
        if (worker != null || startingTest) return START_NOT_STICKY;
        String session = intent == null ? null : intent.getStringExtra(SESSION);
        int port = intent == null ? -1 : intent.getIntExtra(PORT, -1);
        boolean retained = this instanceof RetainedFpsProbeService;
        if (session == null || (!retained && (port <= 0 || port > 65535))) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        receiver = Build.VERSION.SDK_INT >= 33
                ? intent.getParcelableExtra(RECEIVER, ResultReceiver.class)
                : intent.getParcelableExtra(RECEIVER);
        sessionId = session;
        if (retained) retainedSession = RetainedFpsProbeService.take(session);
        started = SystemClock.elapsedRealtime();
        live = intent.getBooleanExtra(LIVE, false);
        offline = intent.getBooleanExtra(OFFLINE, false);
        durationMs = intent.getLongExtra(DURATION, 180000) == 600000 ? 600000 : offline ? 90000 : 180000;
        if (retained && retainedSession == null) {
            finish("No retained helper handoff; start again explicitly.");
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        try {
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                    "Wireless ADB FPS test", NotificationManager.IMPORTANCE_LOW));
            Notification notice = buildNotice();
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(ID, notice);
        } catch (RuntimeException failure) {
            finish("Foreground promotion failed: " + failure.getClass().getSimpleName());
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        report("WADB3.4.3 foreground service active: "
                + (Build.VERSION.SDK_INT >= 34 ? "specialUse" : "legacy")
                + (retained ? ", retained owner process PID " : ", separate process PID ")
                + android.os.Process.myPid());
        startingTest = true;
        if (live) {
            main.postDelayed(liveDeadline, durationMs + 30000);
            if (!offline) watchWireless();
        }
        try {
            attachTestOverlay(port, startId);
        } catch (RuntimeException failure) {
            finish("Visible overlay failed: " + ProbeActivity.describeFailure(failure));
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    private PendingIntent actionIntent(String action, int requestCode) {
        Intent intent = new Intent(this, getClass()).setAction(action)
                .setData(android.net.Uri.parse("onyx-wadb://fps/" + sessionId + "/" + requestCode))
                .putExtra(SESSION, sessionId);
        return PendingIntent.getService(this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private Notification buildNotice() {
        PendingIntent open = PendingIntent.getActivity(this, ID,
                new Intent(this, ProbeActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle(offline ? "ONYX offline Binder FPS test (" + durationMs / 1000 + "s)" : live ? "ONYX live telemetry test (" + durationMs / 60000 + " min)"
                        : "ONYX FPS test running")
                .setContentText(hidden ? "Overlay hidden. Sampling requested in background."
                        : "Visible FPS test overlay active during test.")
                .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true);
        if (live && retainedSession == null && (!offline || offlineSampling)) {
            builder.addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_view,
                    hidden ? "Show overlay" : "Hide overlay",
                    actionIntent(hidden ? ACTION_SHOW : ACTION_HIDE, hidden ? ID + 3 : ID + 2)).build());
        }
        builder.addAction(new Notification.Action.Builder(android.R.drawable.ic_menu_close_clear_cancel,
                retainedSession != null ? "Stop monitoring" : "Stop test", actionIntent(ACTION_CANCEL, ID + 1)).build());
        return builder.build();
    }

    private void refreshNotice() {
        try {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.notify(ID, buildNotice());
        } catch (RuntimeException failure) {
            Log.w(TAG, "Notification update failed: " + failure.getClass().getSimpleName());
        }
    }

    private void hideOverlay() {
        if (hidden || !overlayReady || overlay == null) return;
        // Remove the real window, rather than leaving a transparent overlay.
        // This deliberately tests behavior without the overlay process boost.
        hiddenStats.begin(SystemClock.elapsedRealtime());
        hidden = true;
        if (!removeTestOverlay()) {
            hiddenStats.end(SystemClock.elapsedRealtime());
            hidden = false;
            finish("Could not remove test overlay; stopping to avoid an invalid hidden test.");
            stopSelf();
            return;
        }
        report(offline ? "Overlay hidden: window removed; offline Binder worker retained." : "Overlay hidden: window removed; worker and ADB transport left running.");
        refreshNotice();
    }

    private void showOverlay() {
        if (!hidden || overlay != null) return;
        report("Show overlay requested; restoring window without restarting worker.");
        try {
            attachTestOverlay(-1, -1);
        } catch (RuntimeException failure) {
            removeTestOverlay();
            report("Overlay restore failed: " + ProbeActivity.describeFailure(failure)
                    + "; monitoring remains hidden.");
            refreshNotice();
        }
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
        view.setText(live ? (hidden ? "WADB · Resuming display…" : "WADB · -- FPS") : "ONYX · FPS TEST");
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
        overlayReady = false;
        view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                main.post(() -> {
                    if (cancelled || completed.get() || overlay != v || !v.isAttachedToWindow()) return;
                    main.removeCallbacks(attachTimeout);
                    overlayReady = true;
                    report("Visible TYPE_APPLICATION_OVERLAY attached in FPS service process; alpha=" + params.alpha);
                    if (hidden) {
                        hidden = false;
                        report(hiddenStats.end(SystemClock.elapsedRealtime()));
                        report("Overlay restored; existing worker retained.");
                        refreshNotice();
                    }
                    if (worker == null) {
                        worker = new Thread(() -> execute(port, startId), "OnyxWadbFpsWorker");
                        worker.start();
                    }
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

    private boolean removeTestOverlay() {
        main.removeCallbacks(attachTimeout);
        TextView view = overlay;
        overlay = null;
        overlayReady = false;
        if (view != null && overlayManager != null) {
            try { overlayManager.removeViewImmediate(view); }
            catch (RuntimeException failure) {
                Log.w(TAG, "Overlay removal failed: " + failure.getClass().getSimpleName());
                if (view.isAttachedToWindow()) {
                    overlay = view;
                    overlayReady = true;
                    return false;
                }
            }
            if (view.isAttachedToWindow()) {
                overlay = view;
                overlayReady = true;
                return false;
            }
            Log.i(TAG, "Overlay window removed.");
        }
        overlayManager = null;
        return true;
    }

    private int wirelessEnabled() {
        try { return Settings.Global.getInt(getContentResolver(), WIFI_DEBUG, -1); }
        catch (RuntimeException unavailable) { return -1; }
    }

    private void watchWireless() {
        wirelessObserver = new android.database.ContentObserver(main) {
            @Override public void onChange(boolean selfChange) {
                if (!cancelled && !completed.get() && wirelessEnabled() == 0) {
                    transportInvalidated = true;
                    if (overlay != null) overlay.setText("WADB · Waiting for Wireless debugging");
                    report("Wireless debugging disabled; invalidating active helper.");
                }
            }
        };
        try {
            getContentResolver().registerContentObserver(Settings.Global.getUriFor(WIFI_DEBUG),
                    false, wirelessObserver);
        } catch (RuntimeException unavailable) {
            wirelessObserver = null;
        }
    }

    private static final class Connection {
        final ProbeActivity.Manager manager;
        final int port;
        Connection(ProbeActivity.Manager manager, int port) {
            this.manager = manager;
            this.port = port;
        }
    }

    private Connection connectVerified(int port) throws Exception {
        checkCancelled();
        if (live && wirelessEnabled() == 0) throw new IOException("Wireless debugging disabled");
        transportInvalidated = false;
        // Saved identity only; never pair or generate a new key in the service.
        ProbeActivity.Manager manager = new ProbeActivity.Manager(getApplicationContext(), false);
        boolean success = false;
        try {
            if (!manager.connect("127.0.0.1", port)) throw new IOException("Service connection rejected");
            String uid = shell(manager, "id");
            if (!uid.startsWith("uid=2000(shell)") && !uid.startsWith("uid=0(root)"))
                throw new IOException("Unexpected shell identity");
            checkCancelled();
            if (live && (transportInvalidated || wirelessEnabled() == 0))
                throw new IOException("Wireless debugging changed while connecting");
            success = true;
            report("Service ADB transport verified on port " + port);
            sendPort(port);
            return new Connection(manager, port);
        } finally {
            if (!success) closeTransport(manager);
        }
    }

    private void closeTransport(ProbeActivity.Manager manager) {
        if (manager == null) return;
        // Disconnect on the worker thread, including after cooperative cancellation.
        Thread.interrupted();
        try {
            manager.disconnect();
            Log.i(TAG, "Service ADB transport disconnected.");
        } catch (Exception ignored) { Log.w(TAG, "Service transport cleanup failed"); }
    }

    private void sendPort(int port) {
        if (receiver != null && !completed.get()) {
            Bundle data = new Bundle();
            data.putInt(PORT, port);
            receiver.send(VERIFIED_PORT, data);
        }
    }

    private Connection tryPort(int port) throws InterruptedException {
        if (port <= 0 || port > 65535) return null;
        checkCancelled();
        try { return connectVerified(port); }
        catch (Exception failure) {
            checkCancelled();
            report("Recovery port " + port + " failed: " + ProbeActivity.describeFailure(failure));
            return null;
        }
    }

    private Connection recover(int lastPort, long deadline) throws Exception {
        long delay = 1000;
        int attempts = 0;
        boolean waitingLogged = false;
        while (SystemClock.elapsedRealtime() < deadline) {
            checkCancelled();
            if (wirelessEnabled() == 0) {
                if (!waitingLogged) {
                    report("Recovery paused: waiting for Wireless debugging to be enabled.");
                    waitingLogged = true;
                }
                updateLiveOverlay("WADB · Waiting for Wireless debugging");
                Thread.sleep(Math.min(1000, Math.max(1, deadline - SystemClock.elapsedRealtime())));
                continue;
            }
            waitingLogged = false;
            updateLiveOverlay("WADB · Reconnecting…");
            attempts++;
            report("Recovery attempt " + attempts + " (saved identity only)");
            int current = LocalAdbDiscovery.readCurrentPort();
            Connection connection = tryPort(current > 0 ? current : lastPort);
            if (connection != null) return connection;
            if (wirelessEnabled() == 0) continue;
            if (SystemClock.elapsedRealtime() >= deadline) break;
            final Connection[] found = new Connection[1];
            try {
                LocalAdbDiscovery.findPort(getApplicationContext(),
                        () -> isCancelled() || wirelessEnabled() == 0
                                || SystemClock.elapsedRealtime() >= deadline,
                        this::report, port -> {
                            if (SystemClock.elapsedRealtime() >= deadline || wirelessEnabled() == 0)
                                return false;
                            found[0] = tryPort(port);
                            return found[0] != null;
                        });
            } catch (IOException unavailable) {
                report("Recovery discovery: " + ProbeActivity.describeFailure(unavailable));
            }
            if (found[0] != null) return found[0];
            checkCancelled();
            long left = deadline - SystemClock.elapsedRealtime();
            if (left > 0) Thread.sleep(Math.min(delay, left));
            delay = Math.min(5000, delay * 2);
        }
        throw new IOException("Recovery window expired; check Wireless debugging and saved authorization");
    }

    private String runHelper(Connection connection, long deadline, Consumer<String> helperReport) throws Exception {
        ProbeActivity.Manager manager = connection.manager;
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
        return PersistentHelperProbe.test(manager, apk, pid, ticks,
                () -> isCancelled() || (live && transportInvalidated),
                helperReport, true, live ? this::onLiveDisplay : null,
                live ? Math.max(1, deadline - SystemClock.elapsedRealtime()) : durationMs,
                live ? new LiveTelemetry(getApplicationContext()) : null);
    }

    private void execute(int port, int startId) {
        if (offline) {
            executeOffline(port);
            return;
        }
        Connection connection = null;
        String result;
        int recoveries = 0;
        long sessionStart = SystemClock.elapsedRealtime();
        long deadline = sessionStart + durationMs;
        long outageStart = -1;
        try {
            while (true) {
                checkCancelled();
                try {
                    if (outageStart < 0) connection = connectVerified(port);
                    else {
                        connection = recover(port, Math.min(deadline, outageStart + RECOVERY_LIMIT_MS));
                        port = connection.port;
                        recoveries++;
                        report("Transport restored on port " + port + " after "
                                + (SystemClock.elapsedRealtime() - outageStart)
                                + " ms; starting fresh helper and measurement history.");
                    }
                    port = connection.port;
                    long remaining = live ? deadline - SystemClock.elapsedRealtime() : durationMs;
                    if (live && remaining <= 0) {
                        result = "Live test wall-clock deadline reached during recovery.";
                        break;
                    }
                    // Recovery budget resets only once the new helper actually
                    // begins reporting its live sampling loop.
                    final boolean[] sampling = {false};
                    try {
                        result = runHelper(connection, deadline, message -> {
                            if (message.startsWith("Live heartbeat: ")) {
                                sampling[0] = true;
                                message += "; overlay=" + (hidden ? "hidden" : "visible");
                            }
                            report(message);
                        });
                    } catch (Exception failure) {
                        // A heartbeat confirms that the restarted helper sampled
                        // successfully, so a subsequent failure is a new outage.
                        if (sampling[0]) outageStart = -1;
                        throw failure;
                    }
                    break;
                } catch (Exception failure) {
                    checkCancelled();
                    if (!live) throw failure;
                    if (outageStart < 0) outageStart = SystemClock.elapsedRealtime();
                    if (SystemClock.elapsedRealtime() >= Math.min(deadline, outageStart + RECOVERY_LIMIT_MS))
                        throw failure;
                    updateLiveOverlay("WADB · Connection lost");
                    if (receiver != null && !completed.get()) receiver.send(RECOVERING, new Bundle());
                    report("Transport/helper interrupted: " + ProbeActivity.describeFailure(failure)
                            + "; clearing stale readings and restarting.");
                } finally {
                    if (connection != null) closeTransport(connection.manager);
                    connection = null;
                }
                Thread.sleep(1000);
            }
        } catch (Exception failure) {
            result = isCancelled() ? "FPS test cancelled." : "FPS test FAILED: " + ProbeActivity.describeFailure(failure);
        } finally {
            if (connection != null) closeTransport(connection.manager);
        }
        finish(result + (live ? "\nTransport recoveries: " + recoveries
                + "\nSession wall time: " + (SystemClock.elapsedRealtime() - sessionStart) + " ms"
                + "\nSampling summary covers the final uninterrupted helper run." : ""));
        Log.i(TAG, "FPS worker exiting; transport cleanup attempted.");
        stopSelf();
    }

    private void executeOffline(int port) {
        if (retainedSession != null) {
            String result;
            try {
                result = retainedSession.monitor(this, this::isCancelled, this::report,
                        this::onLiveDisplay, durationMs);
            } catch (Exception failure) {
                result = !retainedSession.alive() ? "Retained monitoring stopped: helper lost. Enable debugging if needed and Auto connect using saved pairing."
                        : retainedSession.revoked() ? "Retained monitoring stopped: USB debugging disabled."
                        : "Retained monitoring FAILED: " + ProbeActivity.describeFailure(failure);
            }
            final String output = result;
            main.post(() -> {
                removeTestOverlay();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
                finish(output);
            });
            return;
        }
        Connection connection = null;
        String result;
        java.util.concurrent.atomic.AtomicBoolean closed = new java.util.concurrent.atomic.AtomicBoolean();
        try {
            connection = connectVerified(port);
            final ProbeActivity.Manager manager = connection.manager;
            result = OfflineHelperProbe.run(this, command -> shell(manager, command),
                    () -> {
                        if (closed.compareAndSet(false, true)) closeTransport(manager);
                        offlineSampling = true;
                        main.post(() -> { if (!cancelled && !completed.get()) refreshNotice(); });
                    },
                    this::isCancelled, this::report, this::onLiveDisplay, durationMs);
        } catch (Exception failure) {
            result = isCancelled() ? "Offline FPS test cancelled."
                    : "Offline FPS test FAILED: " + ProbeActivity.describeFailure(failure);
        } finally {
            if (connection != null && closed.compareAndSet(false, true)) closeTransport(connection.manager);
        }
        if (hidden) result += "\n" + hiddenStats.end(SystemClock.elapsedRealtime());
        finish(result);
        stopSelf();
    }

    private void onLiveDisplay(String text) {
        // Count callbacks from the actual helper loop, not from recovery UI.
        // No main-thread render work while the window is absent.
        if (hidden) {
            hiddenStats.tick(SystemClock.elapsedRealtime());
            return;
        }
        updateLiveOverlay(text);
    }

    private void updateLiveOverlay(String text) {
        if (hidden) return;
        main.post(() -> {
            if (!hidden && !cancelled && !completed.get() && overlay != null && overlay.isAttachedToWindow()) {
                String shown = transportInvalidated && text.contains(" FPS")
                        ? "WADB · Connection lost" : text;
                if (!shown.contentEquals(overlay.getText())) overlay.setText(shown);
            }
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
        if (wirelessObserver != null) {
            try { getContentResolver().unregisterContentObserver(wirelessObserver); }
            catch (RuntimeException ignored) {}
            wirelessObserver = null;
        }
        main.removeCallbacksAndMessages(null);
        if (hidden) Log.i(TAG, hiddenStats.end(SystemClock.elapsedRealtime()));
        Log.i(TAG, "FPS service destroying; removing overlay and interrupting worker.");
        removeTestOverlay();
        if (worker != null) worker.interrupt();
        finish("FPS service stopped before completion.");
        stopForeground(STOP_FOREGROUND_REMOVE);
        Log.i(TAG, "FPS foreground notification removed.");
        super.onDestroy();
    }
}
