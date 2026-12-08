package com.onyx.perfmonitor;

import java.io.IOException;

/** Shared deadline hierarchy, independent of Android or the actual wire. */
final class WadbRequestPolicy {
    static final long LEGACY_MS = 3500;
    static final long REPLY_MS = 5000;
    static final long ACTIVE_MS = 6000;
    static final long CONSUMER_MS = 6500;

    private WadbRequestPolicy() {}

    // Routing only, NOT authorization: callers still validate the full command.
    // No foreground/event, FPS, scan or control operation enters this lane.
    static boolean isMetricsCommand(String command) {
        return command != null && (command.startsWith("M\t") || command.startsWith("P\t"));
    }

    static boolean separateMetricsLane(boolean metrics, boolean supported) {
        return metrics && supported;
    }


    /** Only throw before sending any bytes for the rejected request. */
    static final class LocalRejection extends IOException {
        LocalRejection(String message) { super(message); }
    }

    /** Only a successfully drained reply may be dropped without retiring a live helper. */
    static boolean retainAfterSchedulingGap(boolean ready, boolean offlineAlive, Throwable failure) {
        return ready && offlineAlive && failure instanceof WadbOfflineLane.SchedulingGap;
    }

    /** Local Binder has its own bounded transaction lane and scheduling-gap grace.
     * A consumer deadline cannot establish that the native transaction is stuck.
     * Leave the retirement decision to that lane; retain the original stream rule.
     */
    static boolean retireOnConsumerDeadline(boolean offline, long startedAt, long now) {
        return !offline && activeDeadlineExpired(startedAt, now);
    }

    static boolean activeDeadlineExpired(long startedAt, long now) {
        return startedAt >= 0 && now >= startedAt && now - startedAt >= ACTIVE_MS;
    }
}
