package com.onyx.adbprobe;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.SystemClock;

import java.io.IOException;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** One-shot mDNS discovery. Remote hosts are never used as ADB destinations. */
final class LocalAdbDiscovery {
    private static final String TYPE = "_adb-tls-connect._tcp.";
    private static final long TIMEOUT_MS = 8000;

    private LocalAdbDiscovery() {}

    @SuppressWarnings("deprecation")
    static int findPort(Context context, BooleanSupplier cancelled) throws IOException, InterruptedException {
        NsdManager nsd = context.getSystemService(NsdManager.class);
        if (nsd == null) throw new IOException("NSD unavailable");
        WifiManager wifi = context.getSystemService(WifiManager.class);
        WifiManager.MulticastLock lock = null;
        ArrayBlockingQueue<NsdServiceInfo> queue = new ArrayBlockingQueue<>(32);
        AtomicBoolean finished = new AtomicBoolean();
        AtomicBoolean failed = new AtomicBoolean();
        NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            @Override public void onDiscoveryStarted(String type) {
                if (finished.get()) stop(nsd, this);
            }
            @Override public void onStartDiscoveryFailed(String type, int error) { failed.set(true); }
            @Override public void onDiscoveryStopped(String type) { failed.set(true); }
            @Override public void onStopDiscoveryFailed(String type, int error) {}
            @Override public void onServiceFound(NsdServiceInfo service) {
                String type = service.getServiceType();
                if (!finished.get() && type != null &&
                        (TYPE.equalsIgnoreCase(type) || "_adb-tls-connect._tcp".equalsIgnoreCase(type))) queue.offer(service);
            }
            @Override public void onServiceLost(NsdServiceInfo service) {
                queue.removeIf(item -> item.getServiceName().equals(service.getServiceName()));
            }
        };
        Set<String> seen = new HashSet<>();
        long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
        boolean requested = false;
        try {
            if (wifi != null && Build.VERSION.SDK_INT <= 33) {
                lock = wifi.createMulticastLock("onyx-wadb-discovery");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
            nsd.discoverServices(TYPE, NsdManager.PROTOCOL_DNS_SD, listener);
            requested = true;
            while (!cancelled.getAsBoolean() && !failed.get() && SystemClock.elapsedRealtime() < deadline) {
                NsdServiceInfo candidate = queue.poll(200, TimeUnit.MILLISECONDS);
                if (candidate == null || !seen.add(candidate.getServiceName())) continue;
                AtomicReference<NsdServiceInfo> resolved = new AtomicReference<>();
                CountDownLatch done = new CountDownLatch(1);
                nsd.resolveService(candidate, new NsdManager.ResolveListener() {
                    @Override public void onResolveFailed(NsdServiceInfo info, int error) { done.countDown(); }
                    @Override public void onServiceResolved(NsdServiceInfo info) {
                        resolved.set(info);
                        done.countDown();
                    }
                });
                while (!cancelled.getAsBoolean() && SystemClock.elapsedRealtime() < deadline
                        && !done.await(100, TimeUnit.MILLISECONDS)) { /* bounded wait */ }
                if (cancelled.getAsBoolean() || done.getCount() != 0) break;
                NsdServiceInfo info = resolved.get();
                if (info != null && info.getPort() > 0 && info.getPort() <= 65535 && isLocal(info))
                    return info.getPort();
            }
            throw new IOException("Local ADB service not discovered");
        } finally {
            finished.set(true);
            if (requested) stop(nsd, listener);
            if (lock != null && lock.isHeld()) lock.release();
        }
    }

    private static void stop(NsdManager nsd, NsdManager.DiscoveryListener listener) {
        try { nsd.stopServiceDiscovery(listener); }
        catch (RuntimeException ignored) { /* already stopped or not yet started */ }
    }

    @SuppressWarnings("deprecation")
    private static boolean isLocal(NsdServiceInfo info) throws SocketException {
        List<InetAddress> addresses = Build.VERSION.SDK_INT >= 34
                ? info.getHostAddresses() : Collections.singletonList(info.getHost());
        for (InetAddress address : addresses) {
            if (address == null || address.isAnyLocalAddress() || address.isMulticastAddress()) continue;
            // Discovery may see other phones. Accept only this device's own interface addresses.
            // Connection itself is always made to the fixed IPv4 loopback in ProbeActivity.
            if (address.isLoopbackAddress() || NetworkInterface.getByInetAddress(address) != null) return true;
        }
        return false;
    }
}
