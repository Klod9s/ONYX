package com.onyx.perfmonitor;

import java.util.concurrent.Callable;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** GPU path discovery is optional work, never a live sample. One global lane,
 * no queued scans, no cross-owner results. Only the sampler consumes replies. */
final class ShizukuGpuDiscovery {
    static final long RETRY_MS = 15_000;
    private int attempts;
    private long retryDelay = RETRY_MS;
    private static final Executor LANE = new ThreadPoolExecutor(0, 1, 30,
            TimeUnit.SECONDS, new SynchronousQueue<>(), task -> {
                Thread thread = new Thread(task, "OnyxShizukuGpuDiscovery");
                thread.setDaemon(true);
                return thread;
            });
    private final Executor executor;
    private Object service, screen, ticket;
    private int owner, profile, bits;
    private long lastAttempt = -1;
    private String completed;

    ShizukuGpuDiscovery() { this(LANE); }
    ShizukuGpuDiscovery(Executor executor) { this.executor = executor; }

    synchronized void scope(Object nextService, Object nextScreen, int nextOwner,
                            int nextProfile, int nextBits) {
        scopeInternal(nextService, nextScreen, nextOwner, nextProfile, nextBits, false);
    }

    /** Same Shizuku helper, display/screen lease, profile and metric demand:
     * retain only completed retry timing, never an old owner's reply or ticket. */
    synchronized void scopePreservingRetry(Object nextService, Object nextScreen, int nextOwner,
                                           int nextProfile, int nextBits) {
        scopeInternal(nextService, nextScreen, nextOwner, nextProfile, nextBits, true);
    }

    private void scopeInternal(Object nextService, Object nextScreen, int nextOwner,
                               int nextProfile, int nextBits, boolean preserveRetry) {
        if (service == nextService && screen == nextScreen && owner == nextOwner
                && profile == nextProfile && bits == nextBits) return;
        boolean keep = preserveRetry && service != null && service == nextService
                && screen == nextScreen && profile == nextProfile && bits == nextBits
                && owner != 0 && nextOwner != 0 && owner != nextOwner
                && ticket == null && completed == null && lastAttempt >= 0;
        long previousAttempt = lastAttempt;
        int previousAttempts = attempts;
        long previousDelay = retryDelay;
        reset();
        if (keep) {
            lastAttempt = previousAttempt;
            attempts = previousAttempts;
            retryDelay = previousDelay;
        }
        service = nextService;
        screen = nextScreen;
        owner = nextOwner;
        profile = nextProfile;
        bits = nextBits;
    }

    synchronized void reset() {
        ticket = null;
        completed = null;
        lastAttempt = -1;
        attempts = 0;
        retryDelay = RETRY_MS;
        service = screen = null;
        owner = profile = bits = 0;
    }

    synchronized String take() {
        String result = completed;
        completed = null;
        return result;
    }

    synchronized void noteProgress() {
        attempts = 0;
        retryDelay = RETRY_MS;
    }

    synchronized void retrySoon() {
        noteProgress();
        lastAttempt = -1;
    }

    synchronized boolean start(long now, Callable<String> work) {
        if (ticket != null || completed != null || service == null || bits == 0
                || (lastAttempt >= 0 && now >= lastAttempt && now - lastAttempt < retryDelay))
            return false;
        final Object request = new Object();
        ticket = request;
        long previousAttempt = lastAttempt;
        int previousAttempts = attempts;
        long previousDelay = retryDelay;
        lastAttempt = now;
        retryDelay = GpuPathRecovery.retryDelay(attempts);
        attempts = Math.min(3, attempts + 1);
        try {
            executor.execute(() -> {
                String result = null;
                try { result = work.call(); }
                catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                catch (Exception | LinkageError ignored) { }
                finally {
                    synchronized (ShizukuGpuDiscovery.this) {
                        if (ticket == request) {
                            completed = result;
                            ticket = null;
                        }
                    }
                }
            });
            return true;
        } catch (RejectedExecutionException busy) {
            ticket = null;
            lastAttempt = previousAttempt;
            attempts = previousAttempts;
            retryDelay = previousDelay;
            return false;
        }
    }
}
