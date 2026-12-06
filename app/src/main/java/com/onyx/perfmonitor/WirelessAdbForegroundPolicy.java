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
    // Independent visibility check, bypassing both foreground verification
    // caches. A fresh event query preserves the helper's listener subscription.
    String recoverHidden(ExperimentalForegroundTransport.Read window,
                         ExperimentalForegroundTransport.Read fresh,
                         ExperimentalForegroundTransport.Read legacy) throws Exception {
        String result = "";
        if (direct) result = candidate(window.get());
        if (!ForegroundLookupPolicy.realApp(result) && structured) result = candidate(fresh.get());
        if (!ForegroundLookupPolicy.realApp(result)) result = candidate(legacy.get());
        return ForegroundLookupPolicy.realApp(result) ? result : "";
    }

    int flags() {
        return (direct ? 1 : 0) | (structured ? 2 : 0) | (events ? 4 : 0) | (eager ? 8 : 0);
    }
    String command(boolean fresh) {
        if (!structured) return "";
        if (!events) return "T";
        return eager ? (fresh ? "WW" : "WQ") : (fresh ? "WV" : "WE");
    }
    static final String EVENT_PREFIX = "ONYX_WADB_FG2:";
    static final long EVENT_RETRY_MS = 30_000;
    static String eventReply(boolean active, String result) {
        return EVENT_PREFIX + (active ? "1:" : "0:") + (result == null ? "" : result);
    }
    static final class EventReply {
        final boolean active;
        final String result;
        EventReply(boolean active, String result) {
            this.active = active;
            this.result = result;
        }
    }
    static EventReply parseEventReply(String reply) {
        if (reply == null || !reply.startsWith(EVENT_PREFIX)) return null;
        int start = EVENT_PREFIX.length();
        if (reply.length() < start + 2 || reply.charAt(start + 1) != ':') return null;
        char state = reply.charAt(start);
        if (state != '0' && state != '1') return null;
        return new EventReply(state == '1', reply.substring(start + 2).trim());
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
