package com.onyx.perfmonitor;

import android.os.SystemClock;
import androidx.annotation.RequiresApi;
import io.github.muntashirakon.adb.AdbStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.function.BooleanSupplier;

/** Serial, bounded helper stream. A failed request invalidates the channel. */
@RequiresApi(30)
final class WirelessAdbHelperChannel implements AutoCloseable {
    private static final int MAX_REPLY = 600 * 1024;
    private static final long TIMEOUT_MS = WadbRequestPolicy.REPLY_MS;
    private final AdbStream stream;
    private final WadbOfflineClient offline;
    private final java.net.Socket socket;
    private final BooleanSupplier cancelled;
    private final Thread owner = Thread.currentThread();
    private final byte[] buffer = new byte[4096];
    private final ByteArrayOutputStream line = new ByteArrayOutputStream();
    private int offset, length;
    private volatile boolean closed;
    private long requestId;
    private boolean foregroundEvents;
    private long eventRetryAt;
    private boolean eventAttempted;
    private volatile boolean notificationsReady;
    private int reportedEventStatus = -1;

    boolean notificationsReady() { return notificationsReady; }
    private volatile Runnable taskSignal;

    void setTaskSignal(Runnable signal) {
        requireOwner();
        taskSignal = signal;
    }

    private boolean consumeTaskSignal(String text) {
        if (!WirelessAdbForegroundPolicy.isTaskSignal(text)) return false;
        if (taskSignal != null) taskSignal.run();
        return true;
    }

    // Only called between complete replies, on the same serial transport lane.
    // Retain a partial notification line for the next pump or request.
    void drainTaskSignals() throws Exception {
        requireOwner();
        checkCancelled();
        if (offline != null) return;
        int budget = 8192;
        while (budget > 0) {
            if (offset == length) {
                int available = stream.available();
                if (available <= 0) return;
                length = stream.read(buffer, 0, Math.min(buffer.length, available));
                offset = 0;
                if (length <= 0) throw new IOException("Wireless ADB helper stream ended");
            }
            int value = buffer[offset++] & 0xff;
            budget--;
            if (value != '\n') {
                line.write(value);
                if (line.size() > 256) throw new IOException("Unexpected idle helper data");
                continue;
            }
            String text = new String(line.toByteArray(), StandardCharsets.UTF_8);
            line.reset();
            if (text.endsWith("\r")) text = text.substring(0, text.length() - 1);
            if (!text.isEmpty() && !consumeTaskSignal(text))
                throw new IOException("Unexpected idle helper reply");
        }
    }

    void configureForeground(boolean events) throws Exception {
        if (foregroundEvents && !events) {
            notificationsReady = false;
            if (eventAttempted) request("WFG\tOFF", null);
            if (offline != null) offline.events(null);
            eventAttempted = false;
        }
        if (foregroundEvents != events) {
            eventRetryAt = 0;
            reportedEventStatus = -1;
        }
        foregroundEvents = events;

    }

    String foreground(WirelessAdbForegroundPolicy policy, boolean fresh) throws Exception {
        return foregroundForDisplay(-1, policy, fresh, false);
    }

    String foregroundForDisplay(int displayId, WirelessAdbForegroundPolicy policy,
                                boolean fresh, boolean eventOnly) throws Exception {
        String command = policy.command(fresh);
        if (command.isEmpty()) return "";
        String plain = displayId < 0 ? "T" : WadbDisplayCommand.foreground(displayId, false);
        if (!policy.events) return eventOnly ? "" : request(plain, null);
        long now = SystemClock.elapsedRealtime();
        if (now < eventRetryAt) return eventOnly ? "" : request(plain, null);

        if (offline != null && !eventAttempted)
            offline.events(() -> { Runnable signal = taskSignal; if (signal != null) signal.run(); });
        eventAttempted = true;
        String raw = request(displayId < 0 ? "WFG\t" + command
                : WadbDisplayCommand.eventForeground(displayId, command), null);
        WirelessAdbForegroundPolicy.EventReply reply =
                WirelessAdbForegroundPolicy.parseEventReply(raw);
        boolean usable = reply != null
                && !WirelessAdbForegroundPolicy.retryPlainStructured(reply.result);
        notificationsReady = usable && reply.active && policy.eager;
        int status = reply == null ? 0 : reply.active ? (usable ? 2 : 3) : 1;
        if (reportedEventStatus != status) {
            reportedEventStatus = status;
            android.util.Log.i("OnyxWadb", "Event protocol FG2 status="
                    + (status == 0 ? "unsupported or unframed reply" : status == 1
                        ? "listener unavailable" : status == 2 ? "listener active" : "listener query failed")
                    + " reply=" + (reply == null ? (raw.isEmpty() ? "(empty)" : raw) : reply.result));
        }
        if (reply == null || !reply.active || !usable)
            eventRetryAt = now + WirelessAdbForegroundPolicy.EVENT_RETRY_MS;
        // If the helper returned a valid fresh task even without a listener,
        // use it. Otherwise keep the proven plain structured path available.
        return usable ? reply.result : eventOnly ? "" : request(plain, null);
    }

    WirelessAdbHelperChannel(AdbStream stream, BooleanSupplier cancelled, java.net.Socket socket) {
        this.stream = stream;
        this.offline = null;
        this.socket = socket;
        this.cancelled = cancelled;
    }

    WirelessAdbHelperChannel(WadbOfflineClient offline, BooleanSupplier cancelled) {
        this.offline = offline;
        this.stream = null;
        this.socket = null;
        this.cancelled = cancelled;
    }
    boolean offline() { return offline != null; }
    boolean supportsMetricsLane() { return offline != null && offline.supportsMetricsLane(); }
    boolean supportsGpuDiscovery() { return offline != null && offline.supportsGpuDiscovery(); }
    int helperPid() { return offline == null ? -1 : offline.pid; }
    boolean offlineAlive() { return offline != null && offline.alive(); }
    String offlineScan(String command) throws Exception {
        if (offline == null) throw new IOException("No offline scan channel");
        return offline.scan(command);
    }
    void onDeath(Runnable callback) { if (offline != null) offline.onDeath(callback); }
    void idle() throws Exception {
        requireOwner();
        if (offline != null && eventAttempted) {
            offline.events(null);
            eventAttempted = false;
            notificationsReady = false;
            foregroundEvents = false;
            eventRetryAt = 0;
            reportedEventStatus = -1;
        }
    }

    String ping() throws Exception { return request("PING", null); }
    String foreground() throws Exception { return request("T", null); }

    String latency(String layer) throws Exception {
        if (!validLayer(layer)) throw new WadbRequestPolicy.LocalRejection("Invalid SurfaceFlinger layer");
        return request("L\t" + layer, null);
    }

    String layers() throws Exception { return heavy("S"); }

    String counter(String pkg) throws Exception {
        if (pkg == null || !pkg.matches("[A-Za-z0-9_.]{1,256}"))
            throw new WadbRequestPolicy.LocalRejection("Invalid counter package");
        return heavy("C\t" + pkg);
    }

    String metrics(String freq, String load, int bits) throws Exception {
        if (!validPath(freq) || !validPath(load)) throw new WadbRequestPolicy.LocalRejection("Invalid metric path");
        // Never run recursive GPU discovery on the shared telemetry stream.
        return metricRequest("M\t" + freq + "\t" + load + "\t\t0\t" + (bits & MetricMask.ALL_BITS));
    }

    String profiledMetrics(String spec) throws Exception {
        if (spec == null || spec.indexOf('\n') >= 0 || spec.indexOf('\r') >= 0
                || spec.indexOf('\t') >= 0 || spec.length() > 400000)
            throw new WadbRequestPolicy.LocalRejection("Invalid hardware profile");
        return metricRequest("P\t" + spec);
    }

    String probeRead(String path) throws Exception {
        if (!ProbePaths.isSafe(path)) throw new WadbRequestPolicy.LocalRejection("Invalid scan path");
        return request("WR\t" + path, null);
    }

    String probeList(String path) throws Exception {
        if (!ProbePaths.isSafe(path)) throw new WadbRequestPolicy.LocalRejection("Invalid scan directory");
        return request("WD\t" + path, null);
    }

    static boolean validPath(String path) {
        return path != null && (path.isEmpty() ||
                (path.length() <= 256 && (path.startsWith("/sys/") || GpuFrequency.allowedProc(path)) &&
                path.matches("[A-Za-z0-9_./,-]+") && !path.contains("..")));
    }

    String displayForeground(int id, boolean fallback) throws Exception {
        return request(WadbDisplayCommand.foreground(id, fallback), null);
    }

    String surfaceResolution(String query) throws Exception {
        if (!ResolutionQuery.valid(query))
            throw new WadbRequestPolicy.LocalRejection("Invalid surface query");
        return request(query, null);
    }

    String displayLayerStack(int id) throws Exception {
        return request(WadbDisplayCommand.stack(id), null);
    }

    String displayComposition(int stack, boolean direct) throws Exception {
        return request(WadbDisplayCommand.composition(stack, direct), null);
    }

    String foregroundFallback() throws Exception { return request("F", null); }
    String foregroundLegacy() throws Exception { return request("WF", null); }
    String legacyLayers() throws Exception { return request("WL", null); }
    String renderingHierarchy() throws Exception { return request("WHL", null); }
    String legacyLatency(String layer) throws Exception {
        if (!validLayer(layer)) throw new WadbRequestPolicy.LocalRejection("Invalid SurfaceFlinger layer");
        return request("WT\t" + layer, null);
    }
    String timeStats() throws Exception { return request("WTS", null); }
    String gfxInfo(String pkg) throws Exception {
        if (!GfxInfoFallback.validPackage(pkg))
            throw new WadbRequestPolicy.LocalRejection("Invalid gfxinfo package");
        return request("WG\t" + pkg, null);
    }
    String legacyCounter(String pkg) throws Exception {
        if (pkg == null || !pkg.matches("[A-Za-z0-9_.]{1,256}"))
            throw new WadbRequestPolicy.LocalRejection("Invalid counter package");
        return request("WC\t" + pkg, null);
    }

    // All helper commands are fixed or validated before framing.
    static boolean validLayer(String layer) {
        return layer != null && !layer.isEmpty() && layer.length() <= 4096
                && layer.indexOf('\n') < 0 && layer.indexOf('\r') < 0
                && layer.indexOf('\t') < 0 && layer.indexOf('\0') < 0;
    }

    private String heavy(String command) throws Exception {
        requireOwner();
        if (offline != null) return request("H\t" + command, null);
        String id = Long.toString(++requestId);
        String encoded = request("H\t" + id + "\t" + command, RootFpsReplyCodec.PREFIX + id + "\t");
        String decoded = RootFpsReplyCodec.decode(encoded);
        if (decoded == null) {
            close();
            throw new IOException("Malformed heavy FPS response");
        }
        return decoded.trim();
    }

    private void requireOwner() {
        if (Thread.currentThread() != owner)
            throw new IllegalStateException("Wireless ADB helper belongs to its worker");
    }

    private void checkCancelled() throws InterruptedException {
        if (Thread.currentThread().isInterrupted() || cancelled.getAsBoolean())
            throw new InterruptedException("Wireless ADB helper cancelled");
    }

    private void send(String command) throws Exception {
        byte[] bytes = (command + "\n").getBytes(StandardCharsets.UTF_8);
        stream.write(bytes, 0, bytes.length);
        stream.flush();
    }

    private String metricRequest(String command) throws Exception {
        if (!supportsMetricsLane()) return request(command, null);
        // The only off-owner request path. M/P construction and validation
        // happen above; no stream framing or event state is touched here.
        if (closed) throw new IOException("Wireless ADB helper closed");
        checkCancelled();
        return offline.read(command);
    }

    private String request(String command, String prefix) throws Exception {
        requireOwner();
        if (closed) throw new IOException("Wireless ADB helper closed");
        if (offline != null) { checkCancelled(); return offline.read(command); }
        try (WadbIoDeadline guard = new WadbIoDeadline(socket, TIMEOUT_MS, null)) {
            checkCancelled();
            send(command);
            String reply = readReply(prefix);
            guard.complete();
            return reply;
        } catch (Exception failure) {
            // Never reuse a stream with an unknown outstanding response.
            closeStream(false);
            throw failure;
        }
    }

    private String readReply(String prefix) throws Exception {
        long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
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
                if (length <= 0) throw new IOException("Wireless ADB helper stream ended");
            }
            while (offset < length) {
                int value = buffer[offset++] & 0xff;
                if (++bytes > MAX_REPLY) throw new IOException("Wireless ADB helper reply too large");
                if (value != '\n') {
                    line.write(value);
                    continue;
                }
                String text = new String(line.toByteArray(), StandardCharsets.UTF_8);
                line.reset();
                if (text.endsWith("\r")) text = text.substring(0, text.length() - 1);
                if (consumeTaskSignal(text)) continue;
                if (prefix != null) {
                    if (text.startsWith(prefix)) return text.substring(prefix.length());
                    if (!text.isEmpty()) throw new IOException("Unexpected heavy FPS reply");
                } else {
                    if (RootMetricsHelper.END_MARKER.equals(text)) return reply.toString().trim();
                    reply.append(text).append('\n');
                }
            }
        }
        throw new IOException("Wireless ADB helper reply deadline reached");
    }

    @Override public void close() {
        requireOwner();
        closeStream(true);
    }

    private void closeStream(boolean graceful) {
        if (closed) return;
        closed = true;
        if (offline != null) { offline.close(); return; }
        boolean interrupted = Thread.interrupted();
        try (WadbIoDeadline guard = new WadbIoDeadline(socket, 1000, null)) {
            try {
                if (graceful && !interrupted && !cancelled.getAsBoolean()) {
                    try { send("exit"); }
                    catch (Exception ignored) { /* closing stream also signals EOF */ }
                }
            } finally {
                try { stream.close(); }
                catch (Exception ignored) { /* connection owner also disconnects */ }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}
