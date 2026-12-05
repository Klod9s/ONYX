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

/** Experimental read-only SurfaceFlinger dump transport. No private SF transaction codes. */
final class SurfaceFlingerBinderDump {
    private static final int LIMIT = 64 * 1024;
    private static final int LIST_LIMIT = 512 * 1024;
    private static final int TIMEOUT_MS = 750;
    private IBinder service;
    private final byte[] scratch = new byte[4096];

    private static String error(String reason) {
        return ExperimentalLatencyTransport.ERROR_PREFIX + reason;
    }

    synchronized String latency(String layer) {
        if (!safeLayer(layer)) return error("unsupported layer name");
        return dump(new String[]{"--latency", layer}, LIMIT);
    }

    synchronized String counter(String pkg) {
        if (pkg == null || !pkg.matches("[A-Za-z0-9_.]+")) return error("invalid package");
        String raw = dump(new String[0], 2 * 1024 * 1024);
        if (raw.startsWith(ExperimentalLatencyTransport.ERROR_PREFIX)) return raw;
        SfCounterReading reading = SfCounterReading.parse(raw, pkg);
        if (reading == null) {
            if (raw.trim().isEmpty()) return error("empty SurfaceFlinger counter dump");
            if (raw.toLowerCase(java.util.Locale.ROOT).contains("permission denial"))
                return error("SurfaceFlinger counter dump permission denied");
            return error(SfCounterReading.NO_MATCHING_COUNTER);
        }
        String encoded = reading.encode();
        return encoded.isEmpty() ? error("counter reading exceeds compact reply constraints") : encoded;
    }

    synchronized String displayComposition(int stack) {
        if (stack < 0) return error("invalid layer stack");
        String raw = dump(new String[0], 2 * 1024 * 1024);
        if (raw.startsWith(ExperimentalLatencyTransport.ERROR_PREFIX)) return raw;
        return DisplayComposition.selectOrError(raw, stack);
    }

    synchronized String layers() {
        String raw = dump(new String[]{"--list"}, LIST_LIMIT);
        if (raw.startsWith(ExperimentalLatencyTransport.ERROR_PREFIX)
                || raw.toLowerCase(java.util.Locale.ROOT).contains("permission denial")) return raw;
        StringBuilder filtered = new StringBuilder();
        for (String line : raw.split("\n")) {
            String lower = line.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("surfaceview") || lower.contains("vri-") || line.contains("/")) {
                if (filtered.length() + line.length() + 1 > 100 * 1024)
                    return error("direct layer list exceeds reply limit");
                filtered.append(line).append('\n');
            }
        }
        return filtered.toString();
    }

    private String dump(String[] args, int limit) {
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
            long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
            service.dumpAsync(pipe[1].getFileDescriptor(), args);
            pipe[1].close();
            pipe[1] = null;

            StructPollfd poll = new StructPollfd();
            poll.fd = pipe[0].getFileDescriptor();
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
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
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

    static boolean safeLayer(String value) {
        return value != null && !value.isEmpty() && value.length() <= 512
                && !value.startsWith("-")
                && value.matches("[A-Za-z0-9_ .:/()\\[\\]{}#@+\\-=,]+");
    }
}
