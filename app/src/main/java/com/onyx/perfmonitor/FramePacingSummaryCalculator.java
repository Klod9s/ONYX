package com.onyx.perfmonitor;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Calculates session-wide frame pacing metrics from unique presentation intervals. */
final class FramePacingSummaryCalculator {

    // CSV stores frame intervals to three decimal places (one microsecond).
    static final double MIN_VALID_INTERVAL_MS = 0.001;
    static final double RECORDING_GAP_THRESHOLD_MS = 10_000.0;
    private static final double HITCH_MULTIPLIER = 1.5;
    private static final double JANK_MULTIPLIER = 1.5;
    private static final double BIG_JANK_MULTIPLIER = 3.0;

    private FramePacingSummaryCalculator() {
    }

    static final class Result {
        final double averageFrameTimeMs;
        final double standardDeviationMs;
        final int hitchCount;
        final int jankCount;
        final int bigJankCount;
        final int recordingGapCount;
        final double recordingGapDurationMs;
        final int validIntervalCount;
        final int refreshRateIntervalCount;

        Result(double averageFrameTimeMs, double standardDeviationMs,
               int hitchCount, int jankCount, int bigJankCount,
               int recordingGapCount, double recordingGapDurationMs,
               int validIntervalCount, int refreshRateIntervalCount) {
            this.averageFrameTimeMs = averageFrameTimeMs;
            this.standardDeviationMs = standardDeviationMs;
            this.hitchCount = hitchCount;
            this.jankCount = jankCount;
            this.bigJankCount = bigJankCount;
            this.recordingGapCount = recordingGapCount;
            this.recordingGapDurationMs = recordingGapDurationMs;
            this.validIntervalCount = validIntervalCount;
            this.refreshRateIntervalCount = refreshRateIntervalCount;
        }

        boolean valid() {
            return validIntervalCount > 0;
        }

        boolean hasRefreshRateData() {
            return refreshRateIntervalCount > 0;
        }
    }

    /**
     * Calculates frame-time statistics and event counts. Refresh periods are
     * aligned with intervals; each period represents the SurfaceFlinger batch
     * in which its intervals were captured. Missing periods leave jank metrics
     * unavailable for those intervals, but do not affect FPS/frame-time metrics.
     */
    static Result calculate(List<Double> intervals, List<Double> refreshPeriodsMs) {
        if (intervals == null || intervals.isEmpty()) {
            return unavailable();
        }

        int n = intervals.size();
        double[] usable = new double[n];
        int count = 0;
        int gaps = 0;
        double gapDuration = 0;
        double total = 0;
        int janks = 0;
        int bigJanks = 0;
        int refreshCount = 0;

        boolean primitiveIntervals = intervals instanceof SessionData.DoubleList;
        double[] ivRaw = primitiveIntervals ? ((SessionData.DoubleList) intervals).rawArray() : null;

        boolean hasRefreshList = refreshPeriodsMs != null && !refreshPeriodsMs.isEmpty();
        boolean primitiveRefresh = refreshPeriodsMs instanceof SessionData.DoubleList;
        double[] rfRaw = primitiveRefresh ? ((SessionData.DoubleList) refreshPeriodsMs).rawArray() : null;
        int rfSize = hasRefreshList ? refreshPeriodsMs.size() : 0;

        for (int i = 0; i < n; i++) {
            double value;
            if (primitiveIntervals) {
                value = ivRaw[i];
            } else {
                Double boxed = intervals.get(i);
                if (boxed == null) continue;
                value = boxed;
            }
            if (!Double.isFinite(value) || value < MIN_VALID_INTERVAL_MS) continue;

            if (value > RECORDING_GAP_THRESHOLD_MS) {
                gaps++;
                gapDuration += value;
                continue;
            }

            usable[count++] = value;
            total += value;

            if (i < rfSize) {
                double refresh;
                if (primitiveRefresh) {
                    refresh = rfRaw[i];
                } else {
                    Double boxedRefresh = refreshPeriodsMs.get(i);
                    refresh = boxedRefresh == null ? -1 : boxedRefresh;
                }
                if (Double.isFinite(refresh) && refresh > 0) {
                    refreshCount++;
                    if (value > refresh * JANK_MULTIPLIER) janks++;
                    if (value > refresh * BIG_JANK_MULTIPLIER) bigJanks++;
                }
            }
        }

        if (count == 0) {
            return new Result(-1, -1, -1, -1, -1, gaps, gapDuration, 0, 0);
        }

        double average = total / count;
        double squaredDifferenceTotal = 0;
        for (int i = 0; i < count; i++) {
            double difference = usable[i] - average;
            squaredDifferenceTotal += difference * difference;
        }
        double standardDeviation = Math.sqrt(squaredDifferenceTotal / count);

        Arrays.sort(usable, 0, count);
        int middle = count >>> 1;
        double median = (count & 1) == 0
                ? (usable[middle - 1] + usable[middle]) / 2.0
                : usable[middle];

        double hitchThreshold = median * HITCH_MULTIPLIER;
        int lo = 0;
        int hi = count;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (usable[mid] <= hitchThreshold) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        int hitches = count - lo;

        return new Result(average, standardDeviation, hitches,
                refreshCount > 0 ? janks : -1,
                refreshCount > 0 ? bigJanks : -1,
                gaps, gapDuration, count, refreshCount);
    }

    /** Reuses primitive scratch space for the live window; session analysis is unchanged. */
    static final class LiveWindow {
        private double[] sorted = new double[128];

        Result calculate(long[] timestamps, int first, int last, double refreshMs) {
            int capacity = last - first;
            if (capacity <= 0) return unavailable();
            if (sorted.length < capacity) sorted = new double[capacity];
            int count = 0, gaps = 0, janks = 0, bigJanks = 0;
            double total = 0, gapDuration = 0;
            boolean hasRefresh = Double.isFinite(refreshMs) && refreshMs > 0;
            for (int i = first + 1; i <= last; i++) {
                double ms = (timestamps[i] - timestamps[i - 1]) / 1_000_000.0;
                if (ms < MIN_VALID_INTERVAL_MS) continue;
                if (ms > RECORDING_GAP_THRESHOLD_MS) {
                    gaps++;
                    gapDuration += ms;
                    continue;
                }
                sorted[count++] = ms;
                total += ms;
                if (hasRefresh) {
                    if (ms > refreshMs * JANK_MULTIPLIER) janks++;
                    if (ms > refreshMs * BIG_JANK_MULTIPLIER) bigJanks++;
                }
            }
            if (count == 0) return new Result(-1, -1, -1, -1, -1, gaps, gapDuration, 0, 0);
            double average = total / count, squared = 0;
            for (int i = 0; i < count; i++) {
                double diff = sorted[i] - average;
                squared += diff * diff;
            }
            Arrays.sort(sorted, 0, count);
            int middle = count / 2;
            double median = count % 2 == 0
                    ? (sorted[middle - 1] + sorted[middle]) / 2.0 : sorted[middle];
            int hitches = 0;
            for (int i = 0; i < count; i++)
                if (sorted[i] > median * HITCH_MULTIPLIER) hitches++;
            return new Result(average, Math.sqrt(squared / count), hitches,
                    hasRefresh ? janks : -1, hasRefresh ? bigJanks : -1,
                    gaps, gapDuration, count, hasRefresh ? count : 0);
        }
    }

    /** Compatibility overload for callers/tests without refresh-rate metadata. */
    static Result calculate(List<Double> intervals) {
        return calculate(intervals, Collections.<Double>emptyList());
    }

    private static Result unavailable() {
        return new Result(-1, -1, -1, -1, -1, 0, 0, 0, 0);
    }
}