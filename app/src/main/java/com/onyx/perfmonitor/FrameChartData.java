package com.onyx.perfmonitor;

import java.util.Arrays;

/** Immutable view over the session arrays. One peak index per 64 frames. */
final class FrameChartData {
    private static final int BLOCK = 64;
    private final SessionData.DoubleList frames;
    private final int[] peaks, gaps;
    final int count;
    final double average, minimum, maximum;

    FrameChartData(SessionData session) {
        this(session.frameIntervalsMs, session.frameCaptureGapIndices);
    }

    FrameChartData(SessionData.DoubleList values, java.util.Set<Integer> captureGaps) {
        frames = values;
        count = frames.size();
        peaks = new int[(count + BLOCK - 1) / BLOCK];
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
            int b = i / BLOCK;
            if (peaks[b] < 0 || ms > frames.getDouble(peaks[b])) peaks[b] = i;
        }
        gaps = Arrays.copyOf(breaks, n);
        Arrays.sort(gaps);
        average = valid == 0 ? 0 : total / valid;
        minimum = valid == 0 ? 0 : min;
        maximum = max;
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

    int peak(int start, int end) {
        int best = -1;
        double high = 0;
        for (int i = start; i < end;) {
            int candidate;
            if (i % BLOCK == 0 && i + BLOCK <= end) {
                candidate = peaks[i / BLOCK];
                i += BLOCK;
            } else candidate = i++;
            if (candidate >= 0 && value(candidate) > high) {
                best = candidate;
                high = value(candidate);
            }
        }
        return best;
    }
}
