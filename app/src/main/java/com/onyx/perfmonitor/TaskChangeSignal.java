package com.onyx.perfmonitor;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/** Coalesce task notifications, with a bounded set of expiring subscribers.
 * No Binder or pipe writes are performed on a framework callback thread. */
final class TaskChangeSignal {
    static final long COALESCE_MS = 120;
    static final long MAX_WAIT_MS = 350;
    static final long LEASE_MS = 12_000;
    private static final int MAX_CLIENTS = 4;
    private final ScheduledExecutorService timer;
    private final LongSupplier clock;
    private final Map<Object, Client> clients = new LinkedHashMap<>();
    private boolean pending;
    private long burstStart;
    private long ticket;
    private ScheduledFuture<?> scheduled;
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

    synchronized void unsubscribe(Object key) {
        clients.remove(key);
        prune();
        if (clients.isEmpty()) cancelPending();
    }

    synchronized void clear() {
        clients.clear();
        cancelPending();
    }

    private void cancelPending() {
        ticket++;
        if (scheduled != null) scheduled.cancel(false);
        scheduled = null;
        pending = false;
    }

    synchronized void trigger() {
        prune();
        if (clients.isEmpty()) { cancelPending(); return; }
        long now = clock.getAsLong();
        if (!pending || now < burstStart) burstStart = now;
        // Once the maximum deadline has arrived, let its existing job run.
        if (pending && now - burstStart >= MAX_WAIT_MS) return;
        pending = true;
        long token = ++ticket;
        if (scheduled != null) scheduled.cancel(false);
        long delay = Math.max(0, Math.min(COALESCE_MS, MAX_WAIT_MS - (now - burstStart)));
        try {
            scheduled = timer.schedule(() -> dispatch(token), delay, TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.RejectedExecutionException e) {
            pending = false;
            scheduled = null;
        }
    }

    private void prune() {
        long now = clock.getAsLong();
        Iterator<Client> it = clients.values().iterator();
        while (it.hasNext()) if (it.next().expires <= now) it.remove();
    }

    private void dispatch(long token) {
        ArrayList<Client> targets;
        synchronized (this) {
            if (!pending || token != ticket) return;
            pending = false;
            scheduled = null;
            prune();
            targets = new ArrayList<>(clients.values());
        }
        for (Client client : targets) {
            try { client.notify.run(); } catch (RuntimeException ignored) {}
        }
    }
}
