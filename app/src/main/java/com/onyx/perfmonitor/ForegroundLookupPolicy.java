package com.onyx.perfmonitor;

final class ForegroundLookupPolicy {
    static final long HIDDEN_RECOVERY_MS = 3_000;
    // Structured and direct Binder operations have their own 500/750 ms budgets.
    // Allow transport headroom, but do not hold foreground recovery for the
    // telemetry helper's much longer command timeout.
    static final long ROOT_FOREGROUND_REPLY_MS = 1_500;

    private ForegroundLookupPolicy() {}

    /** Force a fresh task read without dropping a live Root event listener. */
    static String rootFreshCommand(boolean eventsEnabled, boolean pushEnabled) {
        return eventsEnabled ? (pushEnabled ? "W" : "V") : "T";
    }

    /** Only actual helper failures use this bounded retry schedule. */
    static long rootHelperRetryDelayMs(int failures) {
        return failures <= 1 ? 2_000 : failures == 2 ? 10_000 : 60_000;
    }

    static boolean realApp(String pkg) {
        return OverlayProfileStore.validPackage(pkg) && !"com.android.systemui".equals(pkg);
    }

    // A short, bounded retry window handles keyguard focus and missing tasks.
    static boolean wakeRecoveryDue(String pkg, long until, long last, long now) {
        return until > now && !realApp(pkg)
                && (last < 0 || now < last || now - last >= 1000);
    }

    static boolean hiddenRecoveryDue(boolean hidden, long lastAttempt, long now) {
        return hidden && (lastAttempt < 0 || now < lastAttempt
                || now - lastAttempt >= HIDDEN_RECOVERY_MS);
    }

    static boolean due(String cachedPackage, long readAt, long now, long interval) {
        return cachedPackage == null || cachedPackage.isEmpty()
                || now < readAt || now - readAt >= interval;
    }
}
