package com.onyx.adbprobe;

import android.os.SystemClock;
import io.github.muntashirakon.adb.AbsAdbConnectionManager;
import io.github.muntashirakon.adb.AdbStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** WADB3.1: fixed-command test of the installed ONYX helper over one ADB stream. */
final class PersistentHelperProbe {
    private static final String END = "__ONYX_HELPER_END__";
    private static final int MAX_REPLY = 256 * 1024;
    private static final long REPLY_TIMEOUT_MS = 5000;

    private PersistentHelperProbe() {}

    static long ownerStart(int pid) throws IOException {
        try (BufferedReader reader = new BufferedReader(new FileReader("/proc/self/stat"))) {
            long ticks = parseStart(reader.readLine(), pid);
            if (ticks < 0) throw new IOException("Cannot read own process start time");
            return ticks;
        }
    }

    static long parseStart(String stat, int pid) {
        if (stat == null || !stat.startsWith(pid + " (")) return -1;
        int end = stat.lastIndexOf(')');
        if (end < 0 || end + 2 >= stat.length()) return -1;
        String[] fields = stat.substring(end + 2).trim().split("\\s+");
        if (fields.length < 20 || "ZXx".contains(fields[0])) return -1;
        try { return Long.parseLong(fields[19]); }
        catch (NumberFormatException bad) { return -1; }
    }

    static String test(AbsAdbConnectionManager manager, String apk, int pid, long ticks,
                       BooleanSupplier cancelled, Consumer<String> report) throws Exception {
        if (!apk.matches("/data/app/[A-Za-z0-9_./+=~-]+/base\\.apk") || pid <= 0 || ticks < 0)
            throw new IOException("Invalid helper launch arguments");
        String destination = "shell:CLASSPATH='" + apk + "' exec app_process /system/bin"
                + " --nice-name=onyx_wadb_probe_helper com.onyx.perfmonitor.RootMetricsHelper "
                + pid + " " + ticks;
        long start = SystemClock.elapsedRealtimeNanos();
        try (AdbStream stream = manager.openStream(destination)) {
            Channel channel = new Channel(stream, cancelled);
            String ping = channel.request("PING");
            if (!"OK".equals(ping)) throw new IOException("Unexpected helper PING reply");
            long startup = SystemClock.elapsedRealtimeNanos() - start;
            report.accept("Existing ONYX helper responded to PING. Owner watchdog enabled.");
            long[] pings = new long[20];
            for (int i = 0; i < pings.length; i++) {
                long t = SystemClock.elapsedRealtimeNanos();
                if (!"OK".equals(channel.request("PING"))) throw new IOException("Invalid PING reply");
                pings[i] = SystemClock.elapsedRealtimeNanos() - t;
            }
            report.accept("20 persistent PING requests passed.");
            long[] metrics = new long[10];
            int cpuRows = 0;
            for (int i = 0; i < metrics.length; i++) {
                long t = SystemClock.elapsedRealtimeNanos();
                String reply = channel.request("M\t\t\t\t0");
                metrics[i] = SystemClock.elapsedRealtimeNanos() - t;
                if (!reply.contains("__PROC_STAT__") || !reply.contains("__CPU_FREQ__")
                        || !reply.contains("__END__"))
                    throw new IOException("Missing expected telemetry markers");
                int count = 0;
                for (String line : reply.split("\\r?\\n")) {
                    if (line.matches("cpu[0-9]+\\s+.*")) count++;
                }
                if (count == 0) throw new IOException("No per-core CPU rows from helper");
                cpuRows = count;
            }
            report.accept("10 persistent telemetry requests passed.");
            long[] foreground = new long[10];
            int valid = 0;
            String last = "";
            for (int i = 0; i < foreground.length; i++) {
                long t = SystemClock.elapsedRealtimeNanos();
                String reply = channel.request("T");
                foreground[i] = SystemClock.elapsedRealtimeNanos() - t;
                if (reply.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")) {
                    valid++;
                    last = reply;
                }
            }
            // Do not keep an idle privileged process or create a listening endpoint.
            channel.send("exit");
            return "Persistent helper test finished."
                    + "\nStartup + first PING: " + ms(startup) + " ms"
                    + "\nPING x20: " + summary(pings)
                    + "\nMetrics x10: " + summary(metrics)
                    + "\nCPU core rows: " + cpuRows
                    + "\nStructured foreground x10: " + summary(foreground)
                    + "\nValid foreground replies: " + valid + "/10"
                    + (last.isEmpty() ? "" : "\nLast foreground: " + last)
                    + "\nExit sent; ADB stream closed by client.";
        }
    }

    private static String ms(long nanos) {
        return String.format(Locale.US, "%.2f", nanos / 1000000.0);
    }

    private static String summary(long[] values) {
        long[] sorted = values.clone();
        Arrays.sort(sorted);
        double sum = 0;
        for (long value : sorted) sum += value;
        return "avg " + ms((long) (sum / sorted.length)) + " ms, median "
                + ms((sorted[(sorted.length - 1) / 2] + sorted[sorted.length / 2]) / 2)
                + " ms, max " + ms(sorted[sorted.length - 1]) + " ms";
    }

    private static final class Channel {
        private final AdbStream stream;
        private final BooleanSupplier cancelled;
        private final byte[] buffer = new byte[4096];
        private final ByteArrayOutputStream line = new ByteArrayOutputStream();
        private int offset, length;

        Channel(AdbStream stream, BooleanSupplier cancelled) {
            this.stream = stream;
            this.cancelled = cancelled;
        }

        private void checkCancelled() throws InterruptedException {
            if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())
                throw new InterruptedException("Helper test cancelled");
        }

        void send(String command) throws Exception {
            checkCancelled();
            byte[] data = (command + "\n").getBytes(StandardCharsets.UTF_8);
            stream.write(data, 0, data.length);
            stream.flush();
        }

        String request(String command) throws Exception {
            send(command);
            long deadline = SystemClock.elapsedRealtime() + REPLY_TIMEOUT_MS;
            StringBuilder reply = new StringBuilder();
            int bytes = 0;
            while (SystemClock.elapsedRealtime() < deadline) {
                checkCancelled();
                if (offset == length) {
                    int available = stream.available();
                    if (available <= 0) {
                        Thread.sleep(1);
                        continue;
                    }
                    length = stream.read(buffer, 0, Math.min(buffer.length, available));
                    offset = 0;
                    if (length <= 0) throw new IOException("Helper stream ended before reply");
                }
                while (offset < length) {
                    int value = buffer[offset++] & 0xff;
                    if (++bytes > MAX_REPLY) throw new IOException("Helper reply exceeded size limit");
                    if (value == '\n') {
                        String text = new String(line.toByteArray(), StandardCharsets.UTF_8);
                        line.reset();
                        if (text.endsWith("\r")) text = text.substring(0, text.length() - 1);
                        if (END.equals(text)) return reply.toString().trim();
                        reply.append(text).append('\n');
                    } else {
                        line.write(value);
                    }
                }
            }
            throw new IOException("Helper reply deadline reached for " + command.charAt(0));
        }
    }
}
