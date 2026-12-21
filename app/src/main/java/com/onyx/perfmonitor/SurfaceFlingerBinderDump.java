package com.onyx.perfmonitor;

import android.os.Binder;
import android.os.IBinder;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Experimental read-only SurfaceFlinger dump transport. No private SF transaction codes. */
final class SurfaceFlingerBinderDump {
    private static final int LIMIT = 64 * 1024;
    private static final int LIST_LIMIT = 512 * 1024;
    private static final int FULL_DUMP_LIMIT = 2 * 1024 * 1024;
    private static final int TIMEOUT_MS = 750;
    private static final Pattern FRAME_RE = Pattern.compile("frame=([0-9]+)");
    private static final Pattern COMP_HEADER = Pattern.compile("Composition list(?:\\s*\\(top to bottom\\))?\\s*:?");
    private static final Pattern COMP_STACK = Pattern.compile("^LayerStack\\s*[:=]\\s*(\\d+)\\s*$");
    private static final Pattern COMP_LAYER = Pattern.compile("^Layer\\s*\\[\\d+\\]\\s+(.+)$");
    private static final Pattern COMP_FRAME = Pattern.compile("\\bframe\\s*=\\s*(\\d+)\\b");

    private IBinder service;
    private final byte[] scratch = new byte[8192];

    private static String error(String reason) {
        return ExperimentalLatencyTransport.ERROR_PREFIX + reason;
    }

    synchronized String latency(String layer) {
        if (!safeLayer(layer)) return error("unsupported layer name");
        return dump(new String[]{"--latency", layer}, LIMIT);
    }

    synchronized String counter(String pkg) {
        if (pkg == null || !pkg.matches("[A-Za-z0-9_.]+")) return error("invalid package");
        return withDumpPipe(new String[0], readPipe -> {
            if (OnyxNative.isAvailable()) {
                return OnyxNative.parseSfCounterFromFd(readPipe.getFd(), pkg, TIMEOUT_MS, FULL_DUMP_LIMIT);
            }
            return parseCounterStreamingJava(readPipe, pkg);
        });
    }

    synchronized String displayComposition(int stack) {
        if (stack < 0) return error("invalid layer stack");
        return withDumpPipe(new String[0], readPipe -> {
            if (OnyxNative.isAvailable()) {
                return OnyxNative.parseSfCompositionFromFd(readPipe.getFd(), stack, TIMEOUT_MS, FULL_DUMP_LIMIT);
            }
            return parseCompositionStreamingJava(readPipe, stack);
        });
    }

    synchronized String layers() {
        return withDumpPipe(new String[]{"--list"}, readPipe -> {
            if (OnyxNative.isAvailable()) {
                return OnyxNative.filterSfLayersFromFd(readPipe.getFd(), TIMEOUT_MS, LIST_LIMIT, 100 * 1024);
            }
            return filterLayersStreamingJava(readPipe);
        });
    }

    private interface PipeConsumer {
        String consume(ParcelFileDescriptor readPipe) throws Exception;
    }

    private String withDumpPipe(String[] args, PipeConsumer consumer) {
        long identity = Binder.clearCallingIdentity();
        ParcelFileDescriptor[] pipe = null;
        try {
            if (service == null || !service.isBinderAlive()) {
                // Hidden service lookup is the only non-SDK operation. Some ROMs
                // restrict it even in a privileged process; normal dumpsys remains available.
                service = (IBinder) Class.forName("android.os.ServiceManager")
                        .getMethod("checkService", String.class).invoke(null, "SurfaceFlinger");
            }
            if (service == null) return error("SurfaceFlinger service unavailable");
            pipe = ParcelFileDescriptor.createPipe();
            service.dumpAsync(pipe[1].getFileDescriptor(), args);
            pipe[1].close();
            pipe[1] = null;
            return consumer.consume(pipe[0]);
        } catch (Exception | LinkageError failure) {
            service = null;
            Throwable cause = failure instanceof java.lang.reflect.InvocationTargetException
                    && failure.getCause() != null ? failure.getCause() : failure;
            return error("direct dump " + cause.getClass().getSimpleName()
                    + (cause instanceof android.system.ErrnoException
                    ? " errno=" + ((android.system.ErrnoException) cause).errno : ""));
        } finally {
            if (pipe != null) for (ParcelFileDescriptor fd : pipe) {
                if (fd != null) try { fd.close(); } catch (Exception ignored) {}
            }
            Binder.restoreCallingIdentity(identity);
        }
    }

    synchronized String resolution(int stack, String pkg, int layerId) {
        return readBytes(new String[]{"--proto"}, SurfaceResolution.LIMIT,
                bytes -> SurfaceResolution.read(bytes, stack, pkg, layerId));
    }

    private String dump(String[] args, int limit) {
        return readBytes(args, limit, bytes -> new String(bytes, StandardCharsets.UTF_8));
    }

    private String readBytes(String[] args, int limit, java.util.function.Function<byte[], String> parse) {
        return withDumpPipe(args, readPipe -> {
            long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
            StructPollfd poll = new StructPollfd();
            poll.fd = readPipe.getFileDescriptor();
            poll.events = (short) OsConstants.POLLIN;
            StructPollfd[] fds = {poll};
            ByteArrayOutputStream output = new ByteArrayOutputStream(4096);
            while (true) {
                long remaining = deadline - SystemClock.elapsedRealtime();
                if (remaining <= 0 || Os.poll(fds, (int) remaining) <= 0)
                    return error("direct dump pipe timeout");
                if ((poll.revents & (OsConstants.POLLIN | OsConstants.POLLHUP)) == 0)
                    return error("direct dump pipe poll error " + poll.revents);
                int n = Os.read(poll.fd, scratch, 0, scratch.length);
                if (n == 0) break;
                if (n < 0 || output.size() + n > limit) return error("direct dump exceeds output limit");
                output.write(scratch, 0, n);
            }
            return parse.apply(output.toByteArray());
        });
    }

    // ---- Pure-Java streaming pipe fallbacks (when libonyx_native.so is not loaded) ----

    private interface LineVisitor {
        /** Return 0 = continue, 1 = stop early, or a non-null error string via outError[0]. */
        boolean visit(String line, String[] outError);
    }

    private String streamLinesJava(ParcelFileDescriptor readPipe, int limit, LineVisitor visitor) throws Exception {
        long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
        StructPollfd poll = new StructPollfd();
        poll.fd = readPipe.getFileDescriptor();
        poll.events = (short) OsConstants.POLLIN;
        StructPollfd[] fds = {poll};
        ByteArrayOutputStream lineBuf = new ByteArrayOutputStream(512);
        int totalBytes = 0;
        String[] outError = new String[1];

        while (true) {
            long remaining = deadline - SystemClock.elapsedRealtime();
            if (remaining <= 0 || Os.poll(fds, (int) remaining) <= 0)
                return error("direct dump pipe timeout");
            if ((poll.revents & (OsConstants.POLLIN | OsConstants.POLLHUP)) == 0)
                return error("direct dump pipe poll error " + poll.revents);
            int n = Os.read(poll.fd, scratch, 0, scratch.length);
            if (n == 0) break;
            if (n < 0 || (totalBytes += n) > limit) return error("direct dump exceeds output limit");

            int start = 0;
            for (int i = 0; i < n; i++) {
                if (scratch[i] == '\n') {
                    String line;
                    if (lineBuf.size() == 0) {
                        line = new String(scratch, start, i - start, StandardCharsets.UTF_8);
                    } else {
                        lineBuf.write(scratch, start, i - start);
                        line = new String(lineBuf.toByteArray(), StandardCharsets.UTF_8);
                        lineBuf.reset();
                    }
                    if (!visitor.visit(line, outError)) {
                        return outError[0];
                    }
                    start = i + 1;
                }
            }
            if (start < n) {
                lineBuf.write(scratch, start, n - start);
            }
        }
        if (lineBuf.size() > 0) {
            String line = new String(lineBuf.toByteArray(), StandardCharsets.UTF_8);
            visitor.visit(line, outError);
            if (outError[0] != null) return outError[0];
        }
        return null;
    }

    private static final class PendingCounter {
        final int tier;
        final String header;
        int remaining;

        PendingCounter(int tier, String header) {
            this.tier = tier;
            this.header = header;
            this.remaining = 11;
        }
    }

    private String parseCounterStreamingJava(ParcelFileDescriptor readPipe, String pkg) throws Exception {
        final String[] bestLayer = new String[3];
        final long[] bestFrames = {-1, -1, -1};
        final ArrayList<PendingCounter> pending = new ArrayList<>(4);
        final boolean[] flags = new boolean[2]; // [0] = nonEmpty, [1] = permissionDenied

        String streamErr = streamLinesJava(readPipe, FULL_DUMP_LIMIT, (line, outError) -> {
            if (!flags[0] && !line.trim().isEmpty()) flags[0] = true;
            if (!flags[1] && line.toLowerCase(Locale.ROOT).contains("permission denial")) flags[1] = true;

            if (line.startsWith("Layer [") || line.startsWith("RequestedLayerState{")) {
                pending.clear();
            } else if (!pending.isEmpty()) {
                if (line.contains("frame=")) {
                    Matcher m = FRAME_RE.matcher(line);
                    if (m.find()) {
                        try {
                            long frames = Long.parseLong(m.group(1));
                            boolean gotTier0 = false;
                            for (int k = 0; k < pending.size(); k++) {
                                PendingCounter p = pending.get(k);
                                if (bestLayer[p.tier] == null) {
                                    bestLayer[p.tier] = extractLayerIdentity(p.header);
                                    bestFrames[p.tier] = frames;
                                    if (p.tier == 0) gotTier0 = true;
                                }
                            }
                            pending.clear();
                            if (gotTier0) return false;
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
                for (int k = pending.size() - 1; k >= 0; k--) {
                    if (--pending.get(k).remaining <= 0) pending.remove(k);
                }
            }

            if (line.contains(pkg) && !line.contains("InputSink")
                    && !line.contains("leash") && !line.contains("Bounds")) {
                if (bestLayer[0] == null && line.contains("SurfaceView"))
                    pending.add(new PendingCounter(0, line));
                if (bestLayer[1] == null && line.contains("VRI-"))
                    pending.add(new PendingCounter(1, line));
                if (bestLayer[2] == null && line.contains("Layer"))
                    pending.add(new PendingCounter(2, line));
            }
            return true;
        });

        if (streamErr != null) return streamErr;
        for (int tier = 0; tier < 3; tier++) {
            if (bestLayer[tier] != null) {
                String encoded = new SfCounterReading(bestLayer[tier], bestFrames[tier]).encode();
                return encoded.isEmpty()
                        ? error("counter reading exceeds compact reply constraints") : encoded;
            }
        }
        if (!flags[0]) return error("empty SurfaceFlinger counter dump");
        if (flags[1]) return error("SurfaceFlinger counter dump permission denied");
        return error(SfCounterReading.NO_MATCHING_COUNTER);
    }

    private static String extractLayerIdentity(String header) {
        String line = header.trim();
        int start = line.indexOf('{');
        int end = line.indexOf(" parentId=");
        if (start >= 0 && end > start) return line.substring(start + 1, end).trim();
        return line;
    }

    private String parseCompositionStreamingJava(ParcelFileDescriptor readPipe, int stack) throws Exception {
        final String targetStack = Integer.toString(stack);
        final boolean[] state = new boolean[3]; // [0]=composition, [1]=target, [2]=seen
        final String[] layer = {""};
        final StringBuilder out = new StringBuilder(1024);

        String streamErr = streamLinesJava(readPipe, FULL_DUMP_LIMIT, (rawLine, outError) -> {
            String trimmed = rawLine.trim();
            if (trimmed.isEmpty()) return true;
            if (!state[0]) {
                if (trimmed.startsWith("Composition list") && COMP_HEADER.matcher(trimmed).matches())
                    state[0] = true;
                return true;
            }
            if (trimmed.startsWith("Input list") || trimmed.startsWith("Layer hierarchy")
                    || trimmed.startsWith("Display identification")) {
                return false;
            }
            if (trimmed.startsWith("LayerStack")) {
                Matcher group = COMP_STACK.matcher(trimmed);
                state[1] = group.matches() && targetStack.equals(group.group(1));
                state[2] |= state[1];
                layer[0] = "";
                return true;
            }
            if (!state[1]) return true;
            if (trimmed.startsWith("Layer")) {
                Matcher header = COMP_LAYER.matcher(trimmed);
                layer[0] = header.matches() ? header.group(1).trim() : "";
                return true;
            }
            if (!layer[0].isEmpty() && trimmed.startsWith("visible reason")) {
                Matcher frame = COMP_FRAME.matcher(trimmed);
                if (trimmed.contains("buffer=") && frame.find()
                        && !layer[0].startsWith("Background") && !layer[0].contains("InputSink")
                        && !layer[0].contains("leash") && !layer[0].startsWith("Bounds")) {
                    if (out.length() + layer[0].length() + 64 > 64 * 1024) {
                        outError[0] = error("composition reply too large");
                        return false;
                    }
                    out.append("Layer [0] ").append(layer[0]).append('\n')
                            .append("frame=").append(frame.group(1)).append('\n');
                }
                layer[0] = "";
            }
            return true;
        });

        if (streamErr != null) return streamErr;
        return state[2] ? out.toString() : error("target composition stack missing");
    }

    private String filterLayersStreamingJava(ParcelFileDescriptor readPipe) throws Exception {
        final StringBuilder filtered = new StringBuilder(4096);
        final String[] denied = new String[1];

        String streamErr = streamLinesJava(readPipe, LIST_LIMIT, (line, outError) -> {
            String lower = line.toLowerCase(Locale.ROOT);
            if (lower.contains("permission denial")) {
                denied[0] = line;
                return false;
            }
            if (lower.contains("surfaceview") || lower.contains("vri-") || line.contains("/")) {
                if (filtered.length() + line.length() + 1 > 100 * 1024) {
                    outError[0] = error("direct layer list exceeds reply limit");
                    return false;
                }
                filtered.append(line).append('\n');
            }
            return true;
        });

        if (streamErr != null) return streamErr;
        return denied[0] != null ? denied[0] : filtered.toString();
    }

    static boolean safeLayer(String value) {
        return value != null && !value.isEmpty() && value.length() <= 512
                && !value.startsWith("-")
                && value.matches("[A-Za-z0-9_ .:/()\\[\\]{}#@+\\-=,]+");
    }
}