package com.onyx.perfmonitor;

/** Coalesce renderer wakeups without losing the slowest newly presented frame. */
final class FramePeakStream {
    private float pending;
    private String pkg = "", source;
    private int owner, count;
    private long durationNs;
    private boolean discontinuity;
    private long lastPointAt = -1;
    private int displayedFps = -1;

    synchronized void offer(String target, int generation, FpsDetector.Result result) {
        if (!pkg.equals(target) || generation != owner || !java.util.Objects.equals(source, result.source)) {
            discontinuity = !pkg.isEmpty();
            pkg = target;
            source = result.source;
            owner = generation;
            pending = 0;
            count = 0;
            durationNs = 0;
            displayedFps = -1;
            lastPointAt = -1;
        }
        discontinuity |= result.peakGap || result.peakMs < 0;
        pending = Math.max(pending, result.peakMs);
        count += result.peakCount;
        durationNs += result.peakDurationNs;
    }

    synchronized boolean ready() { return pending > 0 || discontinuity; }

    synchronized boolean drain(OverlayGraphHistory history, long now) {
        // A UI deadline can race the timestamp worker. Only age out after the normal
        // graph watchdog interval. A known break in the timestamp sequence wins.
        if (!ready() && lastPointAt >= 0 && now - lastPointAt < OverlayRefreshPolicy.GRAPH_MS)
            return false;
        boolean changed = false;
        if (discontinuity || pending <= 0) changed = history.append(GraphSegments.GAP);
        if (pending > 0) {
            changed |= history.append(pending);
            lastPointAt = now;
        }
        // Divide total frames by elapsed time, never by just the slowest interval.
        double rate = durationNs > 0 ? count * 1e9 / durationNs : -1;
        displayedFps = rate > 0 && rate <= 360 ? (int) Math.round(rate) : -1;
        pending = 0;
        count = 0;
        durationNs = 0;
        discontinuity = false;
        return changed;
    }

    synchronized int fps(String currentSource, long now) {
        return displayedFps >= 0 && now - lastPointAt < OverlayRefreshPolicy.GRAPH_MS
                && java.util.Objects.equals(source, currentSource)
                && OverlayMetricsStore.isCurrentGeneration(owner) ? displayedFps : -1;
    }

    /** Per detector, independent of the recorder cursor. Only consecutive
     * timestamps present in the same batch can contribute measured intervals. */
    static final class Cursor {
        private long last;
        int count;
        long durationNs;
        boolean gap;
        private FramePeakStream destination;
        void reset() { last = 0; destination = null; }
        float read(FramePeakStream stream, long[] times, int size) {
            count = 0;
            durationNs = 0;
            gap = false;
            if (stream == null || size < 1) { reset(); return 0; }
            long latest = times[size - 1];
            if (stream != destination || last == 0) {
                destination = stream;
                last = latest;
                return 0;
            }
            if (latest == last) return 0;
            if (latest < last) { last = latest; return -1; }
            int start = java.util.Arrays.binarySearch(times, 0, size, last);
            if (start < 0) {
                // A short buffer wrap can still supply a valid peak for this update.
                // Only break the line if the uncovered time spans the graph timeout.
                // Never count an interval across the missing cursor.
                start = ~start;
                gap = times[start] - last >= OverlayRefreshPolicy.GRAPH_MS * 1_000_000L;
            }
            last = latest;
            double peak = 0;
            for (int i = start + 1; i < size; i++) {
                double ms = (times[i] - times[i - 1]) / 1e6;
                if (ms >= FramePacingSummaryCalculator.MIN_VALID_INTERVAL_MS
                        && ms <= FramePacingSummaryCalculator.RECORDING_GAP_THRESHOLD_MS) {
                    peak = Math.max(peak, ms);
                    count++;
                    durationNs += times[i] - times[i - 1];
                }
            }
            return peak == 0 ? -1 : (float) peak;
        }
    }
}
