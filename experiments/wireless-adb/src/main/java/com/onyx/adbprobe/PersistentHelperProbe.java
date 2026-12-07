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
    private static final int MAX_REPLY = 600 * 1024;
    private static final String FPS_PREFIX = "__ONYX_FPS_REPLY__\t";
    private static final String ERROR_PREFIX = "__ONYX_BINDER_ERROR__:";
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
                       BooleanSupplier cancelled, Consumer<String> report, boolean fps) throws Exception {
        return test(manager, apk, pid, ticks, cancelled, report, fps, null, 180000, null);
    }

    static String test(AbsAdbConnectionManager manager, String apk, int pid, long ticks,
                       BooleanSupplier cancelled, Consumer<String> report, boolean fps,
                       Consumer<String> liveDisplay, long durationMs, LiveTelemetry telemetry) throws Exception {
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
            if (fps) {
                String result = liveDisplay == null ? testFps(channel, report)
                        : testLiveFps(channel, report, liveDisplay, durationMs, telemetry);
                channel.send("exit");
                return result + "\nExit sent; ADB stream closed by client.";
            }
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

    private static String testFps(Channel channel, Consumer<String> report) throws Exception {
        report.accept("Switch to a running game now. Waiting for a foreground app other than the probe.");
        long switchStart = SystemClock.elapsedRealtime();
        long notBefore = switchStart + 5000;
        long deadline = switchStart + 25000;
        long largestGap = 0;
        long previousWake = SystemClock.elapsedRealtime();
        while (SystemClock.elapsedRealtime() < notBefore) {
            channel.checkCancelled();
            Thread.sleep(100);
            long now = SystemClock.elapsedRealtime();
            largestGap = Math.max(largestGap, now - previousWake);
            previousWake = now;
        }
        report.accept("Countdown wall time: " + (SystemClock.elapsedRealtime() - switchStart)
                + " ms; largest worker wake gap: " + largestGap + " ms.");
        String pkg = null;
        String previous = null;
        while (SystemClock.elapsedRealtime() < deadline) {
            channel.checkCancelled();
            String current = channel.request("T");
            if (current.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")
                    && !current.equals("com.onyx.adbprobe")
                    && !current.equals("com.android.systemui")
                    && !current.equals("com.android.settings")
                    && !current.toLowerCase(Locale.ROOT).contains("launcher")) {
                if (current.equals(previous)) {
                    pkg = current;
                    break;
                }
                previous = current;
            } else {
                previous = null;
            }
            Thread.sleep(300);
        }
        if (pkg == null) throw new IOException("No non-probe foreground app detected within 25 seconds. Check foreground service and switch to the game.");
        report.accept("Foreground target acquired after " + (SystemClock.elapsedRealtime() - switchStart) + " ms.");
        report.accept("Target foreground: " + pkg);
        long listStart = SystemClock.elapsedRealtimeNanos();
        String layers = channel.heavy("S");
        long listTime = SystemClock.elapsedRealtimeNanos() - listStart;
        if (layers.startsWith(ERROR_PREFIX))
            return "Direct layer list unavailable: " + layers;
        java.util.LinkedHashSet<String> candidates = candidates(layers, pkg);
        report.accept("Direct layer list: " + ms(listTime) + " ms; matching layers: " + candidates.size());
        String chosen = null;
        int bestRows = 0, tried = 0;
        for (String layer : candidates) {
            if (++tried > 12) break;
            String raw = channel.request("L\t" + layer);
            int rows = timestamps(raw).size();
            if (rows > bestRows) { bestRows = rows; chosen = layer; }
            if (rows >= 8) break;
        }
        StringBuilder output = new StringBuilder("FPS helper test finished.")
                .append("\nTarget: ").append(pkg)
                .append("\nLayer list: ").append(ms(listTime)).append(" ms")
                .append("\nMatching layers: ").append(candidates.size());
        if (chosen == null) {
            output.append("\nBLAST latency: no valid presented timestamps found.");
        } else {
            report.accept("Selected layer: " + chosen);
            long[] times = new long[10];
            int valid = 0;
            long first = -1, last = -1;
            java.util.TreeSet<Long> observed = new java.util.TreeSet<>();
            for (int i = 0; i < times.length; i++) {
                channel.checkCancelled();
                long start = SystemClock.elapsedRealtimeNanos();
                java.util.TreeSet<Long> rows = timestamps(channel.request("L\t" + chosen));
                times[i] = SystemClock.elapsedRealtimeNanos() - start;
                if (!rows.isEmpty()) {
                    valid++;
                    if (first < 0) first = rows.last();
                    last = rows.last();
                    for (long value : rows) if (value >= first) observed.add(value);
                }
                if (i + 1 < times.length) Thread.sleep(200);
            }
            output.append("\nBLAST layer: ").append(chosen)
                    .append("\nLatency reads x10: ").append(summary(times))
                    .append("\nValid timestamp replies: ").append(valid).append("/10")
                    .append("\nNew unique presentations: ").append(Math.max(0, observed.size() - 1));
            if (last > first && observed.size() >= 2) {
                output.append("\nObserved presentation rate (diagnostic): ")
                        .append(String.format(Locale.US, "%.1f FPS", (observed.size() - 1) * 1e9 / (last - first)));
            } else output.append("\nPresentation timestamps did not advance.");
        }
        long counterStart = SystemClock.elapsedRealtimeNanos();
        String before = channel.heavy("C\t" + pkg);
        long counterFirst = SystemClock.elapsedRealtimeNanos() - counterStart;
        Thread.sleep(1000);
        counterStart = SystemClock.elapsedRealtimeNanos();
        String after = channel.heavy("C\t" + pkg);
        long counterSecond = SystemClock.elapsedRealtimeNanos() - counterStart;
        output.append("\nCounter reads: ").append(ms(counterFirst)).append(" / ").append(ms(counterSecond)).append(" ms");
        try {
            String[] first = before.split("\\n", 2), second = after.split("\\n", 2);
            if (first.length != 2 || second.length != 2 || !first[1].equals(second[1]))
                throw new IOException("Counter unavailable or layer changed");
            long low = Long.parseLong(first[0]), high = Long.parseLong(second[0]);
            if (low < 0 || high < low) throw new IOException("Counter reset");
            output.append("\nCounter layer: ").append(first[1])
                    .append("\nFrame counter: ").append(low).append(" -> ").append(high)
                    .append(" (delta ").append(high - low).append(")");
        } catch (Exception unavailable) {
            String reason = before.startsWith(ERROR_PREFIX) ? before : after.startsWith(ERROR_PREFIX) ? after : unavailable.getMessage();
            output.append("\nFrame counter unavailable: ").append(reason);
        }
        String finalPkg = channel.request("T");
        output.append("\nForeground remained target at end: ").append(pkg.equals(finalPkg) ? "yes" : "no (" + finalPkg + ")");
        output.append("\nSampling finished ").append(SystemClock.elapsedRealtime() - switchStart).append(" ms after switch prompt.");
        if (!pkg.equals(finalPkg)) output.append("\nTarget changed; treat FPS results as inconclusive.");
        return output.toString();
    }

    private static java.util.LinkedHashSet<String> candidates(String layers, String pkg) {
        java.util.LinkedHashSet<String> candidates = new java.util.LinkedHashSet<>();
        for (String type : new String[]{"SurfaceView", "VRI-", ""}) {
            for (String raw : layers.split("\\r?\\n")) {
                if (!raw.contains(pkg) || !raw.contains(type) || raw.contains("InputSink")
                        || raw.contains("leash") || raw.contains("Bounds")) continue;
                String name = raw.trim();
                if (name.startsWith("RequestedLayerState{")) {
                    int end = name.indexOf(" parentId=");
                    if (end > 20) name = name.substring("RequestedLayerState{".length(), end).trim();
                }
                if (name.length() <= 512 && !name.startsWith("-")
                        && name.matches("[A-Za-z0-9_ .:/()\\[\\]{}#@+\\-=,]+")) candidates.add(name);
            }
        }
        return candidates;
    }

    private static boolean validTarget(String pkg) {
        return pkg.matches("[A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+")
                && !pkg.equals("com.onyx.adbprobe") && !pkg.equals("com.android.systemui")
                && !pkg.equals("com.android.settings");
    }

    /** Bounded diagnostic: no production FPS estimator or counter fallback yet. */
    private static int layerRank(String name) {
        return name.contains("SurfaceView") && name.contains("BLAST") ? 3
                : name.contains("SurfaceView") ? 2 : name.contains("ChromeChildSurface") ? 1 : 0;
    }

    interface LiveChannel {
        void checkCancelled() throws InterruptedException;
        String request(String command) throws Exception;
        String heavy(String command) throws Exception;
        default long taskEvents() { return 0; }
        default boolean listenerActive() { return false; }
        default boolean interactive() { return true; }
        default String diagnostics() throws Exception { return ""; }
        default void awaitTick(long delay, long seen) throws InterruptedException { if (delay > 0) Thread.sleep(delay); }
        default String verifyForeground() throws Exception { return request("T"); }
    }

    private static String testLiveFps(Channel channel, Consumer<String> report,
                                      Consumer<String> display, long durationMs,
                                      LiveTelemetry telemetry) throws Exception {
        return testLiveFps(channel, report, display, durationMs, telemetry, null);
    }

    static String testLiveFps(LiveChannel channel, Consumer<String> report,
                                      Consumer<String> display, long durationMs,
                                      LiveTelemetry telemetry, BooleanSupplier offlineState) throws Exception {
        final long intervalMs = 250;
        final long deadline = SystemClock.elapsedRealtime() + durationMs;
        if (telemetry != null && offlineState == null) {
            display.accept("WADB · Checking GPU");
            for (int i = 0; i < telemetry.gpuProbeCount() && telemetry.needsGpuDiscovery(); i++) {
                channel.checkCancelled();
                long probeStart = SystemClock.elapsedRealtimeNanos();
                String raw = channel.request(telemetry.gpuProbeCommand(i));
                report.accept(telemetry.acceptGpuProbe(raw) + "; "
                        + ms(SystemClock.elapsedRealtimeNanos() - probeStart) + " ms");
            }
            report.accept(telemetry.gpuSources());
        }
        final long start = SystemClock.elapsedRealtime();
        long next = start, previous = start, maxGap = 0, nextReport = start + 10000;
        long nextDiscovery = start, lastAdvance = start, latencySum = 0, latencyMax = 0;
        long nextFg = start, nextMetrics = start, metricsSum = 0, metricsMax = 0;
        int polls = 0, reads = 0, valid = 0, switches = 0, resets = 0, reports = 0;
        int metricReads = 0, metricValid = 0, discoveries = 0, cacheHits = 0;
        String pkg = "", layer = null, latest = "-- FPS", metrics = "";
        java.util.LinkedHashMap<String,String> cache = new java.util.LinkedHashMap<>(16, .75f, true);
        LiveFpsWindow window = new LiveFpsWindow();
        boolean offline = false, interactive = channel.interactive();
        int screenOffs = 0, screenOns = 0, screenOffMetrics = 0, resumedWindows = 0, longGaps = 0;
        int recoveredOverruns = 0;
        boolean verifyAfterGap = false;
        int offlineWindows = 0, offlineMetrics = 0, offlineTransitions = 0;
        long seenEvents = channel.taskEvents(), offlineEvents = 0, eventRefreshes = 0;
        display.accept("WADB · -- FPS");
        report.accept("Live FPS + telemetry test started: " + durationMs / 1000
                + " seconds; FPS 250 ms, foreground 500 ms, metrics 1000 ms.");
        while (SystemClock.elapsedRealtime() < deadline) {
            channel.checkCancelled();
            try {
            long now = SystemClock.elapsedRealtime();
            if (now < next) channel.awaitTick(next - now, seenEvents);
            now = SystemClock.elapsedRealtime();
            if (now >= deadline) break;
            long loopGap = now - previous;
            maxGap = Math.max(maxGap, loopGap);
            previous = now;
            if (offlineState != null) {
                boolean screenNow = channel.interactive();
                if (screenNow != interactive || loopGap > 750) {
                    if (screenNow != interactive) {
                        if (screenNow) screenOns++; else screenOffs++;
                        report.accept("Screen interactive=" + screenNow + "; reset FPS history");
                    }
                    if (loopGap > 750) {
                        longGaps++;
                        report.accept("Sampling gap=" + loopGap + " ms; reset FPS history");
                        verifyAfterGap = true;
                        if (telemetry != null) telemetry.resetCpuBaseline();
                        metrics = "";
                    }
                    interactive = screenNow;
                    pkg = "";
                    layer = null;
                    window.reset();
                    latest = "-- FPS";
                    nextFg = nextDiscovery = 0;
                    display.accept("WADB Binder · -- FPS" + metrics);
                }
            }
            next = now + intervalMs;
            if (offlineState != null) {
                boolean currentOffline = offlineState.getAsBoolean();
                if (currentOffline != offline) {
                    offline = currentOffline;
                    window.reset();
                    latest = "-- FPS";
                    report.accept("Verified offline state=" + offline + "; frame history reset");
                }
            }
            if (verifyAfterGap) {
                report.accept("Resume identity verified: " + channel.diagnostics());
                if (interactive) {
                    // Force renewal of the production listener's expired lease.
                    channel.verifyForeground();
                    nextFg = 0;
                }
                verifyAfterGap = false;
            }
            long eventCount = channel.taskEvents();
            boolean signalled = eventCount != seenEvents;
            if (signalled) {
                if (offline) offlineEvents += eventCount - seenEvents;
                seenEvents = eventCount;
                eventRefreshes++;
            }
            if (interactive && (now >= nextFg || signalled)) {
                nextFg = now + 500;
                polls++;
                String current = signalled || !channel.listenerActive()
                        ? channel.verifyForeground() : channel.request("T");
                if (!validTarget(current)) current = "";
                if (!current.equals(pkg)) {
                    pkg = current;
                    switches++;
                    if (offline) offlineTransitions++;
                    layer = null;
                    window.reset();
                    nextDiscovery = now;
                    latest = "-- FPS";
                    report.accept("Live target: " + (pkg.isEmpty() ? "(no eligible app)" : pkg));
                    if (offlineState != null) display.accept("WADB Binder · -- FPS" + metrics);
                    String cached = cache.get(pkg);
                    if (cached != null) {
                        if (offlineState != null) report.accept("Validating cached layer: " + cached);
                        java.util.TreeSet<Long> rows = timestamps(channel.request("L\t" + cached));
                        // Only reuse a recent presentation ring, not a stale window ID.
                        long age = rows.isEmpty() ? Long.MAX_VALUE : System.nanoTime() - rows.last();
                        if (age >= 0 && age <= 500000000L && pkg.equals(channel.verifyForeground())) {
                            polls++;
                            layer = cached;
                            cacheHits++;
                            lastAdvance = SystemClock.elapsedRealtime();
                            nextDiscovery = now + 1500;
                            report.accept("Live cached layer: " + layer);
                        } else cache.remove(pkg);
                    }
                }
            }
            if (interactive && !pkg.isEmpty() && now >= nextDiscovery && (layer == null || layerRank(layer) < 2)) {
                nextDiscovery = now + 1500;
                discoveries++;
                if (offlineState != null && layer == null) report.accept("Discovering layers for " + pkg);
                String list = channel.heavy("S");
                if (!list.startsWith(ERROR_PREFIX)) {
                    String chosen = null;
                    long newest = 0;
                    int tried = 0;
                    for (String candidate : candidates(list, pkg)) {
                        if (++tried > 8) break;
                        channel.checkCancelled();
                        if (offlineState != null && layer == null) android.util.Log.d("OnyxWadbOffline", "Testing candidate " + candidate);
                        java.util.TreeSet<Long> rows = timestamps(channel.request("L\t" + candidate));
                        if (rows.isEmpty()) continue;
                        long stamp = rows.last();
                        long age = System.nanoTime() - stamp;
                        // Use rank only for a recently presented surface. Otherwise
                        // use the freshest candidate and revalidate on later polls.
                        if (chosen == null || (age >= 0 && age <= 500000000L
                                && layerRank(candidate) > layerRank(chosen))
                                || (layerRank(candidate) == layerRank(chosen) && stamp > newest)
                                || (stamp > newest && stamp - newest > 500000000L)) {
                            chosen = candidate;
                            newest = stamp;
                        }
                    }
                    if (chosen != null) {
                        polls++;
                        if (!pkg.equals(channel.verifyForeground())) {
                            pkg = "";
                            layer = null;
                            window.reset();
                            latest = "-- FPS";
                            nextFg = 0;
                        } else if (!chosen.equals(layer)) {
                            layer = chosen;
                            window.reset();
                            latest = "-- FPS";
                            lastAdvance = SystemClock.elapsedRealtime();
                            cache.put(pkg, layer);
                            if (cache.size() > 8) cache.remove(cache.keySet().iterator().next());
                            report.accept("Live layer: " + layer);
                        }
                    }
                }
            }
            if (layer != null) {
                long before = SystemClock.elapsedRealtimeNanos();
                java.util.TreeSet<Long> rows = timestamps(channel.request("L\t" + layer));
                long took = SystemClock.elapsedRealtimeNanos() - before;
                reads++;
                latencySum += took;
                latencyMax = Math.max(latencyMax, took);
                if (!rows.isEmpty()) valid++;
                long received = SystemClock.elapsedRealtime();
                LiveFpsWindow.Result result = window.accept(rows, received);
                if (result.advanced) lastAdvance = received;
                if (result.reset) { resets++; latest = "-- FPS"; }
                if (result.fps >= 0) {
                    polls++;
                    nextFg = received + 500;
                    if (pkg.equals(channel.verifyForeground())) {
                        latest = offlineState == null ? String.format(Locale.US, "%.1f FPS", result.fps)
                                : String.format(Locale.US, "%.1f FPS · %.2f ms", result.fps, result.intervalMs);
                        if (offline && result.intervalMs > 0) {
                            offlineWindows++;
                            if (screenOns > 0) resumedWindows++;
                        }
                        reports++;
                    } else {
                        pkg = "";
                        layer = null;
                        window.reset();
                        latest = "-- FPS";
                        nextFg = 0;
                    }
                }
                if (layer != null && (rows.isEmpty() || received - lastAdvance >= 2000)) {
                    cache.remove(pkg);
                    layer = null;
                    window.reset();
                    nextDiscovery = received + 500;
                    latest = "-- FPS";
                }
            }
            now = SystemClock.elapsedRealtime();
            if (telemetry != null && now >= nextMetrics) {
                nextMetrics = now + 1000;
                long before = SystemClock.elapsedRealtimeNanos();
                String raw = channel.request(telemetry.command());
                long took = SystemClock.elapsedRealtimeNanos() - before;
                metricReads++;
                metricsSum += took;
                metricsMax = Math.max(metricsMax, took);
                if (took > 100000000L)
                    report.accept("Slow metrics request: " + ms(took) + " ms");
                boolean complete = raw.contains("__PROC_STAT__") && raw.contains("__END__");
                if (complete) { metricValid++; if (offline) { offlineMetrics++; if (!interactive) screenOffMetrics++; } }
                metrics = telemetry.read(raw);
            }
            display.accept((offlineState == null ? "WADB · " : "WADB Binder · ") + latest + metrics);
            now = SystemClock.elapsedRealtime();
            if (now >= nextReport) {
                String health = offlineState == null ? "" : channel.diagnostics();
                report.accept("Live heartbeat: " + (now - start) + " ms; target="
                        + (pkg.isEmpty() ? "(none)" : pkg) + "; " + latest + "; latency replies="
                        + valid + "/" + reads + "; metrics replies=" + metricValid + "/" + metricReads
                        + (offlineState == null ? "" : "; offline=" + offline + "; offline FPS windows=" + offlineWindows + "; offline metrics=" + offlineMetrics)
                        + (offlineState == null ? "" : "; task signals=" + seenEvents
                                + "; offline signals=" + offlineEvents + "; event refreshes=" + eventRefreshes
                                + "; offline transitions=" + offlineTransitions + "; listener=" + channel.listenerActive())
                        + (offlineState == null ? "" : "; interactive=" + interactive
                                + "; screenOffMetrics=" + screenOffMetrics + "; resumedWindows=" + resumedWindows
                                + "; " + health)
                        + "; max loop gap=" + maxGap + " ms; " + metrics.replace('\n', ' '));
                nextReport = now + 10000;
            }
            } catch (OfflineRequestLane.SchedulingGap gap) {
                if (offlineState == null) throw gap;
                recoveredOverruns++;
                maxGap = Math.max(maxGap, gap.elapsed);
                report.accept("Sampling interrupted: " + gap.getMessage()
                        + "; existing request drained; verify original helper before resuming");
                pkg = "";
                layer = null;
                cache.clear();
                window.reset();
                latest = "-- FPS";
                metrics = "";
                if (telemetry != null) telemetry.resetCpuBaseline();
                nextFg = nextDiscovery = nextMetrics = next = 0;
                verifyAfterGap = true;
                display.accept("WADB Binder · Resuming");
            }
        }
        return "Live FPS + telemetry test finished."
                + "\nDuration: " + (SystemClock.elapsedRealtime() - start) + " ms"
                + "\nForeground requests: " + polls + "; target transitions: " + switches
                + "\nValid latency replies: " + valid + "/" + reads
                + "\nFPS updates: " + reports + "; history resets: " + resets
                + "\nLayer discoveries: " + discoveries + "; cache hits: " + cacheHits
                + "\nLatency query average/max: " + (reads == 0 ? "unavailable"
                        : ms(latencySum / reads) + " / " + ms(latencyMax) + " ms")
                + "\nMetrics replies: " + metricValid + "/" + metricReads
                + "\nMetrics average/max: " + (metricReads == 0 ? "unavailable"
                        : ms(metricsSum / metricReads) + " / " + ms(metricsMax) + " ms")
                + "\nLargest loop gap: " + maxGap + " ms"
                + "\nLast reading: " + latest + metrics
                + (offlineState == null ? "" : "\nVerified offline FPS/frametime windows: " + offlineWindows
                        + "; offline metrics: " + offlineMetrics + "\n"
                        + (offlineWindows >= 5 && offlineMetrics > 0 ? "OFFLINE FPS / FRAMETIME PASS"
                                : "INCONCLUSIVE: insufficient offline presentation data")
                        + "\nTask signals: " + seenEvents + "; offline signals: " + offlineEvents
                        + "; event-triggered refreshes: " + eventRefreshes
                        + "; offline target transitions: " + offlineTransitions
                        + "; listener active at end: " + channel.listenerActive()
                        + "\nScreen off/on observations: " + screenOffs + "/" + screenOns
                        + "; offline screen-off metrics: " + screenOffMetrics
                        + "; offline FPS windows after screen on: " + resumedWindows
                        + "; gaps over 750 ms: " + longGaps
                        + "; drained request overruns: " + recoveredOverruns
                        + "\nFinal identity/heap: " + channel.diagnostics()
                        + "\n" + (offlineEvents >= 2 && offlineTransitions >= 2
                                ? "OFFLINE TASK EVENTS PASS"
                                : "INCONCLUSIVE: insufficient offline task events/transitions"));
    }

    private static java.util.TreeSet<Long> timestamps(String raw) {
        java.util.TreeSet<Long> values = new java.util.TreeSet<>();
        if (raw == null || raw.startsWith(ERROR_PREFIX)) return values;
        String[] lines = raw.trim().split("\\r?\\n");
        if (lines.length < 2) return values;
        try {
            long refresh = Long.parseLong(lines[0].trim());
            if (refresh < 1000000 || refresh > 100000000) return values;
            for (int i = 1; i < lines.length; i++) {
                String[] fields = lines[i].trim().split("\\s+");
                if (fields.length != 3) continue;
                long present = Long.parseLong(fields[1]);
                if (present > 0 && present < Long.MAX_VALUE / 2) values.add(present);
            }
        } catch (NumberFormatException invalid) { values.clear(); }
        return values;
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

    private static final class Channel implements LiveChannel {
        private final AdbStream stream;
        private final BooleanSupplier cancelled;
        private final byte[] buffer = new byte[4096];
        private final ByteArrayOutputStream line = new ByteArrayOutputStream();
        private int offset, length;
        private long requestId;

        Channel(AdbStream stream, BooleanSupplier cancelled) {
            this.stream = stream;
            this.cancelled = cancelled;
        }

        @Override public void checkCancelled() throws InterruptedException {
            if (cancelled.getAsBoolean() || Thread.currentThread().isInterrupted())
                throw new InterruptedException("Helper test cancelled");
        }

        void send(String command) throws Exception {
            checkCancelled();
            byte[] data = (command + "\n").getBytes(StandardCharsets.UTF_8);
            stream.write(data, 0, data.length);
            stream.flush();
        }

        @Override public String heavy(String command) throws Exception {
            String id = Long.toString(++requestId);
            send("H\t" + id + "\t" + command);
            String encoded = readReply(command, FPS_PREFIX + id + "\t");
            byte[] decoded;
            try { decoded = java.util.Base64.getDecoder().decode(encoded); }
            catch (IllegalArgumentException invalid) { throw new IOException("Malformed heavy FPS reply", invalid); }
            if (decoded.length > 400 * 1024) throw new IOException("Heavy FPS reply exceeds size limit");
            return new String(decoded, StandardCharsets.UTF_8).trim();
        }

        @Override public String request(String command) throws Exception {
            send(command);
            return readReply(command, null);
        }

        private String readReply(String command, String prefix) throws Exception {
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
                        if (prefix != null) {
                            if (text.startsWith(prefix)) return text.substring(prefix.length());
                            if (!text.isEmpty()) throw new IOException("Unexpected heavy FPS reply framing");
                        } else {
                            if (END.equals(text)) return reply.toString().trim();
                            reply.append(text).append('\n');
                        }
                    } else {
                        line.write(value);
                    }
                }
            }
            throw new IOException("Helper reply deadline reached for " + command.charAt(0));
        }
    }
}
