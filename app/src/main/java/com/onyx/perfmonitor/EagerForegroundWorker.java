package com.onyx.perfmonitor;

import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** At most one queued refresh plus one running refresh. Events during a read
 * schedule one follow-up; a busy foreground lock is retried without blocking. */
final class EagerForegroundWorker {
    interface Refresh { boolean run(); }

    private final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, r -> {
        Thread t = new Thread(r, "OnyxEagerForeground");
        t.setDaemon(true);
        return t;
    });
    private Refresh pending;
    private boolean scheduled;
    private long generation;

    EagerForegroundWorker() {
        executor.setKeepAliveTime(15, TimeUnit.SECONDS);
        executor.allowCoreThreadTimeOut(true);
        executor.setRemoveOnCancelPolicy(true);
    }

    synchronized void signal(Refresh refresh) {
        pending = refresh;
        if (!scheduled) schedule(0);
    }

    synchronized void reset() {
        generation++;
        pending = null;
    }

    private void schedule(long delay) {
        scheduled = true;
        executor.schedule(this::run, delay, TimeUnit.MILLISECONDS);
    }

    private void run() {
        Refresh work;
        long token;
        synchronized (this) {
            work = pending;
            pending = null;
            token = generation;
        }
        boolean finished = true;
        try {
            if (work != null) finished = work.run();
        } catch (RuntimeException | LinkageError ignored) {
            // Periodic foreground lookup remains the fallback.
        } finally {
            synchronized (this) {
                if (!finished && generation == token && pending == null) pending = work;
                if (pending != null) schedule(75);
                else scheduled = false;
            }
        }
    }
}
