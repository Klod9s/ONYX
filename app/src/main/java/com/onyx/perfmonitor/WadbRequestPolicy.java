package com.onyx.perfmonitor;

import java.io.IOException;

/** Shared deadline hierarchy, independent of Android or the actual wire. */
final class WadbRequestPolicy {
    static final long LEGACY_MS = 3500;
    static final long REPLY_MS = 5000;
    static final long ACTIVE_MS = 6000;
    static final long CONSUMER_MS = 6500;

    private WadbRequestPolicy() {}

    /** Only throw before sending any bytes for the rejected request. */
    static final class LocalRejection extends IOException {
        LocalRejection(String message) { super(message); }
    }

    static boolean activeDeadlineExpired(long startedAt, long now) {
        return startedAt >= 0 && now >= startedAt && now - startedAt >= ACTIVE_MS;
    }
}
