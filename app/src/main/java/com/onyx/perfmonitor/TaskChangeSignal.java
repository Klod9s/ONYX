package com.onyx.perfmonitor;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Coalesce task notifications, with a bounded set of expiring subscribers.
 * No Binder or pipe writes are performed on a framework callback thread. */
final class TaskChangeSignal {
    static final long COALESCE_MS = 75;
    static final long LEASE_MS = 12_000;
    private static final int MAX_CLIENTS = 4;
    private final ScheduledExecutorService timer;
    private final LongSupplier clock;
    private final Map<Object, Client> clients = new LinkedHashMap<>();
    private boolean pending;
    private static final class Client {
        final Runnable notify;
        final long expires;
        Client(Runnable notify, long expires) { this.notify = notify; this.expires = expires; }
    }

    TaskChangeSignal(ScheduledExecutorService timer, LongSupplier clock) {
        this.timer = timer;
        this.clock = clock;
    }

    synchronized void subscribe(Object key, Runnable notify) {
        if (key == null || notify == null) return;
        prune();
        if (!clients.containsKey(key) && clients.size() >= MAX_CLIENTS) return;
        clients.put(key, new Client(notify, clock.getAsLong() + LEASE_MS));
    }

    synchronized void clear() { clients.clear(); }

    synchronized void trigger() {
        prune();
        if (pending || clients.isEmpty()) return;
        pending = true;
        try {
            timer.schedule(this::dispatch, COALESCE_MS, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            pending = false;
        }
    }

    private void prune() {
        long now = clock.getAsLong();
        Iterator<Client> it = clients.values().iterator();
        while (it.hasNext()) if (it.next().expires <= now) it.remove();
    }

    private void dispatch() {
        ArrayList<Client> targets;
        synchronized (this) {
            pending = false;
            prune();
            targets = new ArrayList<>(clients.values());
        }
        for (Client client : targets) {
            try { client.notify.run(); } catch (RuntimeException ignored) {}
        }
    }
}
