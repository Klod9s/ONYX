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
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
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
 * Explicit setup and short helper verification only. No live monitoring mode is
 * selected here. One worker owns each ADB connection until its cleanup finishes.
 */
@RequiresApi(30)
final class WirelessAdbSetupController {
    private static final String LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK";
    private static final String PREFS = "wadb_setup";
    private static final String PORT = "last_verified_port";
    private final MainActivity activity;
    private final Context context;
    private final SharedPreferences prefs;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r ->
            new Thread(r, "OnyxWadbSetup"));
    private final ArrayList<Button> actions = new ArrayList<>();
    private AlertDialog dialog;
    private TextView status;
    private EditText pairingPort, pairingCode, connectionPort;
    private Button cancel;
    private AtomicBoolean operation;
    private String nonce;
    private long expires;
    private boolean destroyed;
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
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(content);

        label(content, "Pair once, then test the connection. Enable live monitoring only after a successful test. Live monitoring and recording are experimental and limited to single-display mode.", 13, false);
        status = label(content, prefs.contains(PORT)
                ? "Previously verified. Test again to check the current connection."
                : "Not verified yet.", 13, true);
        status.setTextColor(activity.getAppAccentColor());
        action(content, prefs.getBoolean(WirelessAdbBackend.ENABLED, false)
                ? "Disable live Wireless ADB" : "Enable live Wireless ADB", () -> {
            boolean enabled = prefs.getBoolean(WirelessAdbBackend.ENABLED, false);
            if (!enabled && !prefs.contains(PORT)) {
                message("Complete a successful connection test first.");
                return;
            }
            if (!enabled && !ready()) return;
            prefs.edit().putBoolean(WirelessAdbBackend.ENABLED, !enabled).apply();
            if (enabled) WirelessAdbBackend.disableLive();
            activity.wakeSampler();
            if (dialog != null) dialog.dismiss();
            Toast.makeText(activity, enabled ? "Normal access mode restored"
                    : "Live Wireless ADB enabled (experimental)", Toast.LENGTH_SHORT).show();
        });
        action(content, "Open developer options", this::openSettings);
        action(content, "Pair using notification (recommended)", this::startNotificationPairing);
        label(content, "Manual pairing (keep Android pairing dialog open, e.g. split screen)", 12, true);
        pairingPort = field(content, "Pairing port", 5, false);
        pairingCode = field(content, "Six-digit pairing code", 6, true);
        action(content, "Pair manually", this::pairManually);
        label(content, "Connection test", 13, true);
        action(content, "Auto connect & test", () -> test(-1));
        connectionPort = field(content, "Connection port (not pairing port)", 5, false);
        action(content, "Test manual connection", () -> {
            int port = port(connectionPort);
            if (!WirelessAdbConnection.validPort(port)) message("Enter a valid connection port.");
            else test(port);
        });
        cancel = action(content, "Cancel operation", this::cancel);
        actions.remove(cancel);
        dialog = activity.darkDialogBuilder().setTitle("Wireless ADB")
                .setView(scroll).setNegativeButton("Close", null).create();
        dialog.setOnDismissListener(d -> {
            cancel();
            dialog = null;
            status = null;
            pairingPort = null;
            pairingCode = null;
            connectionPort = null;
            cancel = null;
            actions.clear();
        });
        new DialogStyleManager(activity).show(dialog, false);
        refresh();
    }

    private TextView label(LinearLayout content, String value, int size, boolean bold) {
        TextView text = activity.text(value, size, bold, Color.rgb(210, 220, 232));
        text.setPadding(0, activity.dp(8), 0, activity.dp(8));
        content.addView(text, new LinearLayout.LayoutParams(-1, -2));
        return text;
    }

    private EditText field(LinearLayout content, String hint, int max, boolean secret) {
        EditText edit = new EditText(activity);
        edit.setSingleLine(true);
        edit.setTextSize(14);
        edit.setTextColor(Color.WHITE);
        edit.setHintTextColor(0xff9da9b9);
        edit.setHint(hint);
        edit.setInputType(InputType.TYPE_CLASS_NUMBER |
                (secret ? InputType.TYPE_NUMBER_VARIATION_PASSWORD : 0));
        edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        edit.setSaveEnabled(false);
        if (secret) edit.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        content.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        return edit;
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

    private static int port(EditText edit) {
        try { return Integer.parseInt(edit.getText().toString().trim()); }
        catch (NumberFormatException failure) { return -1; }
    }

    private boolean ready() {
        if (destroyed || dialog == null || operation != null || nonce != null) return false;
        if (prefs.getBoolean(WirelessAdbBackend.ENABLED, false)) {
            message("Disable live Wireless ADB before pairing or running a separate connection test.");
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
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(
                android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            message("Allow notifications, then tap pairing again.");
            activity.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 4202);
            return;
        }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) {
            message("Enable notifications or use manual pairing.");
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
        if (destroyed || nonce == null || !nonce.equals(session) || operation != null) return;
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
            int port = WirelessAdbDiscovery.findPairingPort(context, cancelled, ignored -> {});
            WirelessAdbConnection.pair(context, port, code, cancelled);
            return "Paired. Return to ONYX and tap Auto connect & test.";
        });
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

    private void pairManually() {
        if (!ready()) return;
        int port = port(pairingPort);
        String code = pairingCode.getText().toString().trim();
        pairingCode.setText("");
        if (!WirelessAdbConnection.validPort(port) || !WirelessAdbConnection.validCode(code)) {
            message("Enter a valid pairing port and six-digit code.");
            return;
        }
        run("Pairing...", cancelled -> {
            WirelessAdbConnection.pair(context, port, code, cancelled);
            return "Paired. Tap Auto connect & test.";
        });
    }

    private void test(int port) {
        if (!ready()) return;
        int last = prefs.getInt(PORT, -1);
        run("Verifying local ADB and ONYX helper...", cancelled -> {
            int verified;
            boolean root;
            String pkg;
            try (WirelessAdbConnection connection = port > 0
                    ? WirelessAdbConnection.connect(context, port, cancelled)
                    : WirelessAdbConnection.discoverAndConnect(context, last, cancelled, ignored -> {});
                 WirelessAdbHelperChannel helper = connection.openHelper(context, cancelled)) {
                verified = connection.port();
                root = connection.rootShell();
                pkg = helper.foreground();
                if (pkg == null || !pkg.matches("[A-Za-z0-9_.]{1,256}")) pkg = "(unavailable)";
                if (cancelled.getAsBoolean()) throw new InterruptedException();
            }
            if (cancelled.getAsBoolean()) throw new InterruptedException();
            prefs.edit().putInt(PORT, verified).apply();
            return "Connection test passed • " + (root ? "root UID 0" : "shell UID 2000")
                    + "\nHelper PING: OK\nForeground: " + pkg + "\nPort: " + verified
                    + "\nTest disconnected. Active monitoring mode is unchanged.";
        });
    }

    private interface Work { String perform(BooleanSupplier cancelled) throws Exception; }

    private void run(String initial, Work work) {
        if (destroyed || dialog == null || operation != null || nonce != null) return;
        AtomicBoolean token = new AtomicBoolean();
        operation = token;
        message(initial);
        refresh();
        worker.execute(() -> {
            String result;
            try { result = work.perform(token::get); }
            catch (Exception | LinkageError failure) {
                // Do not log exception messages or stack traces that might include pairing input.
                result = "Operation failed (" + failure.getClass().getSimpleName()
                        + "). Check Wireless debugging, pairing, permissions and the port.";
            }
            String completed = result;
            ui.post(() -> {
                if (operation != token) return;
                operation = null;
                if (destroyed) return;
                message(token.get() ? "Cancelled. Pairing identity retained." : completed);
                refresh();
            });
        });
    }

    private void cancel() {
        endPairing("Pairing notification cancelled.");
        if (pairingCode != null) pairingCode.setText("");
        if (operation != null) {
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
        if (cancel != null) cancel.setEnabled(!destroyed && (nonce != null ||
                (operation != null && !operation.get())));
    }

    void destroy() {
        destroyed = true;
        cancel();
        if (dialog != null) dialog.dismiss();
        worker.shutdownNow();
    }
}
