package com.onyx.perfmonitor;

final class ForegroundLookupPolicy {
    private ForegroundLookupPolicy() {}

    static boolean due(String cachedPackage, long readAt, long now, long interval) {
        return cachedPackage == null || cachedPackage.isEmpty()
                || now < readAt || now - readAt >= interval;
    }
}
