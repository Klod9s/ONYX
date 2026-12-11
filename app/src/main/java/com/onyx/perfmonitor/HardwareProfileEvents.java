package com.onyx.perfmonitor;

/** UI-only invalidations. Publishers must not perform UI work under their locks. */
final class HardwareProfileEvents {
    static final Signal CALIBRATION_ACCESS = new Signal();
    static final Signal ACCESS = new Signal(true);
    static final Signal PROFILE = new Signal();
    static final Signal SAMPLE = new Signal();
    private static final long WADB_FRESH_MS = 3000L;

    private HardwareProfileEvents() {}

    static final class Signal {
        private volatile Runnable listener;
        private final boolean notifyCalibration;
        Signal() { this(false); }
        Signal(boolean notifyCalibration) { this.notifyCalibration = notifyCalibration; }
        synchronized void set(Runnable next) { listener = next; }
        synchronized void remove(Runnable expected) {
            if (listener == expected) listener = null;
        }
        void fire() {
            if (notifyCalibration) CALIBRATION_ACCESS.fire();
            Runnable next = listener;
            if (next != null) {
                try { next.run(); } catch (RuntimeException ignored) { }
            }
        }
    }

    static long wadbExpiry(OverlayMetricsStore.SampleSnapshot sample, long now) {
        if (sample == null || !"WADB".equals(sample.mode)
                || sample.timestampMs > now || now - sample.timestampMs >= WADB_FRESH_MS) return 0;
        return sample.timestampMs + WADB_FRESH_MS;
    }

    static boolean wadbEvidenceChanged(OverlayMetricsStore.SampleSnapshot previous,
                                       OverlayMetricsStore.SampleSnapshot next, long now) {
        boolean wasWadb = previous != null && "WADB".equals(previous.mode);
        boolean isWadb = next != null && "WADB".equals(next.mode);
        return wasWadb != isWadb || (isWadb && wadbExpiry(previous, now) == 0);
    }
}
