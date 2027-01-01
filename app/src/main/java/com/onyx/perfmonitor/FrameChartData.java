package com.onyx.perfmonitor;

import java.util.Arrays;

/** Immutable view over the session arrays. A range tree over frame blocks keeps zoom queries bounded. */
final class FrameChartData {
    private static final int BLOCK = 16;
    private final SessionData.DoubleList frames;
    private final int[] peaks, gaps;
    private final double[] seconds;
    final int count;
    final double average, minimum, maximum;

    FrameChartData(SessionData session) {
        this(session.frameIntervalsMs, session.frameCaptureGapIndices, session.times, session.frameBatchEnds);
    }

    FrameChartData(SessionData.DoubleList values, java.util.Set<Integer> captureGaps) {
        this(values, captureGaps, java.util.Collections.emptyList(), java.util.Collections.emptyList());
    }

    FrameChartData(SessionData.DoubleList values, java.util.Set<Integer> captureGaps,
                   java.util.List<Double> times, java.util.List<Double> ends) {
        frames = values;
        count = frames.size();
        int blocks = (count + BLOCK - 1) / BLOCK;
        peaks = new int[2 * blocks];
        Arrays.fill(peaks, -1);
        int[] breaks = new int[captureGaps.size() + 4];
        int n = 0;
        for (int index : captureGaps) breaks[n++] = index;
        double total = 0, min = Double.POSITIVE_INFINITY, max = 0;
        int valid = 0;
        for (int i = 0; i < count; i++) {
            double ms = value(i);
            if (!(ms > 0)) {
                if (n == breaks.length) breaks = Arrays.copyOf(breaks, n * 2);
                breaks[n++] = i;
                continue;
            }
            valid++;
            total += ms;
            min = Math.min(min, ms);
            max = Math.max(max, ms);
            int b = blocks + i / BLOCK;
            if (peaks[b] < 0 || ms > frames.getDouble(peaks[b])) peaks[b] = i;
        }
        for (int i = blocks - 1; i > 0; i--)
            peaks[i] = higher(peaks[i * 2], peaks[i * 2 + 1]);
        gaps = Arrays.copyOf(breaks, n);
        Arrays.sort(gaps);
        average = valid == 0 ? 0 : total / valid;
        minimum = valid == 0 ? 0 : min;
        maximum = max;
        seconds = new double[count];
        // A row timestamps the batch, not individual frames. Group repeated legacy
        // timestamps, then work back from each anchor using measured durations.
        int from = 0;
        double previous = 0;
        for (int row = 0, rows = Math.min(times.size(), ends.size()); row < rows; row++) {
            double at = times.get(row);
            if (!Double.isFinite(at)) continue;
            while (row + 1 < rows && times.get(row + 1) <= at) row++;
            int to = Math.min(count, ends.get(row).intValue());
            if (to <= from) continue;
            previous = anchor(from, to, previous, at);
            from = to;
        }
        if (from < count) anchor(from, count, previous, Double.NaN);
    }

    private double anchor(int from, int to, double previous, double at) {
        double elapsed = 0;
        for (int i = from; i < to; i++) {
            elapsed += Math.max(0, value(i)) / 1000;
            seconds[i] = elapsed;
        }
        // Avoid backwards time when delayed batches overlap. Never stretch a
        // short batch across a capture gap or change the actual interval values.
        if (!Double.isFinite(at) || at <= previous) at = previous + elapsed;
        double length = Math.min(elapsed, at - previous);
        double scale = elapsed > 0 ? length / elapsed : 0;
        for (int i = from; i < to; i++) seconds[i] = at - (elapsed - seconds[i]) * scale;
        return at;
    }

    double time(int index) { return seconds[index]; }

    int lowerBound(double time) {
        int lo = 0, hi = count;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (seconds[mid] < time) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    int nearest(double time) {
        int right = lowerBound(time);
        if (right < count && seconds[right] == time) return value(right) > 0 ? right : -1;
        if (right == 0 || right == count || gap(right, right + 1)) return -1;
        int best = time - seconds[right - 1] <= seconds[right] - time ? right - 1 : right;
        return value(best) > 0 ? best : -1;
    }

    double value(int i) {
        double ms = frames.getDouble(i);
        return ms >= FramePacingSummaryCalculator.MIN_VALID_INTERVAL_MS
                && ms <= FramePacingSummaryCalculator.RECORDING_GAP_THRESHOLD_MS ? ms : -1;
    }

    boolean gap(int start, int end) {
        int i = Arrays.binarySearch(gaps, start);
        return i >= 0 || (~i < gaps.length && gaps[~i] < end);
    }

    private int higher(int a, int b) {
        if (a < 0) return b;
        if (b < 0) return a;
        double x = frames.getDouble(a), y = frames.getDouble(b);
        return x == y ? Math.min(a, b) : x > y ? a : b;
    }

    int peak(int start, int end) {
        int best = -1;
        while (start < end && start % BLOCK != 0) {
            if (value(start) > 0) best = higher(best, start);
            start++;
        }
        while (end > start && end % BLOCK != 0) {
            end--;
            if (value(end) > 0) best = higher(best, end);
        }
        int left = peaks.length / 2 + start / BLOCK;
        int right = peaks.length / 2 + end / BLOCK;
        while (left < right) {
            if ((left & 1) != 0) best = higher(best, peaks[left++]);
            if ((right & 1) != 0) best = higher(best, peaks[--right]);
            left >>= 1;
            right >>= 1;
        }
        return best;
    }
}
