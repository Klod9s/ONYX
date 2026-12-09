package com.onyx.perfmonitor;

import java.util.function.IntConsumer;
import java.util.function.IntPredicate;

/** One subscription per active sampling lease; no independent polling task. */
final class ThermalStatusCache {
    static final long VERIFY_MS = 60_000L;

    interface Source {
        int read();
        Runnable subscribe(IntConsumer listener);
    }

    private final IntPredicate currentLease;
    private Object owner;
    private int generation;
    private Object token;
    private Runnable unsubscribe;
    private int latest = ThermalStatusReader.UNAVAILABLE;
    private long verifiedAt = -1;

    ThermalStatusCache(IntPredicate currentLease) {
        this.currentLease = currentLease;
    }

    synchronized int read(Object requester, int lease, long now, Source source) {
        // Diagnostics and obsolete workers cannot steal a live subscription.
        if (lease == 0 || !currentLease.test(lease)) return readDirect(source);
        if (owner != requester || generation != lease) {
            clear();
            owner = requester;
            generation = lease;
            final Object registration = new Object();
            token = registration;
            try {
                unsubscribe = source.subscribe(status -> onStatus(registration, status));
            } catch (RuntimeException | LinkageError unavailable) {
                unsubscribe = null;
            }
            if (unsubscribe == null) token = null;
        }
        // Seed synchronously, then use cached events. Rare verification piggybacks
        // on existing samples in case an OEM silently drops a callback.
        if (unsubscribe == null || latest == ThermalStatusReader.UNAVAILABLE
                || verifiedAt < 0 || now - verifiedAt >= VERIFY_MS) {
            latest = readDirect(source);
            verifiedAt = now;
        }
        return latest;
    }

    private synchronized void onStatus(Object registration, int status) {
        if (token == registration && currentLease.test(generation))
            latest = normalize(status);
    }

    synchronized void release(Object requester) {
        if (owner == requester) clear();
    }

    private void clear() {
        Runnable old = unsubscribe;
        // Invalidate before unregistering, including callbacks already queued.
        owner = null;
        generation = 0;
        token = null;
        unsubscribe = null;
        latest = ThermalStatusReader.UNAVAILABLE;
        verifiedAt = -1;
        if (old != null) {
            try { old.run(); } catch (RuntimeException | LinkageError ignored) { }
        }
    }

    private static int normalize(int status) {
        return status >= ThermalStatusReader.NONE && status <= ThermalStatusReader.SHUTDOWN
                ? status : ThermalStatusReader.UNAVAILABLE;
    }

    private static int readDirect(Source source) {
        try { return normalize(source.read()); }
        catch (RuntimeException | LinkageError unavailable) { return ThermalStatusReader.UNAVAILABLE; }
    }
}
