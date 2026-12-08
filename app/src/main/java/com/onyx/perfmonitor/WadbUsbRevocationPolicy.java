package com.onyx.perfmonitor;

/** Callback is a negative signal only; successful registration never proves delivery. */
final class WadbUsbRevocationPolicy {
    private WadbUsbRevocationPolicy() {}
    static boolean revokes(int enabled, int transport) {
        return enabled == 0 && transport == 0;
    }

    // Preserve the existing verification cadence. Detached helpers cannot rely
    // on the app's own observer, and a callback may be lost on vendor ROMs.
    static boolean needsPeriodicRead(boolean contentObserver, boolean detached) {
        return !contentObserver || detached;
    }
}
