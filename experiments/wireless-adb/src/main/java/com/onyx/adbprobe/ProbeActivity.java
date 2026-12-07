package com.onyx.adbprobe;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.database.ContentObserver;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbStream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** WADB2.3.1: foreground-only connection lifecycle experiment. */
public final class ProbeActivity extends Activity {
    private static final String HOST = "127.0.0.1";
    private static final String MARKER = "ONYX_WADB_PROBE_END";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Manager manager;
    private EditText pairingPort, pairingCode, connectPort;
    private TextView status, connectionStatus;
    private Button pair, connect, probe, disconnect, autoConnect, cancel, notificationPair, helperProbe, fpsProbe, liveFpsProbe, extendedFpsProbe, offlineProbe, offlineFpsProbe, extendedOfflineProbe, persistentStart, persistentRead, persistentStop, persistentMonitor;
    private static final int NOTIFICATION_PAIR_PERMISSION = 43;
    private static final int PAIR_NETWORK_PERMISSION = 44;
    private String pairingSession;
    private String fpsSession;
    private long liveDurationMs;
    private boolean retainedFpsRun;
    private final Runnable fpsDeadline = () -> {
        if (fpsSession != null) {
            stopFpsService();
            append("FPS service did not report completion within its deadline. Check OnyxWadbFps logcat.");
            refreshButtons();
            scheduleReconcile(0);
        }
    };
    private final Runnable expirePairing = () -> endPairingSession("Notification pairing expired. Start again if needed.");
    private static final String WIFI_DEBUG = "adb_wifi_enabled";
    private static final long HEALTH_INTERVAL_MS = 4000;
    private static final long RETRY_DELAY_MS = 1500;
    private static final int RECOVERY_LIMIT = 2;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable reconcileTask = this::reconcile;
    private ContentObserver wirelessObserver, usbObserver;
    // UI-thread-owned lifecycle; only the worker touches Manager.
    private boolean foreground, desiredConnection;
    private int recoveryRemaining = RECOVERY_LIMIT;
    private int previousWireless = -1;
    private Phase phase = Phase.DISCONNECTED;
    private volatile Operation operation;
    private AlertDialog usbConsentDialog;
    private boolean offlineFpsRequested;
    private long offlineDurationMs = 90000L;
    private volatile OfflineHelperProbe.Session persistentHelper;

    private enum Phase { DISCONNECTED, PAIRING, DISCOVERING, CONNECTING, CONNECTED, WAITING, RECOVERING, CANCELLING, FAILED }
    private enum Kind { PAIR, CONNECT, RECOVER, PROBE, USB_ENABLE, OFFLINE, OFFLINE_FPS_PREP, PERSISTENT_START, PERSISTENT_READ, PERSISTENT_STOP, HEALTH, DISCONNECT, DROP }

    private static final class Operation {
        final Kind kind;
        volatile boolean cancelled;
        private Thread runner;
        Operation(Kind kind) { this.kind = kind; }
        synchronized void attach() { runner = Thread.currentThread(); if (cancelled) runner.interrupt(); }
        synchronized void detach() { runner = null; }
        synchronized void cancel() { cancelled = true; if (runner != null) runner.interrupt(); }
    }
    private static final int LOCAL_NETWORK_REQUEST = 42;
    private static final String LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK";
    private volatile boolean destroyed;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        layout.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(layout);
        setContentView(scroll);
        TextView explanation = new TextView(this);
        explanation.setText("WADB5.3.3 — localhost only. Pair once, then use Auto connect to discover the current connection port. If discovery fails, enter the port manually. Pair again only if Android has forgotten the saved identity.");
        layout.addView(explanation);
        connectionStatus = new TextView(this);
        connectionStatus.setTextSize(18);
        layout.addView(connectionStatus);
        Button settings = button(layout, "Open Developer options");
        settings.setOnClickListener(v -> {
            try { startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)); }
            catch (Exception e) { append("Open Developer options manually."); }
        });
        pairingPort = field(layout, "Pairing port", InputType.TYPE_CLASS_NUMBER);
        pairingCode = field(layout, "Six-digit pairing code", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        pairingCode.setSaveEnabled(false);
        connectPort = field(layout, "Connection port (not pairing port)", InputType.TYPE_CLASS_NUMBER);
        int lastPort = getPreferences(MODE_PRIVATE).getInt("last_port", -1);
        if (lastPort > 0) connectPort.setText(Integer.toString(lastPort));
        pair = button(layout, "Pair manually");
        notificationPair = button(layout, "Start notification pairing");
        autoConnect = button(layout, "Auto connect (discover local port)");
        connect = button(layout, "Connect manually");
        probe = button(layout, "Run read-only telemetry probe");
        helperProbe = button(layout, "Test persistent ONYX helper");
        fpsProbe = button(layout, "Test FPS helper with overlay (switch to game in 5 sec)");
        liveFpsProbe = button(layout, "Start live telemetry (3 minutes)");
        extendedFpsProbe = button(layout, "Start live telemetry (10 minutes)");
        offlineProbe = button(layout, "Test offline telemetry (90 seconds)");
        offlineFpsProbe = button(layout, "Test offline FPS (90 seconds)");
        extendedOfflineProbe = button(layout, "Test offline FPS (10 minutes)");
        persistentStart = button(layout, "Start persistent offline helper");
        persistentRead = button(layout, "Read persistent telemetry");
        persistentMonitor = button(layout, "Start retained FPS monitoring (up to 10 minutes)");
        persistentStop = button(layout, "Stop persistent offline helper");
        disconnect = button(layout, "Disconnect");
        cancel = button(layout, "Cancel current operation");
        status = new TextView(this);
        status.setTextIsSelectable(true);
        layout.addView(status);
        pair.setOnClickListener(v -> {
            String code = pairingCode.getText().toString().trim();
            int port = parsePort(pairingPort);
            if (port < 1 || !code.matches("[0-9]{6}")) { append("Enter a valid pairing port and six-digit code."); return; }
            pairingCode.setText("");
            stopRecovery();
            run(Kind.PAIR, "Pair", () -> {
                resetConnection();
                if (!manager().pair(HOST, port, code)) throw new IOException("Pairing rejected.");
                return "Paired. Tap Auto connect or enter the separate connection port.";
            });
        });
        notificationPair.setOnClickListener(v -> startNotificationPairing());
        autoConnect.setOnClickListener(v -> startAutoConnect(false));
        connect.setOnClickListener(v -> {
            int port = parsePort(connectPort);
            if (port < 1) { append("Enter the current connection port."); return; }
            stopRecovery();
            run(Kind.CONNECT, "Manual connect", () -> connectTo(port));
        });
        probe.setOnClickListener(v -> run(Kind.PROBE, "Probe", this::probe));
        helperProbe.setOnClickListener(v -> run(Kind.PROBE, "Persistent helper test", () -> testHelper(false)));
        offlineProbe.setOnClickListener(v -> requestOfflineProbe(false, 90000L));
        offlineFpsProbe.setOnClickListener(v -> requestOfflineProbe(true, 90000L));
        extendedOfflineProbe.setOnClickListener(v -> requestOfflineProbe(true, 600000L));
        persistentStart.setOnClickListener(v -> requestOfflineProbe(false, 0L));
        persistentRead.setOnClickListener(v -> run(Kind.PERSISTENT_READ, "Read retained Binder helper", () -> {
            OfflineHelperProbe.Session session = persistentHelper;
            if (session == null) throw new IOException("Start persistent helper first.");
            try { session.read(this, this::report); return "Read complete. No sampling scheduled."; }
            catch (Exception failure) { session.observeFailure(failure); throw failure; }
        }));
        persistentMonitor.setOnClickListener(v -> startFpsTest(true, 600000L, true, true));
        persistentStop.setOnClickListener(v -> run(Kind.PERSISTENT_STOP, "Stop retained helper", () -> {
            stopPersistent();
            return "Persistent helper stopped. USB debugging setting unchanged.";
        }));
        fpsProbe.setOnClickListener(v -> startFpsTest(false, 180000));
        liveFpsProbe.setOnClickListener(v -> startFpsTest(true, 180000));
        extendedFpsProbe.setOnClickListener(v -> startFpsTest(true, 600000));
        disconnect.setOnClickListener(v -> {
            stopRecovery();
            run(Kind.DISCONNECT, "Disconnect", () -> {
                resetConnection();
                return "Disconnected. Pairing remains in Android settings.";
            });
        });
        cancel.setOnClickListener(v -> {
            if (pairingSession != null) endPairingSession("Notification pairing cancelled.");
            else if (fpsSession != null) {
                if (retainedFpsRun) {
                    startService(new Intent(this, RetainedFpsProbeService.class)
                            .setAction(FpsProbeService.ACTION_CANCEL).putExtra(FpsProbeService.SESSION, fpsSession));
                    append("Stop requested; waiting for monitoring cleanup.");
                    return;
                }
                stopFpsService();
                if (!desiredConnection) setPhase(Phase.DISCONNECTED);
                append("FPS service cancellation requested.");
                refreshButtons();
                scheduleReconcile(0);
            } else cancelOperation();
        });
        setPhase(Phase.DISCONNECTED);
        previousWireless = wirelessEnabled();
        wirelessObserver = new ContentObserver(ui) {
            @Override public void onChange(boolean selfChange) {
                observeWireless();
                if (foreground) scheduleReconcile(0);
            }
        };
        try {
            getContentResolver().registerContentObserver(Settings.Global.getUriFor(WIFI_DEBUG), false, wirelessObserver);
        } catch (RuntimeException unavailable) {
            wirelessObserver = null;
        }
        usbObserver = new ContentObserver(ui) {
            @Override public void onChange(boolean selfChange) { reconcilePersistentHelper(); }
        };
        try {
            getContentResolver().registerContentObserver(
                    Settings.Global.getUriFor(Settings.Global.ADB_ENABLED), false, usbObserver);
        } catch (RuntimeException unavailable) {
            usbObserver = null;
            append("USB debugging observer unavailable; check on resume and before use.");
        }
    }

    private int usbDebuggingEnabled() {
        try { return Settings.Global.getInt(getContentResolver(), Settings.Global.ADB_ENABLED, -1); }
        catch (RuntimeException unavailable) { return -1; }
    }

    private void requestOfflineProbe(boolean fps, long durationMs) {
        if (destroyed || !foreground || operation != null || phase != Phase.CONNECTED
                || usbConsentDialog != null) return;
        if (fps && !Settings.canDrawOverlays(this)) {
            append("Allow display over other apps, then retry offline FPS.");
            try { startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + getPackageName()))); }
            catch (RuntimeException unavailable) { append("Grant overlay permission manually."); }
            return;
        }
        if (fps && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 45);
            return;
        }
        offlineFpsRequested = fps;
        offlineDurationMs = durationMs;
        if (usbDebuggingEnabled() == 1) {
            append("USB debugging is already enabled. No setting change needed.");
            startOfflineProbe();
            return;
        }
        ui.removeCallbacks(reconcileTask);
        usbConsentDialog = new AlertDialog.Builder(this)
                .setTitle("Enable offline monitoring?")
                .setMessage("USB debugging must remain enabled for offline monitoring. No cable or computer is required.\n\n"
                        + "With your permission, ONYX will attempt to enable the actual USB debugging setting in Developer options. "
                        + "It will remain enabled after the test until you turn it off. USB debugging allows authorized computers to access ADB; only authorize computers you trust. "
                        + "ONYX will not automatically turn it back on if you disable it.")
                .setNegativeButton("Not now", (dialog, which) ->
                        append("Offline test not started. USB debugging was not changed."))
                .setNeutralButton("Developer options", (dialog, which) -> openUsbSettings())
                .setPositiveButton("Enable", (dialog, which) -> enableUsbForOfflineProbe())
                .create();
        usbConsentDialog.setOnDismissListener(dialog -> {
            usbConsentDialog = null;
            if (!destroyed && operation == null) scheduleReconcile(0);
        });
        usbConsentDialog.show();
    }

    private void enableUsbForOfflineProbe() {
        if (destroyed || !foreground || operation != null || phase != Phase.CONNECTED) return;
        run(Kind.USB_ENABLE, "User-approved USB debugging activation", () -> {
            if (manager == null || !manager.isConnected()) throw new IOException("Connect first.");
            checkCancelled();
            String before = shell("settings get global adb_enabled").trim();
            if (!"1".equals(before)) {
                checkCancelled();
                // Exactly one explicit, user-approved write; no automatic retry.
                shell("settings put global adb_enabled 1");
            }
            checkCancelled();
            String after = shell("settings get global adb_enabled").trim();
            if (!"1".equals(after)) throw new IOException("Android did not confirm USB debugging enabled");
            android.util.Log.i("OnyxWadbOffline", "USB debugging setting verified enabled; explicit consent");
            return "USB debugging enabled and verified.";
        });
    }

    // No polling: invoked by the setting observer and normal lifecycle transitions.
    private void reconcilePersistentHelper() {
        if (destroyed) return;
        OfflineHelperProbe.Session session = persistentHelper;
        if (session == null) return;
        if (!session.alive()) {
            session.observeFailure(null);
            return;
        }
        if (usbDebuggingEnabled() == 0) {
            if (!session.revoked()) append("USB debugging disabled; stopping offline monitoring/helper. No automatic re-enable.");
            session.revoke();
            refreshButtons();
        }
        if (session.revoked() && operation == null && fpsSession == null && pairingSession == null
                && session.claimRevocationCleanup()) {
            run(Kind.PERSISTENT_STOP, "USB debugging disabled: release helper", () -> {
                stopPersistent();
                return "Revoked helper stopped. Enable debugging manually to start again.";
            });
        }
    }

    private void openUsbSettings() {
        if (destroyed) return;
        append("Enable USB debugging manually, keep Wireless debugging enabled, then return and tap Test offline telemetry again. Auto connect if needed.");
        try { startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)); }
        catch (RuntimeException unavailable) { append("Open Developer options manually."); }
    }

    private void startOfflineProbe() {
        if (destroyed || !foreground || operation != null || phase != Phase.CONNECTED) return;
        stopRecovery();
        if (offlineDurationMs == 0L) {
            run(Kind.PERSISTENT_START, "Start persistent offline helper", () -> {
                if (persistentHelper != null) throw new IOException("Stop existing helper first.");
                try {
                    OfflineHelperProbe.Session session = OfflineHelperProbe.startPersistent(this, this::shell,
                            this::resetConnection, this::cancelled, this::report);
                    persistentHelper = session;
                    session.onDeath(() -> ui.post(() -> {
                        if (destroyed || persistentHelper != session) return;
                        persistentHelper = null;
                        if (session.stopping()) {
                            append("Helper shutdown confirmed pid=" + session.pid);
                        } else {
                            append("Persistent helper lost pid=" + session.pid
                                    + "; " + (usbDebuggingEnabled() == 0 ? "USB debugging disabled. " : "")
                                    + "Enable debugging if needed and Auto connect using saved pairing.");
                            android.util.Log.i("OnyxWadbOffline", "Unexpected helper loss cleared pid=" + session.pid);
                        }
                        // If monitoring was active, its worker will stop via the death flag.
                        // Keep the operation/session gate until its existing cleanup completes.
                        setPhase(Phase.DISCONNECTED);
                    }));
                    return "Ready. Turn Wi-Fi off, then use Read persistent telemetry. Stop when finished.";
                } finally { resetConnection(); }
            });
            return;
        }
        if (offlineFpsRequested) {
            run(Kind.OFFLINE_FPS_PREP, "Closing activity ADB connection", () -> {
                resetConnection();
                return "Activity transport closed.";
            });
            return;
        }
        run(Kind.OFFLINE, "Offline helper test", () -> {
            if (manager == null || !manager.isConnected()) throw new IOException("Connect first.");
            try {
                return OfflineHelperProbe.run(this, this::shell, this::resetConnection,
                        this::cancelled, this::report);
            } finally { resetConnection(); }
        });
    }

    private void startNotificationPairing() {
        if (destroyed || operation != null || pairingSession != null) return;
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, NOTIFICATION_PAIR_PERMISSION);
            return;
        }
        if (Build.VERSION.SDK_INT >= 37 && checkSelfPermission(LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {LOCAL_NETWORK}, PAIR_NETWORK_PERMISSION);
            return;
        }
        NotificationManager notifications = getSystemService(NotificationManager.class);
        if (notifications == null || !notifications.areNotificationsEnabled()) {
            append("Notifications disabled. Enable them in app settings or use manual pairing.");
            return;
        }
        phaseBeforePairing = phase;
        stopRecovery();
        pairingSession = java.util.UUID.randomUUID().toString();
        setPhase(Phase.PAIRING);
        try {
            PairingNotification.show(this, pairingSession);
        } catch (RuntimeException failure) {
            endPairingSession("Could not display pairing notification. Use manual pairing.");
            return;
        }
        ui.postDelayed(expirePairing, PairingNotification.SESSION_MS);
        append("Open Wireless debugging > Pair device with pairing code. Keep the dialog open, pull down notifications, and enter the six-digit code in ONYX. Do not enter the port.");
        try { startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)); }
        catch (RuntimeException ignored) { append("Open Developer options manually."); }
    }

    private void endPairingSession(String message) {
        if (pairingSession == null) return;
        pairingSession = null;
        ui.removeCallbacks(expirePairing);
        PairingNotification.clear(this);
        if (!destroyed) {
            // Preserve the transport state if the pairing session was cancelled before any I/O.
            setPhase(phaseBeforePairing);
            if (message != null) append(message);
        }
    }

    private Phase phaseBeforePairing = Phase.DISCONNECTED;

    void receivePairingInput(String session, CharSequence input) {
        if (destroyed || pairingSession == null || !pairingSession.equals(session) || operation != null) return;
        String code = input == null ? "" : input.toString().trim();
        if (!code.matches("[0-9]{6}")) {
            endPairingSession("Invalid code. Start notification pairing again; enter exactly six digits.");
            return;
        }
        endPairingSession(null);
        run(Kind.PAIR, "Notification pairing", () -> {
            resetConnection();
            // Only one code submission to a verified local pairing endpoint.
            int port = LocalAdbDiscovery.findPairingPort(getApplicationContext(), this::cancelled, this::report);
            checkCancelled();
            report("Local pairing port discovered: " + port);
            if (!manager().pair(HOST, port, code)) throw new IOException("Pairing rejected.");
            return "Paired from notification. Return to ONYX and tap Auto connect.";
        });
    }

    private void startAutoConnect(boolean recovery) {
        if (operation != null || destroyed) return;
        if (!recovery) stopRecovery();
        if (Build.VERSION.SDK_INT >= 37 && checkSelfPermission(LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED) {
            if (recovery) {
                stopRecovery();
                setPhase(Phase.FAILED);
                append("Local network permission unavailable. Tap Auto connect to grant permission.");
            } else requestPermissions(new String[] {LOCAL_NETWORK}, LOCAL_NETWORK_REQUEST);
            return;
        }
        run(recovery ? Kind.RECOVER : Kind.CONNECT, recovery ? "Automatic recovery" : "Discover local ADB", () -> {
            workerPhase(Phase.DISCOVERING);
            // Prefer the daemon's current port property when readable by this app.
            // Never scan ports or use a remote service address.
            int propertyPort = LocalAdbDiscovery.readCurrentPort();
            if (propertyPort > 0 && !cancelled()) {
                report("Current port property: " + propertyPort);
                try {
                    return connectDiscovered(propertyPort);
                } catch (Exception failure) {
                    if (failure instanceof InterruptedException) throw failure;
                    report("Property port connection failed: " + describeFailure(failure)
                            + "; trying mDNS.");
                }
            } else {
                report("Current port property unavailable; trying mDNS.");
            }
            final String[] connected = new String[1];
            try {
                LocalAdbDiscovery.findPort(getApplicationContext(), this::cancelled, this::report, port -> {
                    if (cancelled()) throw new InterruptedException("Discovery cancelled");
                    report("Trying discovered port: " + port);
                    try {
                        connected[0] = connectDiscovered(port);
                        return true;
                    } catch (Exception failure) {
                        if (failure instanceof InterruptedException) throw (InterruptedException) failure;
                        report("Port " + port + " failed: " + describeFailure(failure));
                        return false;
                    }
                });
            } catch (IOException failure) {
                report("Discovery: " + failure.getMessage());
                throw failure;
            }
            return connected[0];
        });
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (destroyed) return;
        if (requestCode == NOTIFICATION_PAIR_PERMISSION || requestCode == PAIR_NETWORK_PERMISSION) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startNotificationPairing();
            else append("Permission denied. Manual pairing is still available.");
            return;
        }
        if (requestCode != LOCAL_NETWORK_REQUEST) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startAutoConnect(false);
        else append("Local network permission denied. Use manual connection.");
    }

    private void report(String message) {
        runOnUiThread(() -> { if (!destroyed) append(message); });
    }

    private boolean cancelled() {
        Operation current = operation;
        return destroyed || Thread.currentThread().isInterrupted() || (current != null && current.cancelled);
    }

    private void checkCancelled() throws InterruptedException {
        if (cancelled()) throw new InterruptedException("Operation cancelled");
    }

    private void workerPhase(Phase next) {
        Operation current = operation;
        runOnUiThread(() -> {
            if (!destroyed && current != null && operation == current && !current.cancelled) setPhase(next);
        });
    }

    private String connectDiscovered(int port) throws Exception {
        checkCancelled();
        String result = connectTo(port);
        runOnUiThread(() -> {
            if (!destroyed) connectPort.setText(Integer.toString(port));
        });
        return result;
    }

    private String connectTo(int port) throws Exception {
        checkCancelled();
        workerPhase(Phase.CONNECTING);
        resetConnection();
        Manager local = manager();
        try {
            checkCancelled();
            if (!local.connect(HOST, port)) throw new IOException("Connection rejected.");
            // Verify that the transport really executes shell commands before declaring success.
            checkCancelled();
            String identity = shell("id");
            checkCancelled();
            if (!identity.startsWith("uid=2000(shell)") && !identity.startsWith("uid=0(root)"))
                throw new IOException("Unexpected shell identity.");
        } catch (Exception failure) {
            // Clear an interrupt before closing the transport on its owner thread.
            Thread.interrupted();
            resetConnection();
            throw failure;
        }
        checkCancelled();
        getPreferences(MODE_PRIVATE).edit().putInt("last_port", port).apply();
        return "Connected using saved identity on port " + port + ". Shell UID verified.";
    }

    private void resetConnection() {
        Manager old = manager;
        manager = null;
        if (old != null) {
            try { old.disconnect(); }
            catch (IOException | RuntimeException failure) {
                report("Old connection cleanup: " + describeFailure(failure));
            }
        }
    }

    static String describeFailure(Exception failure) {
        // Only used for transport/probe errors, never the pairing code.
        Throwable cause = failure;
        StringBuilder result = new StringBuilder();
        for (int depth = 0; cause != null && depth < 3; depth++, cause = cause.getCause()) {
            if (depth > 0) result.append(" / ");
            result.append(cause.getClass().getSimpleName());
            String message = cause.getMessage();
            if (message != null && !message.isEmpty()) {
                message = message.replace('\n', ' ').replace('\r', ' ');
                result.append(": ").append(message.substring(0, Math.min(160, message.length())));
            }
        }
        return result.toString();
    }

    private EditText field(LinearLayout parent, String hint, int type) {
        EditText edit = new EditText(this);
        edit.setSingleLine(true);
        edit.setHint(hint);
        edit.setInputType(type);
        parent.addView(edit);
        return edit;
    }

    private Button button(LinearLayout parent, String label) {
        Button b = new Button(this);
        b.setText(label);
        parent.addView(b);
        return b;
    }

    private int parsePort(EditText edit) {
        try {
            int p = Integer.parseInt(edit.getText().toString().trim());
            return p >= 1 && p <= 65535 ? p : -1;
        } catch (NumberFormatException e) { return -1; }
    }

    private void append(String value) { status.append(value + "\n"); }

    private void setPhase(Phase next) {
        phase = next;
        String title;
        switch (next) {
            case WAITING: title = "Waiting for Wireless debugging"; break;
            case RECOVERING: title = "Recovering connection"; break;
            default: title = next.name().substring(0, 1) + next.name().substring(1).toLowerCase(java.util.Locale.ROOT);
        }
        connectionStatus.setText("Connection: " + title);
        refreshButtons();
    }

    private void refreshButtons() {
        Operation current = operation;
        boolean free = current == null && pairingSession == null && fpsSession == null;
        OfflineHelperProbe.Session session = persistentHelper;
        boolean retained = session != null;
        boolean idle = free && !retained;
        persistentStart.setEnabled(idle && phase == Phase.CONNECTED);
        persistentRead.setEnabled(free && retained && session.canMonitor());
        persistentMonitor.setEnabled(free && retained && session.canMonitor());
        if (retained) {
            String state = session.revoked() ? "USB debugging disabled"
                    : session.stopping() ? "stopping"
                    : !session.alive() ? "lost"
                    : fpsSession != null ? "monitoring"
                    : session.canMonitor() ? "ready (idle)" : "cleanup required";
            connectionStatus.setText("Offline helper: " + state + " · PID " + session.pid);
        }
        persistentStop.setEnabled(free && retained);
        pair.setEnabled(idle);
        notificationPair.setEnabled(idle);
        connect.setEnabled(idle);
        autoConnect.setEnabled(idle);
        probe.setEnabled(idle && phase == Phase.CONNECTED);
        helperProbe.setEnabled(idle && phase == Phase.CONNECTED);
        offlineProbe.setEnabled(idle && phase == Phase.CONNECTED);
        offlineFpsProbe.setEnabled(idle && phase == Phase.CONNECTED);
        extendedOfflineProbe.setEnabled(idle && phase == Phase.CONNECTED);
        fpsProbe.setEnabled(idle && phase == Phase.CONNECTED);
        liveFpsProbe.setEnabled(idle && phase == Phase.CONNECTED);
        extendedFpsProbe.setEnabled(idle && phase == Phase.CONNECTED);
        disconnect.setEnabled(idle && (desiredConnection || phase == Phase.CONNECTED));
        cancel.setEnabled(fpsSession != null || pairingSession != null || (current != null && !current.cancelled
                && current.kind != Kind.DISCONNECT && current.kind != Kind.DROP && current.kind != Kind.HEALTH));
    }

    private int wirelessEnabled() {
        try { return Settings.Global.getInt(getContentResolver(), WIFI_DEBUG, -1); }
        catch (RuntimeException ignored) { return -1; }
    }

    private void observeWireless() {
        int value = wirelessEnabled();
        if (previousWireless == 0 && value == 1) recoveryRemaining = RECOVERY_LIMIT;
        previousWireless = value;
    }

    private void stopRecovery() {
        desiredConnection = false;
        ui.removeCallbacks(reconcileTask);
    }

    private void scheduleReconcile(long delayMs) {
        ui.removeCallbacks(reconcileTask);
        if (!destroyed && foreground && desiredConnection) ui.postDelayed(reconcileTask, delayMs);
    }

    private void reconcile() {
        if (destroyed || !foreground || !desiredConnection || operation != null || fpsSession != null
                || usbConsentDialog != null) return;
        observeWireless();
        if (previousWireless == 0) {
            if (phase == Phase.CONNECTED) {
                run(Kind.DROP, "Wireless debugging disabled", () -> {
                    resetConnection();
                    return "Transport closed. Waiting for Wireless debugging to be enabled.";
                });
            } else {
                setPhase(Phase.WAITING);
                // No network work while disabled. The observer or onResume restarts recovery.
            }
            return;
        }
        if (phase == Phase.CONNECTED) {
            // Local transport-state check only; no repeated shell command.
            run(Kind.HEALTH, "Connection check", () -> {
                if (manager == null || !manager.isConnected()) throw new IOException("ADB transport closed");
                return "";
            });
            return;
        }
        if (recoveryRemaining <= 0) {
            setPhase(Phase.FAILED);
            return;
        }
        recoveryRemaining--;
        setPhase(Phase.RECOVERING);
        append("Automatic recovery attempt " + (RECOVERY_LIMIT - recoveryRemaining) + "/" + RECOVERY_LIMIT);
        startAutoConnect(true);
    }

    private void cancelOperation() {
        Operation current = operation;
        if (current == null || current.kind == Kind.HEALTH || current.kind == Kind.DROP
                || current.kind == Kind.DISCONNECT) return;
        stopRecovery();
        current.cancel();
        setPhase(Phase.CANCELLING);
        append("Cancellation requested; waiting for worker cleanup.");
    }

    private interface Job { String call() throws Exception; }

    private void run(Kind kind, String label, Job job) {
        if (destroyed || operation != null || pairingSession != null || fpsSession != null) return;
        ui.removeCallbacks(reconcileTask);
        Operation current = new Operation(kind);
        operation = current;
        switch (kind) {
            case PAIR: setPhase(Phase.PAIRING); break;
            case CONNECT: setPhase(Phase.CONNECTING); break;
            case RECOVER: setPhase(Phase.RECOVERING); break;
            case DISCONNECT: case DROP: setPhase(Phase.DISCONNECTED); break;
            default: refreshButtons();
        }
        if (kind != Kind.HEALTH) append(label + "...");
        worker.execute(() -> {
            long start = SystemClock.elapsedRealtime();
            String result = "";
            Exception error = null;
            current.attach();
            try {
                checkCancelled();
                result = job.call();
                checkCancelled();
            } catch (Exception e) {
                error = e;
                if (kind == Kind.PROBE || kind == Kind.HEALTH || kind == Kind.CONNECT || kind == Kind.RECOVER) {
                    Thread.interrupted();
                    resetConnection();
                }
            } finally {
                current.detach();
                Thread.interrupted();
            }
            final String output = result;
            final Exception failure = error;
            final long elapsed = SystemClock.elapsedRealtime() - start;
            runOnUiThread(() -> finish(current, label, output, failure, elapsed));
        });
    }

    private void finish(Operation current, String label, String result, Exception failure, long elapsed) {
        if (destroyed || operation != current) return;
        operation = null;
        Kind kind = current.kind;
        if (current.cancelled) {
            // A late cancel may arrive after the worker produced a successful result.
            // Always close the transport before re-enabling the controls.
            run(Kind.DISCONNECT, "Cancel cleanup", () -> {
                resetConnection();
                if (kind == Kind.PERSISTENT_START) stopPersistent();
                return "Cancelled. Pairing identity retained.";
            });
            return;
        }
        if (kind == Kind.PERSISTENT_START || kind == Kind.PERSISTENT_READ || kind == Kind.PERSISTENT_STOP) {
            append(failure == null ? result : "FAILED (" + describeFailure(failure) + ")");
            setPhase(Phase.DISCONNECTED);
            if (kind != Kind.PERSISTENT_STOP) reconcilePersistentHelper();
            return;
        }
        if (kind == Kind.OFFLINE_FPS_PREP) {
            if (failure == null && foreground) {
                append(result);
                startFpsTest(true, offlineDurationMs, true);
                if (fpsSession == null) setPhase(Phase.DISCONNECTED);
            } else {
                append("Offline FPS startup cancelled or failed; Auto connect to retry.");
                setPhase(Phase.DISCONNECTED);
            }
            return;
        }
        if (kind == Kind.USB_ENABLE) {
            if (failure == null) {
                append(result + "\nUSB debugging will remain enabled until you disable it.");
                setPhase(Phase.CONNECTED);
                if (foreground) startOfflineProbe();
                else append("Return to the probe and tap Test offline telemetry.");
            } else {
                append("USB debugging activation could not be verified: " + describeFailure(failure)
                        + "\nCheck the actual setting in Developer options. No automatic retry.");
                setPhase(Phase.CONNECTED);
                if (foreground) {
                    new AlertDialog.Builder(this)
                            .setTitle("Enable USB debugging manually")
                            .setMessage("Android did not confirm the requested change. Open Developer options to check USB debugging, then return to the probe.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Open settings", (dialog, which) -> openUsbSettings())
                            .show();
                }
                scheduleReconcile(0);
            }
            return;
        }
        if (failure == null) {
            if (kind != Kind.HEALTH) append(result + "\nElapsed: " + elapsed + " ms");
            switch (kind) {
                case CONNECT: case RECOVER:
                    desiredConnection = true;
                    recoveryRemaining = RECOVERY_LIMIT;
                    setPhase(Phase.CONNECTED);
                    break;
                case PROBE: case HEALTH: setPhase(Phase.CONNECTED); break;
                case DROP: setPhase(Phase.WAITING); break;
                default: setPhase(Phase.DISCONNECTED);
            }
        } else {
            String detail = kind == Kind.PAIR ? failure.getClass().getSimpleName() : describeFailure(failure);
            append("FAILED (" + detail + "). " + (kind == Kind.OFFLINE
                    ? "Check OnyxWadbOffline logs." : "Check Wireless debugging and authorization.")
                    + "\nElapsed: " + elapsed + " ms");
            if (kind == Kind.CONNECT || kind == Kind.PAIR || kind == Kind.DISCONNECT) stopRecovery();
            if (desiredConnection && wirelessEnabled() == 0) setPhase(Phase.WAITING);
            else setPhase(Phase.FAILED);
        }
        if (desiredConnection) {
            observeWireless();
            long delay = phase == Phase.CONNECTED ? HEALTH_INTERVAL_MS : RETRY_DELAY_MS;
            // A disabled setting is handled immediately; recovery pauses until it is enabled.
            if (previousWireless == 0 && phase == Phase.CONNECTED) delay = 0;
            scheduleReconcile(delay);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        foreground = true;
        observeWireless();
        reconcilePersistentHelper();
        refreshButtons();
        scheduleReconcile(0);
    }

    @Override protected void onPause() {
        foreground = false;
        ui.removeCallbacks(reconcileTask);
        super.onPause();
    }

    private Manager manager() throws Exception {
        if (manager == null) manager = new Manager(getApplicationContext());
        return manager;
    }

    private void startFpsTest(boolean live, long durationMs) {
        startFpsTest(live, durationMs, false);
    }

    private void startFpsTest(boolean live, long durationMs, boolean offline) {
        startFpsTest(live, durationMs, offline, false);
    }

    private void startFpsTest(boolean live, long durationMs, boolean offline, boolean retained) {
        if (destroyed || operation != null || pairingSession != null || fpsSession != null
                || !foreground || (retained ? persistentHelper == null || !persistentHelper.canMonitor()
                        : phase != Phase.CONNECTED)) return;
        if (!Settings.canDrawOverlays(this)) {
            append("WADB3.4.3 needs a visible test overlay. Allow display over other apps, return here and tap Test FPS helper again.");
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:" + getPackageName())));
            } catch (RuntimeException failure) {
                append("Open Android Settings and grant overlay permission manually.");
            }
            return;
        }
        if (live && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
            append("Allow notifications to test Hide overlay, Show overlay and Stop test. Then start the live test again.");
            requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 45);
            return;
        }
        int port = getPreferences(MODE_PRIVATE).getInt("last_port", -1);
        if (!retained && (port <= 0 || port > 65535)) {
            append("No verified connection port. Auto connect first.");
            return;
        }
        String session = java.util.UUID.randomUUID().toString();
        fpsSession = session;
        retainedFpsRun = retained;
        liveDurationMs = durationMs;
        ui.removeCallbacks(reconcileTask);
        refreshButtons();
        append(offline ? "Starting " + durationMs / 1000 + "-second offline Binder FPS test..." : live ? "Starting " + durationMs / 60000 + "-minute live telemetry test..." : "Starting service-owned FPS test...");
        android.os.ResultReceiver receiver = new android.os.ResultReceiver(ui) {
            private boolean recovered;
            @Override protected void onReceiveResult(int resultCode, Bundle data) {
                if (destroyed || !session.equals(fpsSession)) return;
                if (resultCode == FpsProbeService.RECOVERING) {
                    recovered = true;
                    connectionStatus.setText("Connection: live test recovering");
                    return;
                }
                if (resultCode == FpsProbeService.VERIFIED_PORT && data != null) {
                    int verified = data.getInt(FpsProbeService.PORT, -1);
                    if (verified > 0 && verified <= 65535) {
                        getPreferences(MODE_PRIVATE).edit().putInt("last_port", verified).apply();
                        connectPort.setText(Integer.toString(verified));
                        if (recovered) connectionStatus.setText("Connection: live test reconnected");
                    }
                    return;
                }
                String message = data == null ? "" : data.getString(FpsProbeService.MESSAGE, "");
                append(message);
                if (resultCode == FpsProbeService.DONE) {
                    fpsSession = null;
                    retainedFpsRun = false;
                    ui.removeCallbacks(fpsDeadline);
                    if (offline) setPhase(Phase.DISCONNECTED);
                    else if (recovered) {
                        recoveryRemaining = RECOVERY_LIMIT;
                        setPhase(Phase.FAILED);
                    }
                    refreshButtons();
                    if (retained) reconcilePersistentHelper();
                    scheduleReconcile(0);
                }
            }
        };
        try {
            if (retained) RetainedFpsProbeService.offer(session, persistentHelper);
            startForegroundService(new Intent(this, retained ? RetainedFpsProbeService.class : FpsProbeService.class)
                    .putExtra(FpsProbeService.SESSION, session)
                    .putExtra(FpsProbeService.PORT, port)
                    .putExtra(FpsProbeService.LIVE, live)
                    .putExtra(FpsProbeService.OFFLINE, offline)
                    .putExtra(FpsProbeService.DURATION, durationMs)
                    .putExtra(FpsProbeService.RECEIVER, receiver));
            ui.postDelayed(fpsDeadline, live ? liveDurationMs + 60000 : 90000);
        } catch (RuntimeException failure) {
            stopFpsService();
            append("Could not start FPS service: " + describeFailure(failure));
            refreshButtons();
            scheduleReconcile(0);
        }
    }

    private void stopFpsService() {
        if (fpsSession == null) return;
        String session = fpsSession;
        fpsSession = null;
        ui.removeCallbacks(fpsDeadline);
        RetainedFpsProbeService.clear(session);
        stopService(new Intent(this, retainedFpsRun ? RetainedFpsProbeService.class : FpsProbeService.class));
        retainedFpsRun = false;
    }

    private String testHelper(boolean fps) throws Exception {
        if (manager == null || !manager.isConnected()) throw new IOException("Connect first.");
        // Use the installed production APK as read-only classpath. No change to its data.
        String packagePaths = shell("pm path com.onyx.perfmonitor");
        String apk = null;
        for (String line : packagePaths.split("\\r?\\n")) {
            if (line.startsWith("package:") && line.endsWith("/base.apk")) {
                apk = line.substring("package:".length()).trim();
                break;
            }
        }
        if (apk == null || !apk.matches("/data/app/[A-Za-z0-9_./+=~-]+/base\\.apk"))
            return "Helper unavailable: install a recent ONYX APK with RootMetricsHelper first.";
        int pid = android.os.Process.myPid();
        long ownerStart = PersistentHelperProbe.ownerStart(pid);
        // Shell must be able to read the app PID, or the existing owner watchdog cannot work.
        String owner = shell("cat /proc/" + pid + "/stat");
        if (PersistentHelperProbe.parseStart(owner, pid) != ownerStart)
            return "Helper unavailable: shell cannot verify the probe owner PID/start time.";
        checkCancelled();
        try {
            return PersistentHelperProbe.test(manager, apk, pid, ownerStart, this::cancelled, this::report, fps);
        } catch (InterruptedException interrupted) {
            throw interrupted;
        } catch (Exception failure) {
            // A helper-specific failure is not proof of ADB transport loss.
            if (!manager.isConnected()) throw failure;
            return "Helper test FAILED: " + describeFailure(failure)
                    + ". Base ADB connection remains available.";
        }
    }

    private String probe() throws Exception {
        if (manager == null || !manager.isConnected()) throw new IOException("Connect first.");
        StringBuilder output = new StringBuilder();
        // Fixed commands only; no arbitrary shell input, write operations, or remote endpoints.
        String[] commands = {"id", "getprop ro.build.version.sdk", "head -n 4 /proc/stat",
                "dumpsys SurfaceFlinger --list | head -n 12",
                "dumpsys activity activities | grep -m 3 -E 'mResumedActivity|topResumedActivity|ResumedActivity'"};
        for (String command : commands) {
            checkCancelled();
            long start = SystemClock.elapsedRealtime();
            output.append(command).append("\n").append(shell(command)).append("\n")
                  .append("Time: ").append(SystemClock.elapsedRealtime() - start).append(" ms\n\n");
        }
        return output.toString();
    }

    private String shell(String command) throws Exception {
        // End marker avoids depending on the library's closed-stream EOF semantics.
        String destination = "shell:" + command + "; printf '\\n" + MARKER + "\\n'";
        try (AdbStream stream = manager.openStream(destination)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[4096];
            long deadline = SystemClock.elapsedRealtime() + 10000;
            while (SystemClock.elapsedRealtime() < deadline && out.size() < 32768) {
                checkCancelled();
                int available = stream.available();
                if (available <= 0) { Thread.sleep(10); continue; }
                int read = stream.read(buffer, 0, Math.min(buffer.length, available));
                if (read <= 0) break;
                out.write(buffer, 0, read);
                String text = new String(out.toByteArray(), StandardCharsets.UTF_8);
                int end = text.indexOf(MARKER);
                if (end >= 0) return text.substring(0, end).trim();
            }
            throw new IOException("Probe deadline or output limit reached.");
        }
    }

    private void stopPersistent() throws Exception {
        OfflineHelperProbe.Session session = persistentHelper;
        if (session == null) return;
        try { session.stop(); }
        finally { if (!session.alive()) persistentHelper = null; }
    }

    @Override protected void onDestroy() {
        destroyed = true;
        if (usbConsentDialog != null) usbConsentDialog.dismiss();
        stopFpsService();
        endPairingSession(null);
        foreground = false;
        ui.removeCallbacks(reconcileTask);
        if (wirelessObserver != null) {
            try { getContentResolver().unregisterContentObserver(wirelessObserver); }
            catch (RuntimeException ignored) {}
        }
        if (usbObserver != null) {
            try { getContentResolver().unregisterContentObserver(usbObserver); }
            catch (RuntimeException ignored) {}
            usbObserver = null;
        }
        Operation current = operation;
        if (current != null) current.cancel();
        worker.execute(() -> {
            resetConnection();
            try { stopPersistent(); }
            catch (Exception failure) { android.util.Log.w("OnyxWadbOffline", "Activity cleanup failed", failure); }
        });
        worker.shutdown();
        super.onDestroy();
    }

    static final class Manager extends AbsAdbConnectionManager {
        private final PrivateKey privateKey;
        private final Certificate certificate;

        Manager(Context context) throws Exception { this(context, true); }

        Manager(Context context, boolean allowCreate) throws Exception {
            setApi(Build.VERSION.SDK_INT);
            setTimeout(10, TimeUnit.SECONDS);
            setThrowOnUnauthorised(true);
            ProbeIdentity identity = allowCreate ? ProbeIdentity.loadOrCreate(context) : ProbeIdentity.loadExisting(context);
            privateKey = identity.privateKey;
            certificate = identity.certificate;
        }
        @Override protected PrivateKey getPrivateKey() { return privateKey; }
        @Override protected Certificate getCertificate() { return certificate; }
        @Override protected String getDeviceName() { return "ONYX WADB Probe"; }
    }
}
