package com.onyx.perfmonitor;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import java.io.FileDescriptor;
import java.net.InetAddress;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;

/** Unprivileged IPv4 ICMP datagram socket using public Android APIs.
 * The kernel handles the ping socket identifier and checksum. Each request
 * has a fresh payload token, so unrelated or delayed replies are rejected.
 * Only the worker that opens the descriptor closes it; cancellation is
 * observed during bounded polling rather than closing a potentially reused fd.
 */
final class DirectIcmpProbe {
    static final long FAILED = -1, UNSUPPORTED = -2;
    private DirectIcmpProbe() {}

    static byte[] request(long token) {
        byte[] packet = new byte[16];
        packet[0] = 8; // Echo request, code 0
        packet[6] = (byte) (token >>> 8);
        packet[7] = (byte) token;
        for (int i = 0; i < 8; i++) packet[8 + i] = (byte) (token >>> (56 - i * 8));
        int sum = 0;
        for (int i = 0; i < packet.length; i += 2)
            sum += ((packet[i] & 255) << 8) | (packet[i + 1] & 255);
        while ((sum >>> 16) != 0) sum = (sum & 65535) + (sum >>> 16);
        int checksum = ~sum & 65535;
        packet[2] = (byte) (checksum >>> 8);
        packet[3] = (byte) checksum;
        return packet;
    }

    static boolean matches(byte[] sent, byte[] received, int count) {
        if (count < sent.length || count > received.length || received[0] != 0 || received[1] != 0)
            return false;
        // Linux substitutes its own identifier (bytes 4-5).
        for (int i = 6; i < sent.length; i++) if (sent[i] != received[i]) return false;
        return true;
    }

    static long measure(byte[] address, int timeoutMs, BooleanSupplier active) {
        FileDescriptor fd = null;
        try {
            if (!active.getAsBoolean()) return FAILED;
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                fd = Os.socket(OsConstants.AF_INET,
                        OsConstants.SOCK_DGRAM | OsConstants.SOCK_NONBLOCK, OsConstants.IPPROTO_ICMP);
            } else {
                // SOCK_NONBLOCK is only exposed in Android's public API from 29.
                // Older releases can set the equivalent flag via fcntl.
                fd = Os.socket(OsConstants.AF_INET, OsConstants.SOCK_DGRAM, OsConstants.IPPROTO_ICMP);
                int flags = Os.fcntlInt(fd, OsConstants.F_GETFL, 0);
                Os.fcntlInt(fd, OsConstants.F_SETFL, flags | OsConstants.O_NONBLOCK);
            }
            InetAddress target = InetAddress.getByAddress(address);
            byte[] sent = request(ThreadLocalRandom.current().nextLong());
            byte[] received = new byte[128];
            StructPollfd poll = new StructPollfd();
            poll.fd = fd;
            poll.events = (short) OsConstants.POLLIN;
            StructPollfd[] polls = {poll};
            long start = System.nanoTime();
            if (Os.sendto(fd, sent, 0, sent.length, 0, target, 7) != sent.length) return FAILED;
            long deadline = start + timeoutMs * 1_000_000L;
            while (active.getAsBoolean()) {
                long left = deadline - System.nanoTime();
                if (left <= 0) return FAILED;
                int wait = (int) Math.min(100, (left + 999_999) / 1_000_000);
                poll.revents = 0;
                int ready = Os.poll(polls, wait);
                if (ready <= 0) continue;
                if ((poll.revents & OsConstants.POLLIN) == 0) return FAILED;
                int count;
                try {
                    count = Os.recvfrom(fd, received, 0, received.length, 0, null);
                } catch (ErrnoException e) {
                    if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR) continue;
                    throw e;
                }
                if (matches(sent, received, count) && active.getAsBoolean()) {
                    long elapsed = System.nanoTime() - start;
                    return elapsed > timeoutMs * 1_000_000L ? FAILED
                            : Math.max(1, Math.round(elapsed / 1_000_000.0));
                }
            }
        } catch (ErrnoException e) {
            if (e.errno == OsConstants.EACCES || e.errno == OsConstants.EPERM
                    || e.errno == OsConstants.EPROTONOSUPPORT || e.errno == OsConstants.EAFNOSUPPORT
                    || e.errno == OsConstants.ENOSYS) return UNSUPPORTED;
        } catch (SecurityException | UnsupportedOperationException | LinkageError e) {
            return UNSUPPORTED;
        } catch (Exception ignored) {
            // Network unreachable, socket failure or other transient error.
        } finally {
            if (fd != null) try { Os.close(fd); } catch (ErrnoException ignored) {}
        }
        return FAILED;
    }
}
