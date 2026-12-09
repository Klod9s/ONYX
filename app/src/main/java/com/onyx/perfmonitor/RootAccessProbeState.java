package com.onyx.perfmonitor;

/** Process-wide root probe scheduling; a Shizuku loss bypasses the normal backoff. */
final class RootAccessProbeState {
    static final long FAST_RETRY_MS = 1_000;
    static final long ROOT_RECHECK_MS = 30_000;
    static final long IDLE_RETRY_MS = 60_000;
    static final long RECOVERY_WINDOW_MS = 15_000;
    static final long NOT_DUE = -1;

    private boolean checked;
    private boolean root;
    private int failures;
    private long lastCheck;
    private long recoveryUntil;
    private long generation;
    private Boolean shizukuAvailable;

    synchronized void observeShizuku(boolean available, long now) {
        if (Boolean.TRUE.equals(shizukuAvailable) && !available) {
            startRecovery(now);
        }
        shizukuAvailable = available;
    }

    /** Also handles a binder-death callback before the next sample. */
    synchronized void onShizukuDisconnected(long now) {
        if (!Boolean.FALSE.equals(shizukuAvailable)) {
            startRecovery(now);
        }
        shizukuAvailable = false;
    }

    private void startRecovery(long now) {
        recoveryUntil = now + RECOVERY_WINDOW_MS;
        reset();
    }

    /** Preserve the last confirmed root result while an asynchronous recheck is pending. */
    synchronized void reset() {
        checked = false;
        failures = 0;
        lastCheck = 0;
        generation++;
    }

    private long interval(long now) {
        return root ? ROOT_RECHECK_MS
                : (now < recoveryUntil || failures < 3 ? FAST_RETRY_MS : IDLE_RETRY_MS);
    }

    synchronized long nextCheckDelay(long now) {
        if (!checked || now < lastCheck) return 1000;
        return Math.max(1000, interval(now) - (now - lastCheck));
    }

    synchronized long dueGeneration(long now) {
        long interval = interval(now);
        return !checked || now < lastCheck || now - lastCheck >= interval
                ? generation : NOT_DUE;
    }

    synchronized void complete(long probeGeneration, boolean granted, long now) {
        // A probe started before a disconnect/reset must not restore old backoff.
        if (probeGeneration != generation) return;
        root = granted;
        failures = granted ? 0 : Math.min(3, failures + 1);
        lastCheck = now;
        checked = true;
        if (granted) recoveryUntil = 0;
    }

    synchronized boolean hasCompletedCheck() { return checked; }

    synchronized boolean hasRoot() {
        return root;
    }
}
