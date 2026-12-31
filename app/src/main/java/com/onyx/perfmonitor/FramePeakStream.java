package com.onyx.perfmonitor;

/** Coalesce renderer wakeups without losing the slowest newly presented frame. */
final class FramePeakStream {
    private float pending;
    private String pkg = "";
    private boolean discontinuity;

    synchronized void offer(String target, float peak) {
        if (!pkg.equals(target)) {
            discontinuity = !pkg.isEmpty();
            pkg = target;
            pending = 0;
        }
        if (peak < 0) discontinuity = true;
        pending = Math.max(pending, peak);
    }

    synchronized boolean ready() { return pending > 0 || discontinuity; }

    synchronized boolean drain(OverlayGraphHistory history) {
        boolean changed = false;
        if (discontinuity || pending <= 0) changed = history.append(GraphSegments.GAP);
        if (pending > 0) changed |= history.append(pending);
        pending = 0;
        discontinuity = false;
        return changed;
    }

    /** Per detector, independent of the recorder cursor. A lost cursor is a
     * gap, never an interval from the previous surface to the next one. */
    static final class Cursor {
        private long last;
        private FramePeakStream destination;
        void reset() { last = 0; destination = null; }
        float read(FramePeakStream stream, long[] times, int size) {
            if (stream == null || size < 1) { reset(); return 0; }
            long latest = times[size - 1];
            if (stream != destination || last == 0) {
                destination = stream;
                last = latest;
                return 0;
            }
            if (latest == last) return 0;
            int start = java.util.Arrays.binarySearch(times, 0, size, last);
            last = latest;
            if (start < 0) return -1;
            double peak = 0;
            for (int i = start + 1; i < size; i++) {
                double ms = (times[i] - times[i - 1]) / 1e6;
                if (ms >= FramePacingSummaryCalculator.MIN_VALID_INTERVAL_MS
                        && ms <= FramePacingSummaryCalculator.RECORDING_GAP_THRESHOLD_MS)
                    peak = Math.max(peak, ms);
            }
            return peak == 0 ? -1 : (float) peak;
        }
    }
}
