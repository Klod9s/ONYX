package com.onyx.perfmonitor;

import java.io.BufferedReader;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/**
 * Tiny root-side process: {@code su -c app_process ... RootMetricsHelper}.
 *
 * It reuses {@link ShizukuShellService}'s in-process sysfs reader, so a metrics
 * sample costs a handful of direct file reads instead of a shell script that
 * forks one process per value. Protocol (one request per line on stdin):
 *   PING                               -> "OK"
 *   M\t<gpuFreq>\t<gpuLoad>\t<mali>\t<0|1> -> same marker text as readMetrics()
 *   P\t<profile spec>                  -> same marker text, reading only the nodes
 *                                         of a saved hardware path profile
 *   F                                  -> foreground window package via Binder dump
 *   T                                  -> foreground task package via structured Binder
 *   E                                  -> task-event cache with structured refresh
 *   Q                                  -> same cache plus asynchronous task-change notifications
 *   L\t<layer>                         -> SurfaceFlinger latency via Binder dump
 * Every reply is followed by a line holding {@link #END_MARKER}. The process
 * exits on EOF (the app closed the pipe or died) or on "exit".
 */
public final class RootMetricsHelper {
    static final String END_MARKER = "__ONYX_HELPER_END__";
    static final String TASK_CHANGED_MARKER = "__ONYX_TASK_CHANGED__";
    static final String FOREGROUND_REPLY = "__ONYX_FG_REPLY__\t";
    private static final java.util.regex.Pattern WFG_CMD_PATTERN =
            java.util.regex.Pattern.compile("W[EQVW]");
    private static final java.util.regex.Pattern DIGITS_19_PATTERN =
            java.util.regex.Pattern.compile("[0-9]{1,19}");
    private static final java.util.regex.Pattern DIGITS_PATTERN =
            java.util.regex.Pattern.compile("[0-9]+");
    private static final java.util.regex.Pattern FG_CMD_PATTERN =
            java.util.regex.Pattern.compile("[FTEQVW]|D:[0-9]{1,10}:[FTEQVWAR]");
    private static final java.util.regex.Pattern DISPLAY_FG_CMD_PATTERN =
            java.util.regex.Pattern.compile("D:[0-9]{1,10}:[FTEQVWAR]");
    private static final java.util.regex.Pattern COMPONENT_PATTERN =
            java.util.regex.Pattern.compile("([A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+)/[A-Za-z0-9_.$]+");
    private static final java.util.regex.Pattern PACKAGE_NAME_PATTERN =
            java.util.regex.Pattern.compile("[A-Za-z0-9_.]{1,256}");

    private RootMetricsHelper() {
    }

    public static void main(String[] args) {
        try {
            if (args == null || args.length != 2) {
                exitHelper("missing Root owner identity");
                return;
            }
            int ownerPid = Integer.parseInt(args[0]);
            long ownerStart = Long.parseLong(args[1]);
            if (!HelperProcessIdentity.matches(ownerPid, ownerStart)) {
                exitHelper("Root owner missing at startup");
                return;
            }
            startOwnerWatchdog(ownerPid, ownerStart);
            PrintStream out = new PrintStream(
                    new FileOutputStream(FileDescriptor.out), false, "UTF-8");
            BufferedReader in = new BufferedReader(
                    new InputStreamReader(System.in, StandardCharsets.UTF_8));
            ShizukuShellService service = new ShizukuShellService(false);
            IOnyxTaskChangeCallback taskCallback = new IOnyxTaskChangeCallback.Stub() {
                @Override public void onTaskChanged() {
                    synchronized (out) {
                        out.println(TASK_CHANGED_MARKER);
                        out.flush();
                    }
                }
            };

            // Foreground Binder can block for its full timeout. Keep it off the
            // metrics/FPS command loop, without another privileged process or queue.
            java.util.concurrent.ThreadPoolExecutor foreground = new java.util.concurrent.ThreadPoolExecutor(
                    0, 1, 15, java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.SynchronousQueue<>(), task -> {
                        Thread worker = new Thread(task, "OnyxRootForeground");
                        worker.setDaemon(true);
                        return worker;
                    });
            // Full SF dumps and lists have their own bounded worker and Binder
            // dump instance, so neither metrics nor normal latency holds their lock.
            SurfaceFlingerBinderDump heavyDump = new SurfaceFlingerBinderDump();
            java.util.concurrent.ThreadPoolExecutor heavyFps = new java.util.concurrent.ThreadPoolExecutor(
                    0, 1, 15, java.util.concurrent.TimeUnit.SECONDS,
                    new java.util.concurrent.SynchronousQueue<>(), task -> {
                        Thread worker = new Thread(task, "OnyxRootHeavyFps");
                        worker.setDaemon(true);
                        return worker;
                    });
            // Only WADB legacy fallbacks use this lane; direct reads and Root's
            // existing dispatchers retain their fast paths.
            WadbLegacyQuery legacyQuery = new WadbLegacyQuery();
            String line;
            while ((line = in.readLine()) != null) {
                if (line.equalsIgnoreCase("exit")) break;
                // A versioned event command goes directly through this dispatcher.
                // Always frame an explicit status, even when the listener fails.
                if (line.startsWith("WFG\t")) {
                    String command = line.substring(4);
                    String result;
                    try {
                        if ("OFF".equals(command)) {
                            service.getForegroundPackageStructured();
                            result = WirelessAdbForegroundPolicy.eventReply(false, "OK");
                        } else if (WFG_CMD_PATTERN.matcher(command).matches()) {
                            String pkg = service.getWadbForegroundPackage(taskCallback,
                                    "WQ".equals(command) || "WW".equals(command),
                                    "WV".equals(command) || "WW".equals(command));
                            result = WirelessAdbForegroundPolicy.eventReply(
                                    service.wadbListenerActive(), pkg);
                        } else {
                            result = WirelessAdbForegroundPolicy.eventReply(false,
                                    ExperimentalLatencyTransport.ERROR_PREFIX + "invalid event command");
                        }
                    } catch (Throwable failure) {
                        android.util.Log.w("OnyxTaskEvents", "WADB event dispatcher failed", failure);
                        result = WirelessAdbForegroundPolicy.eventReply(false,
                                ExperimentalLatencyTransport.ERROR_PREFIX + failure.getClass().getSimpleName());
                    }
                    synchronized (out) {
                        out.print(result + "\n" + END_MARKER + "\n");
                        out.flush();
                    }
                    continue;
                }
                if (line.startsWith("H\t")) {
                    String[] request = line.split("\\t", 3);
                    if (request.length != 3 || !DIGITS_19_PATTERN.matcher(request[1]).matches()) continue;
                    final String id = request[1], command = request[2];
                    if (!RootFpsReplyCodec.validCommand(command)) {
                        writeHeavyFps(out, id, ExperimentalLatencyTransport.ERROR_PREFIX + "invalid command");
                        continue;
                    }
                    try {
                        heavyFps.execute(() -> {
                            String reply;
                            try {
                                reply = command.equals("S") ? heavyDump.layers()
                                        : command.startsWith("D\t")
                                        ? heavyDump.displayComposition(Integer.parseInt(command.substring(2)))
                                        : heavyDump.counter(command.substring(2));
                            } catch (Exception | LinkageError error) {
                                reply = ExperimentalLatencyTransport.ERROR_PREFIX + error.getClass().getSimpleName();
                            }
                            writeHeavyFps(out, id, reply);
                        });
                    } catch (java.util.concurrent.RejectedExecutionException busy) {
                        writeHeavyFps(out, id, ExperimentalLatencyTransport.ERROR_PREFIX
                                + "previous heavy FPS query still busy");
                    }
                    continue;
                }
                if (line.startsWith("G\t")) {
                    String[] request = line.split("\\t", 3);
                    if (request.length != 3 || !DIGITS_PATTERN.matcher(request[1]).matches()) continue;
                    final String id = request[1], command = request[2];
                    if (!FG_CMD_PATTERN.matcher(command).matches()) {
                        writeForeground(out, id, "");
                        continue;
                    }
                    try {
                        foreground.execute(() -> writeForeground(out, id,
                                handle(service, command, taskCallback)));
                    } catch (java.util.concurrent.RejectedExecutionException busy) {
                        writeForeground(out, id, ExperimentalLatencyTransport.ERROR_PREFIX
                                + "previous foreground helper query still busy");
                    }
                    continue;
                }
                final String request = line;
                String reply = WadbLegacyQuery.handles(request)
                        ? legacyQuery.read(() -> handle(service, request, taskCallback))
                        : handle(service, request, taskCallback);
                // Notification records are emitted only between complete replies.
                synchronized (out) {
                    out.print(reply == null ? "" : reply);
                    out.print("\n" + END_MARKER + "\n");
                    out.flush();
                }
            }
        } catch (Throwable ignored) {
            // Falls through to exit; the app falls back to its shell reader.
        }
        exitHelper("Root input closed or exit requested");
    }

    private static void exitHelper(String reason) {
        android.util.Log.i("OnyxHelperLifecycle", reason + " pid=" + android.os.Process.myPid());
        System.exit(0);
    }

    private static void startOwnerWatchdog(int ownerPid, long ownerStart) {
        Thread watchdog = new Thread(() -> {
            // Poll only errors/hangups, never consume commands or wake for data.
            android.system.StructPollfd input = new android.system.StructPollfd();
            input.fd = FileDescriptor.in;
            input.events = 0;
            android.system.StructPollfd output = new android.system.StructPollfd();
            output.fd = FileDescriptor.out;
            output.events = 0;
            android.system.StructPollfd[] pipes = {input, output};
            int broken = android.system.OsConstants.POLLHUP
                    | android.system.OsConstants.POLLERR | android.system.OsConstants.POLLNVAL;
            boolean pollSupported = true;
            while (true) {
                if (!HelperProcessIdentity.matches(ownerPid, ownerStart)) {
                    exitHelper("Root owner died or changed identity");
                    return;
                }
                try {
                    if (pollSupported) {
                        android.system.Os.poll(pipes, 3000);
                        if (((input.revents | output.revents) & broken) != 0) {
                            exitHelper("Root communication pipe closed");
                            return;
                        }
                    } else {
                        Thread.sleep(3000);
                    }
                } catch (android.system.ErrnoException failure) {
                    // Unusual su descriptors must not disable the identity check.
                    pollSupported = false;
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    exitHelper("Root watchdog interrupted");
                    return;
                }
            }
        }, "OnyxRootOwner");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    private static void writeHeavyFps(PrintStream out, String id, String reply) {
        // Encode outside the output lock. Only the bounded framed reply is
        // serialized with normal telemetry; the actual SF dump never is.
        String record = RootFpsReplyCodec.PREFIX + id + "\t" + RootFpsReplyCodec.encode(reply);
        synchronized (out) {
            out.println(record);
            out.flush();
        }
    }

    private static void writeForeground(PrintStream out, String id, String reply) {
        // Foreground replies are single-line package names or error reasons.
        String value = reply == null ? "" : reply.replace('\n', ' ').replace('\r', ' ');
        synchronized (out) {
            out.println(FOREGROUND_REPLY + id + "\t" + value);
            out.flush();
        }
    }

    static String firstForegroundComponent(String raw) {
        if (raw == null) return "";
        java.util.regex.Matcher m = COMPONENT_PATTERN.matcher(raw);
        while (m.find()) {
            String pkg = m.group(1);
            if (!"com.android.systemui".equals(pkg)) return pkg;
        }
        return "";
    }

    static String handle(ShizukuShellService service, String line,
                                 IOnyxTaskChangeCallback taskCallback) {
        try {
            if (line.startsWith("D:") && DISPLAY_FG_CMD_PATTERN.matcher(line).matches()) {
                String[] parts = line.split(":");
                String command = parts[2];
                if ("A".equals(command) || "R".equals(command))
                    return service.watchDisplayTasks(Integer.parseInt(parts[1]), taskCallback, "R".equals(command));
                boolean events = !"T".equals(command) && !"F".equals(command);
                boolean notify = "Q".equals(command) || "W".equals(command);
                return service.getForegroundPackageForDisplay(Integer.parseInt(parts[1]),
                        notify ? taskCallback : null, events, notify,
                        "V".equals(command) || "W".equals(command), "F".equals(command));
            }
            if (line.startsWith("RS\t")) return service.getSurfaceResolution(line);
            if (WadbDisplayCommand.valid(line)) {
                if (line.startsWith("WDFG\t")) {
                    int separator = line.lastIndexOf('\t');
                    int id = Integer.parseInt(line.substring(5, separator));
                    char command = line.charAt(separator + 2);
                    String pkg = service.getWadbForegroundPackageForDisplay(id, taskCallback,
                            command == 'Q' || command == 'W', command == 'V' || command == 'W');
                    return WirelessAdbForegroundPolicy.eventReply(service.wadbListenerActive(), pkg);
                }
                if (line.startsWith("WDS\t"))
                    return service.getDisplayLayerStack(Integer.parseInt(line.substring(4)));
                if (line.startsWith("WDC\t")) {
                    int separator = line.lastIndexOf('\t');
                    return service.getDisplayComposition(Integer.parseInt(line.substring(4, separator)),
                            line.charAt(separator + 1) == '1');
                }
            }
            if (line.equals("PING")) return "OK";
            if (line.equals("F")) return service.getForegroundPackageDirect(true);
            if (line.equals("T")) return service.getForegroundPackageStructured();
            if (line.equals("E")) return service.getForegroundPackageEventDriven(true);
            if (line.equals("Q")) return service.getForegroundPackageEager(true, taskCallback);
            if (line.equals("V")) return service.getForegroundPackageEventChecked(true, null, true);
            if (line.equals("W")) return service.getForegroundPackageEventChecked(true, taskCallback, true);
            if (line.startsWith("L\t")) {
                return service.getSurfaceFlingerLatencyDirect(line.substring(2));
            }
            // One local callback per WADB helper; no remote Binder owner lease.
            // Turning off eager unsubscribes it without dropping the event cache.
            if (line.equals("WE") || line.equals("WQ") || line.equals("WV") || line.equals("WW")) {
                boolean notify = line.equals("WQ") || line.equals("WW");
                boolean fresh = line.equals("WV") || line.equals("WW");
                try {
                    return service.getWadbForegroundPackage(taskCallback, notify, fresh);
                } catch (Exception | LinkageError failure) {
                    android.util.Log.w("OnyxTaskEvents", "WADB " + line + " failed", failure);
                    return ExperimentalLatencyTransport.ERROR_PREFIX + "WADB event " + failure.getClass().getSimpleName();
                }
            }
            if (line.equals("WX")) {
                // Plain query releases the legacy listener on its own worker.
                service.getForegroundPackageStructured();
                return "OK";
            }
            // Fixed Wireless ADB compatibility commands. No arbitrary shell execution.
            if (line.equals("WF")) {
                // Same component ordering as the production Shizuku fallback.
                String raw = service.getResumedActivityDump();
                String pkg = firstForegroundComponent(raw);
                if (pkg.isEmpty() || "com.android.systemui".equals(pkg))
                    pkg = firstForegroundComponent(service.getWindowDump());
                return pkg;
            }
            if (line.equals("WL")) return service.getSurfaceFlingerLayers();
            if (line.startsWith("WG\t")) return service.getGfxInfo(line.substring(3));
            if (line.equals("WHL")) return service.getRenderingHierarchy();
            if (line.equals("WTS")) {
                String raw = service.getSurfaceFlingerTimeStatsDump();
                return raw != null && raw.length() <= 300000 ? raw : "";
            }
            if (line.startsWith("WT\t")) return service.getSurfaceFlingerLatency(line.substring(3));
            if (line.startsWith("WC\t")) {
                String pkg = line.substring(3);
                if (!PACKAGE_NAME_PATTERN.matcher(pkg).matches()) return "";
                SfCounterReading counter = SfCounterReading.parse(service.getSurfaceFlingerDump(), pkg);
                return counter == null ? "" : counter.encode();
            }
            if (line.startsWith("WR\t")) {
                return service.probeRead(line.substring(3), PathReader.MAX_BYTES);
            }
            if (line.startsWith("WD\t")) {
                return "OK:" + service.probeList(line.substring(3));
            }
            if (line.startsWith("P\t")) {
                return service.readMetricsProfiled(line.substring(2));
            }
            if (line.startsWith("M\t")) {
                String[] p = line.split("\t", -1);
                if (p.length < 5) return "";
                int maskBits = MetricMask.ALL_BITS;
                if (p.length >= 6 && !p[5].isEmpty()) {
                    try {
                        maskBits = Integer.parseInt(p[5]);
                    } catch (NumberFormatException ignored) {
                    }
                }
                return service.readMetrics(p[1], p[2], p[3], "1".equals(p[4]), maskBits);
            }
        } catch (Throwable ignored) {
        }
        return "";
    }
}
