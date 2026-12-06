package com.onyx.adbprobe;

import android.app.Activity;
import android.content.Intent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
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

/** WADB2.2: explicit local discovery and connection using persistent identity. */
public final class ProbeActivity extends Activity {
    private static final String HOST = "127.0.0.1";
    private static final String MARKER = "ONYX_WADB_PROBE_END";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Manager manager;
    private EditText pairingPort, pairingCode, connectPort;
    private TextView status;
    private Button pair, connect, probe, disconnect, autoConnect;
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
        explanation.setText("WADB2.2.2 — localhost only. Pair once, then use Auto connect to discover the current connection port. If discovery fails, enter the port manually. Pair again only if Android has forgotten the saved identity.");
        layout.addView(explanation);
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
        pair = button(layout, "Pair");
        autoConnect = button(layout, "Auto connect (discover local port)");
        connect = button(layout, "Connect manually");
        probe = button(layout, "Run read-only telemetry probe");
        disconnect = button(layout, "Disconnect");
        status = new TextView(this);
        status.setTextIsSelectable(true);
        layout.addView(status);
        pair.setOnClickListener(v -> {
            String code = pairingCode.getText().toString().trim();
            int port = parsePort(pairingPort);
            if (port < 1 || !code.matches("[0-9]{6}")) { append("Enter a valid pairing port and six-digit code."); return; }
            pairingCode.setText("");
            run("Pair", () -> {
                resetConnection();
                if (!manager().pair(HOST, port, code)) throw new IOException("Pairing rejected.");
                return "Paired. Tap Auto connect or enter the separate connection port.";
            });
        });
        autoConnect.setOnClickListener(v -> startAutoConnect());
        connect.setOnClickListener(v -> {
            int port = parsePort(connectPort);
            if (port < 1) { append("Enter the current connection port."); return; }
            run("Manual connect", () -> connectTo(port));
        });
        probe.setOnClickListener(v -> run("Probe", this::probe));
        disconnect.setOnClickListener(v -> run("Disconnect", () -> {
            resetConnection();
            return "Disconnected. Pairing remains in Android settings.";
        }));
    }

    private void startAutoConnect() {
        if (Build.VERSION.SDK_INT >= 37 && checkSelfPermission(LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {LOCAL_NETWORK}, LOCAL_NETWORK_REQUEST);
            return;
        }
        run("Discover local ADB", () -> {
            // Prefer the daemon's current port property when readable by this app.
            // Never scan ports or use a remote service address.
            int propertyPort = LocalAdbDiscovery.readCurrentPort();
            if (propertyPort > 0 && !destroyed) {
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
                LocalAdbDiscovery.findPort(getApplicationContext(), () -> destroyed, this::report, port -> {
                    if (destroyed) throw new InterruptedException("Discovery cancelled");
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
        if (requestCode != LOCAL_NETWORK_REQUEST || destroyed) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) startAutoConnect();
        else append("Local network permission denied. Use manual connection.");
    }

    private void report(String message) {
        runOnUiThread(() -> { if (!destroyed) append(message); });
    }

    private String connectDiscovered(int port) throws Exception {
        if (destroyed) throw new IOException("Discovery cancelled");
        String result = connectTo(port);
        runOnUiThread(() -> {
            if (!destroyed) connectPort.setText(Integer.toString(port));
        });
        return result;
    }

    private String connectTo(int port) throws Exception {
        resetConnection();
        Manager local = manager();
        try {
            if (!local.connect(HOST, port)) throw new IOException("Connection rejected.");
            // Verify that the transport really executes shell commands before declaring success.
            String identity = shell("id");
            if (!identity.startsWith("uid=2000(shell)") && !identity.startsWith("uid=0(root)"))
                throw new IOException("Unexpected shell identity.");
        } catch (Exception failure) {
            resetConnection();
            throw failure;
        }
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

    private static String describeFailure(Exception failure) {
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

    private void busy(boolean active) {
        pair.setEnabled(!active); connect.setEnabled(!active); autoConnect.setEnabled(!active);
        probe.setEnabled(!active); disconnect.setEnabled(!active);
    }

    private interface Job { String call() throws Exception; }

    private void run(String label, Job job) {
        busy(true);
        append(label + "...");
        worker.execute(() -> {
            long start = SystemClock.elapsedRealtime();
            String result;
            try { result = job.call(); }
            catch (Exception e) { result = "FAILED (" + ("Pair".equals(label) ? e.getClass().getSimpleName() : describeFailure(e)) + "). Check ports and Wireless debugging; retry if needed.";
                if ("Discover local ADB".equals(label)) result += " Enter the current port from Wireless debugging for manual fallback.";
            }
            String output = result + "\nElapsed: " + (SystemClock.elapsedRealtime() - start) + " ms";
            runOnUiThread(() -> {
                if (!destroyed) { append(output); busy(false); }
            });
        });
    }

    private Manager manager() throws Exception {
        if (manager == null) manager = new Manager(getApplicationContext());
        return manager;
    }

    private String probe() throws Exception {
        if (manager == null || !manager.isConnected()) throw new IOException("Connect first.");
        StringBuilder output = new StringBuilder();
        // Fixed commands only; no arbitrary shell input, write operations, or remote endpoints.
        String[] commands = {"id", "getprop ro.build.version.sdk", "head -n 4 /proc/stat",
                "dumpsys SurfaceFlinger --list | head -n 12",
                "dumpsys activity activities | grep -m 3 -E 'mResumedActivity|topResumedActivity|ResumedActivity'"};
        for (String command : commands) {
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

    @Override protected void onDestroy() {
        destroyed = true;
        worker.execute(() -> {
            resetConnection();
        });
        worker.shutdown();
        super.onDestroy();
    }

    private static final class Manager extends AbsAdbConnectionManager {
        private final PrivateKey privateKey;
        private final Certificate certificate;

        Manager(Context context) throws Exception {
            setApi(Build.VERSION.SDK_INT);
            setTimeout(10, TimeUnit.SECONDS);
            setThrowOnUnauthorised(true);
            ProbeIdentity identity = ProbeIdentity.loadOrCreate(context);
            privateKey = identity.privateKey;
            certificate = identity.certificate;
        }
        @Override protected PrivateKey getPrivateKey() { return privateKey; }
        @Override protected Certificate getCertificate() { return certificate; }
        @Override protected String getDeviceName() { return "ONYX WADB Probe"; }
    }
}
