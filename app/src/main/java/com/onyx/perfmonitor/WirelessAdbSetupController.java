package com.onyx.perfmonitor;

import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.annotation.RequiresApi;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/**
 * Pair once, explicitly start or stop the authenticated offline helper.
 * One worker owns each setup connection until its cleanup finishes.
 */
@RequiresApi(30)
final class WirelessAdbSetupController {
    private static final String TAG = "OnyxWadbPair";
    private static final String LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK";
    private static final String PREFS = WirelessAdbBackend.PREFS;
    private static final String PORT = WirelessAdbBackend.PORT;
    private static final String PAIRED = "notification_paired";
    private final MainActivity activity;
    private final Context context;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r ->
            new Thread(r, "OnyxWadbSetup"));
    private final ArrayList<Button> actions = new ArrayList<>();
    private AlertDialog dialog;
    private TextView status;
    private Button primary;
    private Button more;
    private Button cancel;
    private AtomicBoolean operation;
    private Runnable permissionContinuation;
    private int permissionRequest;
    private String nonce, pairingHandshake;
    private AtomicBoolean pairingDiscovery;
    private long expires, pairingEpoch;
    private boolean destroyed, resetting;
    private volatile boolean usbApproval;
    private final Runnable expire = () -> endPairing("Pairing notification expired. Start again.");

    WirelessAdbSetupController(MainActivity activity) {
        this.activity = activity;
        context = activity.getApplicationContext();
        prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    void show() {
        if (destroyed || activity.isFinishing() || activity.isDestroyed()) return;
        if (dialog != null && dialog.isShowing()) return;
        if (operation != null) {
            Toast.makeText(activity, "Previous Wireless ADB operation is finishing.", Toast.LENGTH_SHORT).show();
            return;
        }
        actions.clear();
        LinearLayout content = new LinearLayout(activity);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(20));
        content.setClipChildren(false);
        content.setClipToPadding(false);
        label(content, "Pair once, then start. Keep USB debugging enabled for offline monitoring. Wi-Fi and Wireless debugging can be turned off once the helper is ready.", 13, false);
        status = label(content, currentStatus(), 13, true);
        status.setTextColor(activity.getAppAccentColor());
        LinearLayout controls = new LinearLayout(activity);
        controls.setOrientation(LinearLayout.HORIZONTAL);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.setClipChildren(false);
        controls.setClipToPadding(false);
        controls.setPadding(0, 0, 0, activity.dp(4));
        content.addView(controls, new LinearLayout.LayoutParams(-1, -2));
        primary = action(controls, "", this::primaryAction);
        LinearLayout.LayoutParams primaryParams = new LinearLayout.LayoutParams(0, activity.dp(48), 1f);
        primaryParams.topMargin = activity.dp(6);
        primary.setLayoutParams(primaryParams);
        more = action(controls, "⋯", this::showMore);
        more.setContentDescription("Wireless ADB advanced actions");
        LinearLayout.LayoutParams moreParams = new LinearLayout.LayoutParams(activity.dp(48), activity.dp(48));
        moreParams.leftMargin = activity.dp(8);
        moreParams.topMargin = activity.dp(6);
        more.setLayoutParams(moreParams);
        more.setTextSize(22);
        cancel = action(content, "Cancel operation", this::cancel);
        actions.remove(cancel);
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        scroll.setClipToPadding(false);
        scroll.setFillViewport(false);
        scroll.addView(content, new android.widget.ScrollView.LayoutParams(-1, -2));
        dialog = activity.darkDialogBuilder().setTitle("Wireless ADB")
                .setView(scroll).setNegativeButton("Close", null).create();
        dialog.setOnDismissListener(d -> {
            cancel();
            dialog = null;
            status = null;
            primary = null;
            more = null;
            cancel = null;
            actions.clear();
        });
        new DialogStyleManager(activity).show(dialog, false);
        refresh();
        // Stop must remain stopped until the user explicitly taps Start.
    }

    private boolean knownPairing() {
        return prefs.getBoolean(PAIRED, false) || prefs.contains(PORT);
    }

    private WadbSetupAction currentAction() {
        return WadbSetupAction.resolve(WirelessAdbBackend.requested(context),
                WadbOfflineTicket.load(context) != null, knownPairing());
    }

    private String currentStatus() {
        if (WirelessAdbBackend.requested(context)) return WirelessAdbBackend.status(context);
        switch (currentAction()) {
            case STOP: return "Stopping helper…";
            case START: return "Paired · ready to start";
            default: return "Not paired";
        }
    }

    private void primaryAction() {
        if (destroyed || operation != null || nonce != null) return;
        switch (currentAction()) {
            case STOP: stopHelper(); break;
            case START: startHelper(); break;
            case PAIR: startNotificationPairing(); break;
        }
    }

    private void showMore() {
        if (more == null || operation != null || nonce != null
                || permissionContinuation != null || destroyed) return;
        boolean enabled = WirelessAdbBackend.requested(context);
        boolean pending = WadbOfflineTicket.load(context) != null;
        boolean material = activity.isMaterialUi();
        LinearLayout menu = new LinearLayout(activity);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(activity.dp(6), activity.dp(6), activity.dp(6), activity.dp(6));
        android.graphics.drawable.GradientDrawable background = AppUiStyle.solid(
                activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : material ? AppUiStyle.CONTAINER : Color.rgb(35, 44, 59),
                activity.dp(activity.isMinimalUi() ? 6 : material ? 20 : 12));
        if (!material) background.setStroke(activity.dp(1), activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : Color.rgb(47, 59, 78));
        menu.setBackground(background);
        android.widget.PopupWindow popup = new android.widget.PopupWindow(menu,
                activity.dp(248), -2, true);
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        popup.setElevation(activity.dp(activity.isMinimalUi() ? 0 : 8));
        popup.setOutsideTouchable(true);
        if (enabled) addMenuAction(menu, popup, "Retry connection", this::retryHelper);
        if (!enabled && !pending) {
            if (knownPairing()) addMenuAction(menu, popup, "Pair again", this::startNotificationPairing);
            addMenuAction(menu, popup, "Reset pairing", this::confirmReset);
        }
        if (knownPairing()) {
            addMenuAction(menu, popup, WadbAutoBootstrap.enabled(context)
                    ? "Turn off auto-start" : "Turn on auto-start",
                    this::toggleAutoBootstrap);
        }
        addMenuAction(menu, popup, "Open Developer options", this::openSettings);
        popup.showAsDropDown(more, 0, activity.dp(4), Gravity.END);
    }

    private void addMenuAction(LinearLayout menu, android.widget.PopupWindow popup,
                               String title, Runnable click) {
        TextView row = activity.text(title, 14, false, Color.WHITE);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(8));
        row.setMinHeight(activity.dp(48));
        row.setFocusable(true);
        row.setBackground(AppUiStyle.actionRipple(Color.TRANSPARENT, activity.dp(activity.isMinimalUi() ? 6 : 12)));
        row.setOnClickListener(v -> {
            popup.dismiss();
            if (!destroyed && dialog != null && dialog.isShowing() && operation == null
                    && nonce == null && permissionContinuation == null) click.run();
        });
        menu.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void retryHelper() {
        if (WadbOfflineTicket.load(context) != null && WirelessAdbBackend.usbEnabled(context)) {
            WirelessAdbBackend.retry(context);
            activity.wakeSampler();
            message(WirelessAdbBackend.status(context));
            return;
        }
        if (!WirelessAdbBackend.enableWirelessForStart(context)) {
            message("Enable Wireless debugging to retry, then return to ONYX.");
            openSettings();
        } else {
            WirelessAdbBackend.retry(context);
            activity.wakeSampler();
            message(WirelessAdbBackend.status(context));
        }
    }

    private void stopHelper() {
        WirelessAdbBackend.stopHelper(context, confirmed -> {
            if (destroyed) return;
            Toast.makeText(activity, confirmed ? "Offline helper stopped. Pairing retained."
                    : "Monitoring stopped. Helper cleanup is still pending.",
                    Toast.LENGTH_LONG).show();
        });
        activity.wakeSampler();
        if (dialog != null) dialog.dismiss();
    }

    private TextView label(LinearLayout content, String value, int size, boolean bold) {
        TextView text = activity.text(value, size, bold, Color.rgb(210, 220, 232));
        text.setPadding(0, activity.dp(8), 0, activity.dp(8));
        content.addView(text, new LinearLayout.LayoutParams(-1, -2));
        return text;
    }

    private Button action(LinearLayout content, String title, Runnable click) {
        Button button = new Button(activity);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextColor(AppUiStyle.foreground(activity));
        button.setTextSize(13);
        button.setGravity(Gravity.CENTER);
        button.setBackgroundTintList(null);
        button.setStateListAnimator(null);
        button.setElevation(0f);
        button.setMinHeight(activity.dp(48));
        button.setMinimumHeight(activity.dp(48));
        button.setBackground(activity.isMinimalUi() ? AppUiStyle.minimalAction(activity, activity.getAppAccentColor(), false, activity.dp(6), activity.dp(1)) : activity.isMaterialUi()
                ? AppUiStyle.monitorAction(activity.getAppAccentColor(), false, activity.dp(24), activity.dp(1))
                : activity.flatBg(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, activity.dp(48));
        lp.topMargin = activity.dp(6);
        content.addView(button, lp);
        button.setOnClickListener(v -> click.run());
        actions.add(button);
        return button;
    }

    private boolean ready(Runnable continuation) {
        if (destroyed || dialog == null || operation != null || nonce != null
                || permissionContinuation != null || !activity.wirelessAdbAccessSelected()) return false;
        if (prefs.getBoolean(WirelessAdbBackend.ENABLED, false)) {
            message("Stop Wireless ADB first.");
            return false;
        }
        if (OverlayMetricsStore.displayScope().id >= 0) {
            message("Wireless ADB currently supports the default display only.");
            return false;
        }
        if (Build.VERSION.SDK_INT >= 37 &&
                activity.checkSelfPermission(LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED) {
            requestPermission(LOCAL_NETWORK, 4201, continuation);
            return false;
        }
        return true;
    }

    private void requestPermission(String permission, int requestCode, Runnable continuation) {
        permissionContinuation = continuation;
        permissionRequest = requestCode;
        message("Waiting for Android permission…");
        refresh();
        try { activity.requestPermissions(new String[]{permission}, requestCode); }
        catch (RuntimeException unavailable) {
            permissionContinuation = null;
            permissionRequest = 0;
            message("Permission unavailable. Grant it in Android settings and try again.");
            refresh();
        }
    }

    void onPermissionResult(int requestCode, int[] grants) {
        if (permissionContinuation == null || permissionRequest != requestCode) return;
        Runnable continuation = permissionContinuation;
        permissionContinuation = null;
        permissionRequest = 0;
        if (destroyed || dialog == null || !dialog.isShowing()) return;
        refresh();
        if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED)
            continuation.run();
        else message("Permission required. Tap the action to try again.");
    }

    private void openSettings() {
        try { activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)); }
        catch (RuntimeException failure) { message("Open Developer options manually."); }
    }

    private void startNotificationPairing() {
        if (currentAction() == WadbSetupAction.STOP || WadbOfflineTicket.load(context) != null
                || !ready(this::startNotificationPairing)) return;
        beginNotificationPairing();
    }

    private void beginNotificationPairing() {
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(
                android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermission(android.Manifest.permission.POST_NOTIFICATIONS, 4202, this::startNotificationPairing);
            return;
        }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) {
            message("Enable ONYX notifications in Android settings to pair.");
            return;
        }
        pairingEpoch = WadbIdentityGate.INSTANCE.epoch();
        if (!WadbIdentityGate.INSTANCE.current(pairingEpoch)) {
            message("Pairing reset is in progress. Try again shortly.");
            return;
        }
        nonce = UUID.randomUUID().toString();
        expires = SystemClock.elapsedRealtime() + WirelessAdbPairingReceiver.SESSION_MS;
        try { WirelessAdbPairingReceiver.show(context, this, nonce); }
        catch (RuntimeException failure) {
            endPairing("Cannot show pairing notification. Check notification settings.");
            return;
        }
        ui.postDelayed(expire, WirelessAdbPairingReceiver.SESSION_MS);
        message("Open Wireless debugging > Pair device with pairing code. Keep it open and enter the code in ONYX's notification.");
        refresh();
        openSettings();
        awaitPairingDialog(nonce, expires);
    }

    private void awaitPairingDialog(String session, long deadline) {
        AtomicBoolean token = new AtomicBoolean();
        pairingDiscovery = token;
        worker.execute(() -> {
            try {
                long remaining = deadline - SystemClock.elapsedRealtime();
                if (remaining <= 0 || token.get()) return;
                WirelessAdbDiscovery.awaitPairingPort(context, token::get,
                        line -> android.util.Log.d(TAG, line), remaining);
                if (token.get()) return;
                ui.post(() -> {
                    if (destroyed || token.get() || pairingDiscovery != token
                            || !session.equals(nonce) || !WadbIdentityGate.INSTANCE.current(pairingEpoch)) return;
                    long left = expires - SystemClock.elapsedRealtime();
                    if (left <= 0) return;
                    try {
                        WirelessAdbPairingReceiver.pairingAvailable(context, this, session, left);
                    } catch (RuntimeException failure) {
                        android.util.Log.w(TAG, "Pairing popup unavailable: " + failure.getClass().getSimpleName());
                    }
                });
            } catch (Exception | LinkageError failure) {
                // Keep manual notification input usable; never log pairing codes.
                if (!token.get()) android.util.Log.d(TAG, "Pairing discovery ended: " + failure.getClass().getSimpleName());
            }
        });
    }

    void receivePairingInput(String session, CharSequence input) {
        if (destroyed || nonce == null || !nonce.equals(session) || operation != null) {
            android.util.Log.w(TAG, "Ignoring stale or inactive pairing reply");
            return;
        }
        android.util.Log.i(TAG, "Pairing reply received");
        if (!WadbIdentityGate.INSTANCE.current(pairingEpoch)) {
            endPairing("Pairing identity changed. Start again.");
            return;
        }
        if (SystemClock.elapsedRealtime() >= expires) {
            endPairing("Pairing expired. Start again.");
            return;
        }
        String code = input == null ? "" : input.toString().trim();
        if (!WirelessAdbConnection.validCode(code)) {
            endPairing("Invalid pairing code. Start again and enter exactly six digits.");
            return;
        }
        pairingHandshake = session;
        WirelessAdbPairingReceiver.beginHandshake(context, this, session);
        endPairing(null, true);
        run("Discovering local pairing port...", cancelled -> {
            WirelessAdbDiscovery.pairWithDiscovery(context, cancelled,
                    line -> android.util.Log.d(TAG, line), port -> {
                android.util.Log.i(TAG, "Trying local pairing port=" + port);
                try {
                    WirelessAdbConnection.pair(context, port, code, cancelled);
                    android.util.Log.i(TAG, "Pairing handshake completed");
                    return true;
                } catch (InterruptedException interrupted) {
                    throw interrupted;
                } catch (Exception failure) {
                    if (cancelled.getAsBoolean()) throw new InterruptedException();
                    android.util.Log.w(TAG, "Pairing attempt failed: " + failure.getClass().getSimpleName());
                    return false;
                }
            });
            if (cancelled.getAsBoolean()) throw new InterruptedException();
            prefs.edit().putBoolean(PAIRED, true).apply();
            return "Paired successfully. Tap Start when ready.";
        }, false);
        if (operation == null) finishPairingHandshake();
    }

    private void finishPairingHandshake() {
        if (pairingHandshake == null) return;
        String old = pairingHandshake;
        pairingHandshake = null;
        WirelessAdbPairingReceiver.clear(context, this, old);
    }

    void pairingServiceEnded(String session) {
        if (session.equals(nonce)) endPairing("Pairing service ended. Start again.");
        else if (session.equals(pairingHandshake)) {
            if (operation != null) operation.set(true);
            finishPairingHandshake();
            message("Pairing service ended. Start again.");
            refresh();
        }
    }

    private void endPairing(String message) { endPairing(message, false); }

    private void endPairing(String message, boolean keepForeground) {
        if (nonce == null) return;
        String old = nonce;
        nonce = null;
        expires = 0;
        if (pairingDiscovery != null) {
            pairingDiscovery.set(true);
            pairingDiscovery = null;
        }
        ui.removeCallbacks(expire);
        if (!keepForeground) WirelessAdbPairingReceiver.clear(context, this, old);
        if (message != null) message(message);
        refresh();
    }

    private void confirmReset() {
        if (destroyed || dialog == null || operation != null || nonce != null
                || currentAction() == WadbSetupAction.STOP || WadbOfflineTicket.load(context) != null) return;
        activity.showDarkDialog(activity.darkDialogBuilder()
                .setTitle("Reset Wireless ADB pairing?")
                .setMessage("This deletes ONYX's local Wireless ADB credentials and saved port. "
                        + "Your recordings, settings and hardware profiles are kept. "
                        + "Forget the old ONYX entry in Android's Wireless debugging paired devices, "
                        + "then pair again. Disconnect and finish any hardware scan first.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Reset pairing", (d, which) -> resetPairing()), false);
    }

    private void resetPairing() {
        if (currentAction() == WadbSetupAction.STOP || WadbOfflineTicket.load(context) != null) {
            message("Stop Wireless ADB before resetting pairing.");
            return;
        }
        WirelessAdbBackend.disableLive();
        run("Resetting Wireless ADB identity...", cancelled -> {
            if (prefs.getBoolean(WirelessAdbBackend.ENABLED, false))
                throw new IllegalStateException("Live access enabled");
            // Clear activation hints first; any partially failed reset stays disabled.
            if (!prefs.edit().putBoolean(WirelessAdbBackend.ENABLED, false)
                    .remove(PORT).remove(PAIRED).commit())
                throw new java.io.IOException("Cannot clear pairing preferences");
            WadbAutoBootstrap.choose(context, false);
            WirelessAdbIdentity.reset(context);
            android.util.Log.i(TAG, "Pairing identity reset completed");
            return "Pairing reset. Forget the old ONYX device in Android settings, then pair again.";
        }, false, true);
    }

    private void withUsbConsent(Runnable approved) {
        if (WirelessAdbBackend.usbEnabled(context)) { usbApproval = false; approved.run(); return; }
        activity.showDarkDialog(activity.darkDialogBuilder()
                .setTitle("Enable USB debugging for offline monitoring?")
                .setMessage("ONYX needs USB debugging enabled to keep its shell helper alive after Wi-Fi is off. No cable is required. With your permission ONYX will enable USB debugging once using the authenticated connection. It remains enabled until you disable it. Only authorize computers you trust. ONYX will never automatically re-enable it.")
                .setNegativeButton("Not now", null)
                .setNeutralButton("Developer options", (d, w) -> openSettings())
                .setPositiveButton("Enable", (d, w) -> {
                    if (destroyed || dialog == null || operation != null || nonce != null) return;
                    usbApproval = true;
                    approved.run();
                }), false);
    }

    private boolean setupStillOpen() {
        return !destroyed && dialog != null && dialog.isShowing()
                && operation == null && nonce == null && permissionContinuation == null;
    }

    private void toggleAutoBootstrap() {
        if (WadbAutoBootstrap.enabled(context)) {
            WadbAutoBootstrap.choose(context, false);
            message("Automatic startup disabled. Wireless debugging will not be enabled by ONYX.");
            return;
        }
        offerAutoBootstrap(() -> {
            if (WadbAutoBootstrap.enabled(context))
                message(WadbAutoBootstrap.granted(context) ? "Automatic startup enabled."
                        : "Automatic startup enabled. Start once with Wireless debugging on to grant the optional permission.");
        });
    }

    private void offerAutoBootstrap(Runnable continuation) {
        activity.showDarkDialog(activity.darkDialogBuilder()
                .setTitle("Automatic Wireless debugging startup?")
                .setMessage("Optional: allow ONYX to request Android's WRITE_SECURE_SETTINGS development permission through your already paired ADB connection. This is a broad system-settings permission; ONYX will use it only to turn on Wireless debugging when you start or retry WADB, or resume active app/overlay monitoring with WADB enabled. ONYX first waits for any retained helper to reconnect. USB debugging must already be on. If Android blocks the permission or setting, enable Wireless debugging manually. You can disable automatic startup from the three-dot menu.")
                .setNegativeButton("Not now", (d, w) -> {
                    if (!setupStillOpen()) return;
                    WadbAutoBootstrap.choose(context, false);
                    continuation.run();
                })
                .setPositiveButton("Enable", (d, w) -> {
                    if (!setupStillOpen()) return;
                    WadbAutoBootstrap.choose(context, true);
                    continuation.run();
                }), false);
    }

    private void startHelper() {
        if (!knownPairing() || !ready(this::startHelper)) return;
        if (!WadbAutoBootstrap.choiceMade(context)) {
            offerAutoBootstrap(this::startHelper);
            return;
        }
        if (WadbOfflineTicket.load(context) != null && WirelessAdbBackend.usbEnabled(context)) {
            if (!activate()) completedAfterActivationFailure();
            return;
        }
        if (!WirelessAdbBackend.enableWirelessForStart(context)) {
            message("Enable Wireless debugging, then return and tap Start.");
            openSettings();
            return;
        }
        if (WirelessAdbBackend.usbEnabled(context)) {
            // The real offline bootstrap already verifies the authenticated shell.
            // Do not launch a temporary helper or make a second connection.
            if (!activate()) completedAfterActivationFailure();
        } else {
            withUsbConsent(() -> run("Enabling USB debugging…", this::enableUsb, true));
        }
    }

    private String enableUsb(BooleanSupplier cancelled) throws Exception {
        int last = prefs.getInt(PORT, -1);
        boolean consent = usbApproval;
        usbApproval = false;
        if (WirelessAdbBackend.usbEnabled(context)) return "USB debugging enabled.";
        if (!consent) throw new java.io.IOException("USB debugging consent missing");
        try (WirelessAdbConnection connection = WirelessAdbConnection.discoverAndConnect(
                context, last, cancelled, ignored -> {}, new WirelessAdbDiscoveryBudget())) {
            if (!WirelessAdbBackend.usbEnabled(context))
                connection.enableUsbDebugging(cancelled);
            if (cancelled.getAsBoolean()) throw new InterruptedException();
            prefs.edit().putInt(PORT, connection.port()).apply();
        }
        return "USB debugging enabled.";
    }

    private boolean activate() {
        if (destroyed || dialog == null || !activity.wirelessAdbAccessSelected()
                || OverlayMetricsStore.displayScope().id >= 0
                || WirelessAdbBackend.requested(context) || !knownPairing()
                || !WirelessAdbBackend.usbEnabled(context)
                || (!WirelessAdbBackend.wirelessDebuggingEnabled(context)
                    && WadbOfflineTicket.load(context) == null)) return false;
        prefs.edit().putBoolean(WirelessAdbBackend.ENABLED, true).apply();
        WirelessAdbBackend.retry(context);
        activity.wakeSampler();
        dialog.dismiss();
        Toast.makeText(activity, "Starting offline helper. Keep Wi-Fi on until WADB is ready.", Toast.LENGTH_LONG).show();
        return true;
    }

    private interface Work { String perform(BooleanSupplier cancelled) throws Exception; }

    private void run(String initial, Work work, boolean activateOnSuccess) {
        run(initial, work, activateOnSuccess, false);
    }

    private void run(String initial, Work work, boolean activateOnSuccess, boolean reset) {
        if (destroyed || dialog == null || operation != null || nonce != null) return;
        WadbIdentityGate.Lease lease = WadbIdentityGate.INSTANCE.acquire(reset);
        if (lease == null) {
            message("Wireless ADB is busy. Disconnect, finish any scan, and try again.");
            return;
        }
        resetting = reset;
        AtomicBoolean token = new AtomicBoolean();
        operation = token;
        message(initial);
        refresh();
        final AtomicBoolean leaseClosed = new AtomicBoolean();
        final Runnable closeLeaseOnce = () -> {
            if (leaseClosed.compareAndSet(false, true)) {
                lease.close();
            }
        };
        try {
            worker.execute(() -> {
                boolean handedOffToUi = false;
                try {
                    String result;
                    boolean success = false;
                    try {
                        result = work.perform(token::get);
                        success = true;
                    } catch (Exception | LinkageError failure) {
                        android.util.Log.w(TAG, "Setup operation ended: " + failure.getClass().getSimpleName());
                        // Do not log exception messages or stack traces that might include pairing input.
                        result = reset
                                ? "Could not fully reset pairing. Keep Wireless ADB disconnected and retry Reset pairing."
                                : "Setup failed. Make sure Wireless debugging is on, then try again. Pair again or reset pairing from the advanced menu if necessary.";
                    }
                    String completed = result;
                    final boolean verified = success;
                    handedOffToUi = ui.post(() -> {
                        try {
                            if (operation != token) return;
                            operation = null;
                            finishPairingHandshake();
                            resetting = false;
                            if (destroyed) return;
                            if (!token.get() && verified && activateOnSuccess) {
                                if (activate()) return;
                                completedAfterActivationFailure();
                                return;
                            }
                            message(token.get() ? "Cancelled. Pairing identity retained." : completed);
                            if (!token.get() && !verified && !reset)
                                Toast.makeText(context, "Wireless ADB setup did not complete. Return to ONYX and try again.", Toast.LENGTH_LONG).show();
                            refresh();
                        } finally {
                            closeLeaseOnce.run();
                        }
                    });
                } finally {
                    if (!handedOffToUi) {
                        closeLeaseOnce.run();
                    }
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException rejected) {
            operation = null;
            resetting = false;
            closeLeaseOnce.run();
            message("Wireless ADB setup is unavailable. Please try again.");
            refresh();
        }
    }

    private void completedAfterActivationFailure() {
        message("Start not completed. Check debugging settings and access selection, then tap Start.");
        refresh();
    }

    private void cancel() {
        permissionContinuation = null;
        permissionRequest = 0;
        endPairing("Pairing notification cancelled.");
        finishPairingHandshake();
        if (operation != null && !resetting) {
            operation.set(true);
            message("Cancelling; waiting for transport cleanup.");
        }
        refresh();
    }

    private void message(String value) {
        if (status != null) status.setText(value);
    }

    private void refresh() {
        boolean idle = operation == null && nonce == null && permissionContinuation == null && !destroyed;
        for (Button button : actions) button.setEnabled(idle);
        if (primary != null) {
            primary.setText(currentAction().label);
            primary.setVisibility(idle ? android.view.View.VISIBLE : android.view.View.GONE);
        }
        if (more != null) more.setVisibility(idle ? android.view.View.VISIBLE : android.view.View.GONE);
        if (cancel != null) {
            cancel.setVisibility(!resetting && (operation != null || nonce != null)
                    ? android.view.View.VISIBLE : android.view.View.GONE);
            cancel.setEnabled(!destroyed && (nonce != null ||
                    (operation != null && !operation.get())));
        }
    }

    void destroy() {
        destroyed = true;
        cancel();
        if (dialog != null) dialog.dismiss();
        // Let a queued operation run its cancellation/lease cleanup even on destroy.
        worker.shutdown();
    }
}
