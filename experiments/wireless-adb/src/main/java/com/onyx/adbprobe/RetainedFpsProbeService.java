package com.onyx.adbprobe;

/** Same-process service keeps the retained helper's exact owner PID valid. */
public final class RetainedFpsProbeService extends FpsProbeService {
    private static String key;
    private static OfflineHelperProbe.Session offered;
    static synchronized void offer(String session, OfflineHelperProbe.Session helper) {
        if (offered != null) throw new IllegalStateException("Retained service already pending");
        key = session; offered = helper;
    }
    static synchronized OfflineHelperProbe.Session take(String session) {
        if (!session.equals(key)) return null;
        OfflineHelperProbe.Session value = offered;
        key = null; offered = null;
        return value;
    }
    static synchronized void clear(String session) {
        if (session != null && session.equals(key)) { key = null; offered = null; }
    }
}
