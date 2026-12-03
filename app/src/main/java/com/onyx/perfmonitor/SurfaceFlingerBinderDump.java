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
    private static final int TIMEOUT_MS = 750;
    private IBinder service;
    private final byte[] scratch = new byte[4096];

    synchronized String latency(String layer) {
        if (!safeLayer(layer)) return null;
        long identity = Binder.clearCallingIdentity();
        ParcelFileDescriptor[] pipe = null;
        try {
            if (service == null || !service.isBinderAlive()) {
                // Hidden service lookup is the only non-SDK operation. Some ROMs
                // restrict it even in a privileged process; normal dumpsys remains available.
                service = (IBinder) Class.forName("android.os.ServiceManager")
                        .getMethod("checkService", String.class).invoke(null, "SurfaceFlinger");
            }
            if (service == null) return null;
            pipe = ParcelFileDescriptor.createPipe();
            long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
            service.dumpAsync(pipe[1].getFileDescriptor(), new String[]{"--latency", layer});
            pipe[1].close();
            pipe[1] = null;

            StructPollfd poll = new StructPollfd();
            poll.fd = pipe[0].getFileDescriptor();
            poll.events = (short) OsConstants.POLLIN;
            StructPollfd[] fds = {poll};
            ByteArrayOutputStream output = new ByteArrayOutputStream(4096);
            while (true) {
                long remaining = deadline - SystemClock.elapsedRealtime();
                if (remaining <= 0 || Os.poll(fds, (int) remaining) <= 0) return null;
                if ((poll.revents & (OsConstants.POLLIN | OsConstants.POLLHUP)) == 0) return null;
                int n = Os.read(poll.fd, scratch, 0, scratch.length);
                if (n == 0) break;
                if (n < 0 || output.size() + n > LIMIT) return null;
                output.write(scratch, 0, n);
            }
            return new String(output.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception | LinkageError failure) {
            service = null;
            return null;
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
