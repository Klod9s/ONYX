package com.onyx.adbprobe;

import android.app.Activity;
import android.content.Intent;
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
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter;
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder;
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder;
import org.bouncycastle.asn1.x500.X500Name;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.util.Date;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** WADB1: isolated, explicit, read-only localhost proof of concept. */
public final class ProbeActivity extends Activity {
    private static final String HOST = "127.0.0.1";
    private static final String MARKER = "ONYX_WADB_PROBE_END";
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Manager manager;
    private EditText pairingPort, pairingCode, connectPort;
    private TextView status;
    private Button pair, connect, probe, disconnect;
    private boolean destroyed;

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
        explanation.setText("WADB1 — localhost only. Enable Wireless debugging, open Pair device with pairing code, and enter the pairing port and six-digit code (split screen may help). Then enter the separate connection port from the main Wireless debugging screen. Pair again if this process is restarted.");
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
        pair = button(layout, "Pair");
        connect = button(layout, "Connect");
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
                if (manager().isConnected()) manager().disconnect();
                if (!manager().pair(HOST, port, code)) throw new IOException("Pairing rejected.");
                return "Paired. Enter the separate connection port.";
            });
        });
        connect.setOnClickListener(v -> {
            int port = parsePort(connectPort);
            if (port < 1) { append("Enter the current connection port."); return; }
            run("Connect", () -> {
                if (manager().isConnected()) manager().disconnect();
                if (!manager().connect(HOST, port)) throw new IOException("Connection rejected.");
                return "Connected. Run the probe to verify shell UID.";
            });
        });
        probe.setOnClickListener(v -> run("Probe", this::probe));
        disconnect.setOnClickListener(v -> run("Disconnect", () -> {
            if (manager != null) manager.disconnect();
            return "Disconnected. Pairing remains in Android settings.";
        }));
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
        pair.setEnabled(!active); connect.setEnabled(!active);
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
            catch (Exception e) { result = "FAILED (" + e.getClass().getSimpleName() + "). Check ports and Wireless debugging; retry if needed."; }
            String output = result + "\nElapsed: " + (SystemClock.elapsedRealtime() - start) + " ms";
            runOnUiThread(() -> {
                if (!destroyed) { append(output); busy(false); }
            });
        });
    }

    private Manager manager() throws Exception {
        if (manager == null) manager = new Manager();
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
            try { if (manager != null) manager.disconnect(); } catch (IOException ignored) {}
        });
        worker.shutdown();
        super.onDestroy();
    }

    private static final class Manager extends AbsAdbConnectionManager {
        private final PrivateKey privateKey;
        private final Certificate certificate;

        Manager() throws Exception {
            setApi(Build.VERSION.SDK_INT);
            setTimeout(10, TimeUnit.SECONDS);
            setThrowOnUnauthorised(true);
            SecureRandom random = new SecureRandom();
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048, random);
            KeyPair keys = generator.generateKeyPair();
            privateKey = keys.getPrivate();
            X500Name subject = new X500Name("CN=ONYX WADB Probe");
            long now = System.currentTimeMillis();
            certificate = new JcaX509CertificateConverter().getCertificate(
                    new JcaX509v3CertificateBuilder(subject, new BigInteger(128, random).setBit(127),
                            new Date(now - 60000), new Date(now + 86400000L),
                            subject, keys.getPublic()).build(
                            new JcaContentSignerBuilder("SHA256withRSA").build(privateKey)));
        }
        @Override protected PrivateKey getPrivateKey() { return privateKey; }
        @Override protected Certificate getCertificate() { return certificate; }
        @Override protected String getDeviceName() { return "ONYX WADB Probe"; }
    }
}
