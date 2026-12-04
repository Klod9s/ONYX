package com.onyx.perfmonitor;

final class ForegroundLookupPolicy {
    static final long HIDDEN_RECOVERY_MS = 3_000;
    private ForegroundLookupPolicy() {}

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
