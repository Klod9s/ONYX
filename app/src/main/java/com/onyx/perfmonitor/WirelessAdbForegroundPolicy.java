package com.onyx.perfmonitor;

/** The same dependency rules as Root/Shizuku, independent of connection identity. */
final class WirelessAdbForegroundPolicy {
    final boolean direct, structured, events, eager;
    WirelessAdbForegroundPolicy(boolean direct, boolean structured, boolean events,
                                boolean eager, int sdk, boolean liveOwner) {
        this.direct = direct;
        this.structured = structured;
        this.events = structured && events && sdk >= 31;
        this.eager = this.events && eager && liveOwner;
    }
    int flags() {
        return (direct ? 1 : 0) | (structured ? 2 : 0) | (events ? 4 : 0) | (eager ? 8 : 0);
    }
    String command(boolean fresh) {
        if (!structured) return "";
        if (!events) return "T";
        return eager ? (fresh ? "WW" : "WQ") : (fresh ? "WV" : "WE");
    }
    static long eventCacheMaxAge(boolean callbackObserved) {
        return callbackObserved ? 5000L : 1000L;
    }
    static boolean retryPlainStructured(String result) {
        return result == null || result.trim().isEmpty()
                || result.startsWith(ExperimentalLatencyTransport.ERROR_PREFIX);
    }
    /** Transient SystemUI focus must not prevent the next fallback from running. */
    static String candidate(String value) {
        return value == null || "com.android.systemui".equals(value.trim()) ? "" : value;
    }
    static boolean isTaskSignal(String line) {
        return RootMetricsHelper.TASK_CHANGED_MARKER.equals(line);
    }
}
