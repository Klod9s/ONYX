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
 * Notification pairing and automatic verification before enabling live access.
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
    private Button connect;
    private Button cancel;
    private AtomicBoolean operation;
    private String nonce;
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
        content.setPadding(activity.dp(20), activity.dp(8), activity.dp(20), activity.dp(12));
        boolean enabled = prefs.getBoolean(WirelessAdbBackend.ENABLED, false);
        boolean known = prefs.getBoolean(PAIRED, false) || prefs.contains(PORT);
        label(content, enabled
                ? "Keep USB debugging enabled. The helper can stay idle when ONYX closes; use Stop helper to terminate it. Wi-Fi and Wireless debugging can be off once ready."
                : "Pair once using Android's six-digit code. Wireless debugging is only needed to start the offline helper; USB debugging must remain enabled.",
                13, false);
        boolean pendingHelper = WadbOfflineTicket.load(context) != null;
        status = label(content, enabled ? WirelessAdbBackend.status(context)
                : pendingHelper ? "Previous helper shutdown not confirmed"
                : known ? "Ready to connect" : "Pair your device to get started", 13, true);
        status.setTextColor(activity.getAppAccentColor());
        if (enabled) {
            action(content, "Refresh / reconnect", () -> { WirelessAdbBackend.retry(context); message(WirelessAdbBackend.status(context)); });
            action(content, "Open developer options", this::openSettings);
            action(content, "Stop helper", this::stopHelper);
        } else {
            if (pendingHelper) action(content, "Stop helper", this::stopHelper);
            action(content, known ? "Pair again" : "Pair device", this::startNotificationPairing);
            connect = action(content, "Connect", this::connectVerified);
            connect.setVisibility(known ? android.view.View.VISIBLE : android.view.View.GONE);
            action(content, "Open developer options", this::openSettings);
            action(content, "Reset pairing", this::confirmReset);
        }
        cancel = action(content, "Cancel operation", this::cancel);
        actions.remove(cancel);
        dialog = activity.darkDialogBuilder().setTitle("Wireless ADB")
                .setView(content).setNegativeButton("Close", null).create();
        dialog.setOnDismissListener(d -> {
            cancel();
            dialog = null;
            status = null;
            connect = null;
            cancel = null;
            actions.clear();
        });
        new DialogStyleManager(activity).show(dialog, false);
        refresh();
        // Stop helper must remain stopped until the user explicitly taps Connect.
    }

    private void stopHelper() {
        WirelessAdbBackend.stopHelper(context, confirmed -> {
            if (destroyed) return;
            Toast.makeText(activity, confirmed ? "Offline helper stopped. Pairing retained."
                    : "Stop requested; helper death not confirmed. Disable USB debugging to stop it if needed.",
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
        button.setTextColor(Color.WHITE);
        button.setTextSize(13);
        button.setGravity(Gravity.CENTER);
        button.setBackgroundTintList(null);
        button.setStateListAnimator(null);
        button.setBackground(activity.isMaterialUi()
                ? AppUiStyle.monitorAction(activity.getAppAccentColor(), false, activity.dp(24), activity.dp(1))
                : activity.flatBg(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, activity.dp(48));
        lp.topMargin = activity.dp(6);
        content.addView(button, lp);
        button.setOnClickListener(v -> click.run());
        actions.add(button);
        return button;
    }

    private boolean ready() {
        if (destroyed || dialog == null || operation != null || nonce != null) return false;
        if (prefs.getBoolean(WirelessAdbBackend.ENABLED, false)) {
            message("Disconnect Wireless ADB before pairing again.");
            return false;
        }
        if (OverlayMetricsStore.displayScope().id >= 0) {
            message("Wireless ADB currently supports the default display only.");
            return false;
        }
        if (Build.VERSION.SDK_INT >= 37 &&
                activity.checkSelfPermission(LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED) {
            message("Allow local network access, then tap the action again.");
            activity.requestPermissions(new String[]{LOCAL_NETWORK}, 4201);
            return false;
        }
        return true;
    }

    private void openSettings() {
        try { activity.startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)); }
        catch (RuntimeException failure) { message("Open Developer options manually."); }
    }

    private void startNotificationPairing() {
        if (!ready()) return;
        withUsbConsent(this::beginNotificationPairing);
    }

    private void beginNotificationPairing() {
        if (!ready()) return;
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(
                android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            message("Allow notifications, then tap pairing again.");
            activity.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 4202);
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
        endPairing(null);
        if (!WirelessAdbConnection.validCode(code)) {
            message("Invalid pairing code. Start again and enter exactly six digits.");
            return;
        }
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
            return verify(cancelled);
        }, true);
    }

    private void endPairing(String message) {
        if (nonce == null) return;
        String old = nonce;
        nonce = null;
        expires = 0;
        ui.removeCallbacks(expire);
        WirelessAdbPairingReceiver.clear(context, this, old);
        if (message != null) message(message);
        refresh();
    }

    private void confirmReset() {
        if (destroyed || dialog == null || operation != null || nonce != null
                || prefs.getBoolean(WirelessAdbBackend.ENABLED, false)) return;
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
        if (prefs.getBoolean(WirelessAdbBackend.ENABLED, false)) {
            message("Disconnect Wireless ADB first.");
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
                .setPositiveButton("Enable", (d, w) -> { usbApproval = true; approved.run(); }), false);
    }

    private void connectVerified() {
        if (!ready()) return;
        withUsbConsent(() -> run("Connecting to Wireless ADB...", this::verify, true));
    }

    private String verify(BooleanSupplier cancelled) throws Exception {
        int last = prefs.getInt(PORT, -1);
        int verified;
        boolean consent = usbApproval;
        usbApproval = false;
        try (WirelessAdbConnection connection = WirelessAdbConnection.discoverAndConnect(
                     context, last, cancelled, ignored -> {}, new WirelessAdbDiscoveryBudget())) {
            if (!WirelessAdbBackend.usbEnabled(context)) {
                if (!consent) throw new java.io.IOException("USB debugging not enabled");
                connection.enableUsbDebugging(cancelled);
            }
            try (WirelessAdbHelperChannel helper = connection.openHelper(context, cancelled)) {
                verified = connection.port();
                if (cancelled.getAsBoolean()) throw new InterruptedException();
            }
        }
        if (cancelled.getAsBoolean()) throw new InterruptedException();
        prefs.edit().putInt(PORT, verified).putBoolean(PAIRED, true).apply();
        return "Wireless ADB verified.";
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
        worker.execute(() -> {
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
                        : "Could not connect. Make sure Wireless debugging is on, then tap Connect or Pair again. If pairing repeatedly fails, use Reset pairing.";
            }
            String completed = result;
            final boolean verified = success;
            ui.post(() -> {
                try {
                if (operation != token) return;
                operation = null;
                resetting = false;
                if (destroyed) return;
                if (!token.get() && verified && activateOnSuccess && dialog != null
                        && activity.wirelessAdbAccessSelected() && OverlayMetricsStore.displayScope().id < 0) {
                    prefs.edit().putBoolean(WirelessAdbBackend.ENABLED, true).apply();
                    WirelessAdbBackend.retry(context);
                    activity.wakeSampler();
                    dialog.dismiss();
                    Toast.makeText(activity, "Starting offline helper. Keep Wi-Fi on until WADB is ready.", Toast.LENGTH_LONG).show();
                    return;
                }
                message(token.get() ? "Cancelled. Pairing identity retained." : completed);
                if (!token.get() && !verified && !reset)
                    Toast.makeText(context, "Wireless ADB setup did not complete. Return to ONYX and try again.", Toast.LENGTH_LONG).show();
                refresh();
                } finally {
                    lease.close();
                }
            });
        });
    }

    private void cancel() {
        endPairing("Pairing notification cancelled.");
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
        boolean idle = operation == null && nonce == null && !destroyed;
        for (Button button : actions) button.setEnabled(idle);
        if (connect != null) connect.setVisibility(
                prefs.getBoolean(PAIRED, false) || prefs.contains(PORT)
                        ? android.view.View.VISIBLE : android.view.View.GONE);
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
