package com.onyx.adbprobe;

import android.content.Context;
import android.net.nsd.NsdManager;
import android.net.ConnectivityManager;
import android.net.LinkAddress;
import android.net.LinkProperties;
import android.net.Network;
import android.net.nsd.NsdServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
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
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicInteger;

/** One-shot mDNS discovery. Remote hosts are never used as ADB destinations. */
final class LocalAdbDiscovery {
    private static final String TYPE = "_adb-tls-connect._tcp.";
    private static final long TIMEOUT_MS = 12000;

    private LocalAdbDiscovery() {}

    static int readCurrentPort() throws InterruptedException {
        Process process = null;
        try {
            process = new ProcessBuilder("/system/bin/getprop", "service.adb.tls.port")
                    .redirectErrorStream(true).start();
            if (!process.waitFor(1, TimeUnit.SECONDS) || process.exitValue() != 0) return -1;
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                    process.getInputStream(), StandardCharsets.UTF_8))) {
                String value = reader.readLine();
                if (value == null || !value.trim().matches("[0-9]{1,5}")) return -1;
                int port = Integer.parseInt(value.trim());
                return port > 1024 && port <= 65535 ? port : -1;
            }
        } catch (IOException | RuntimeException unavailable) {
            return -1;
        } finally {
            if (process != null && process.isAlive()) process.destroyForcibly();
        }
    }

    @SuppressWarnings("deprecation")
    static int findPort(Context context, BooleanSupplier cancelled, Consumer<String> log) throws IOException, InterruptedException {
        NsdManager nsd = context.getSystemService(NsdManager.class);
        if (nsd == null) throw new IOException("NSD unavailable");
        WifiManager wifi = context.getSystemService(WifiManager.class);
        WifiManager.MulticastLock lock = null;
        ArrayBlockingQueue<NsdServiceInfo> queue = new ArrayBlockingQueue<>(32);
        AtomicBoolean finished = new AtomicBoolean();
        AtomicBoolean failed = new AtomicBoolean();
        AtomicInteger found = new AtomicInteger();
        AtomicInteger resolvedCount = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        AtomicInteger resolveErrors = new AtomicInteger();
        AtomicInteger startError = new AtomicInteger(-1);
        NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            @Override public void onDiscoveryStarted(String type) {
                if (finished.get()) stop(nsd, this);
                else log.accept("mDNS discovery started.");
            }
            @Override public void onStartDiscoveryFailed(String type, int error) { startError.set(error); failed.set(true); }
            @Override public void onDiscoveryStopped(String type) { failed.set(true); }
            @Override public void onStopDiscoveryFailed(String type, int error) {}
            @Override public void onServiceFound(NsdServiceInfo service) {
                String type = service.getServiceType();
                if (!finished.get() && type != null &&
                        (TYPE.equalsIgnoreCase(type) || "_adb-tls-connect._tcp".equalsIgnoreCase(type))) {
                    found.incrementAndGet();
                    queue.offer(service);
                }
            }
            @Override public void onServiceLost(NsdServiceInfo service) {
                queue.removeIf(item -> item.getServiceName().equals(service.getServiceName()));
            }
        };
        Set<String> seen = new HashSet<>();
        long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
        boolean requested = false;
        try {
            if (wifi != null) {
                lock = wifi.createMulticastLock("onyx-wadb-discovery");
                lock.setReferenceCounted(false);
                lock.acquire();
            }
            nsd.discoverServices("_adb-tls-connect._tcp", NsdManager.PROTOCOL_DNS_SD, listener);
            requested = true;
            while (!cancelled.getAsBoolean() && !failed.get() && SystemClock.elapsedRealtime() < deadline) {
                NsdServiceInfo candidate = queue.poll(200, TimeUnit.MILLISECONDS);
                if (candidate == null || !seen.add(candidate.getServiceName())) continue;
                AtomicReference<NsdServiceInfo> resolved = new AtomicReference<>();
                CountDownLatch done = new CountDownLatch(1);
                nsd.resolveService(candidate, new NsdManager.ResolveListener() {
                    @Override public void onResolveFailed(NsdServiceInfo info, int error) { resolveErrors.incrementAndGet(); done.countDown(); }
                    @Override public void onServiceResolved(NsdServiceInfo info) {
                        resolved.set(info);
                        done.countDown();
                    }
                });
                while (!cancelled.getAsBoolean() && SystemClock.elapsedRealtime() < deadline
                        && !done.await(100, TimeUnit.MILLISECONDS)) { /* bounded wait */ }
                if (cancelled.getAsBoolean() || done.getCount() != 0) break;
                NsdServiceInfo info = resolved.get();
                if (info != null) {
                    resolvedCount.incrementAndGet();
                    if (info.getPort() > 0 && info.getPort() <= 65535 && isLocal(context, info)) {
                        log.accept("mDNS: verified local service.");
                        return info.getPort();
                    }
                    rejected.incrementAndGet();
                }
            }
            throw new IOException("Local ADB service not discovered (found=" + found.get()
                    + ", resolved=" + resolvedCount.get() + ", nonlocal/invalid=" + rejected.get()
                    + ", resolveErrors=" + resolveErrors.get() + ", startError=" + startError.get() + ")");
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
    private static boolean isLocal(Context context, NsdServiceInfo info) {
        List<InetAddress> addresses = Build.VERSION.SDK_INT >= 34
                ? info.getHostAddresses() : Collections.singletonList(info.getHost());
        for (InetAddress address : addresses) {
            if (address == null || address.isAnyLocalAddress() || address.isMulticastAddress()) continue;
            // Discovery may see other phones. Accept only this device's own interface addresses.
            // Connection itself is always made to the fixed IPv4 loopback in ProbeActivity.
            if (address.isLoopbackAddress()) return true;
            try {
                if (NetworkInterface.getByInetAddress(address) != null) return true;
            } catch (SocketException | SecurityException ignored) {}
            // Some Android builds restrict app-visible interface addresses.
            ConnectivityManager cm = context.getSystemService(ConnectivityManager.class);
            if (cm != null) {
                try {
                    for (Network network : cm.getAllNetworks()) {
                        LinkProperties properties = cm.getLinkProperties(network);
                        if (properties == null) continue;
                        for (LinkAddress local : properties.getLinkAddresses()) {
                            if (address.equals(local.getAddress())) return true;
                        }
                    }
                } catch (SecurityException ignored) {}
            }
        }
        return false;
    }
}
