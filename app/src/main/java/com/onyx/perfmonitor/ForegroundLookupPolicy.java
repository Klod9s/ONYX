package com.onyx.perfmonitor;

final class ForegroundLookupPolicy {
    static final long HIDDEN_RECOVERY_MS = 3_000;
    private ForegroundLookupPolicy() {}

    static boolean hiddenRecoveryDue(boolean hidden, long lastAttempt, long now) {
        return hidden && (lastAttempt < 0 || now < lastAttempt
                || now - lastAttempt >= HIDDEN_RECOVERY_MS);
    }

    static boolean due(String cachedPackage, long readAt, long now, long interval) {
        return cachedPackage == null || cachedPackage.isEmpty()
                || now < readAt || now - readAt >= interval;
    }
}
