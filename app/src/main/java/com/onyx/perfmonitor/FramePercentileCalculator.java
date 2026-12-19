package com.onyx.perfmonitor;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/** Calculates benchmark lows from individual frame presentation intervals. */
final class FramePercentileCalculator {

    private static final int MIN_PERCENTILE_FRAME_COUNT = 10;

    private FramePercentileCalculator() {
    }

    /**
     * Worst percentile low inside any sliding window of the session, which is
     * what a player actually experiences. A 10-minute run's whole-session 1%
     * low can hide a five-second stutter completely.
     *
     * @param windowFrameCount frames per window; use ~1000 for roughly 10 s at 100 fps
     */
    static double worstWindowedLowFps(
            List<Double> frameIntervalsMs, double percentile, int windowFrameCount) {
        return worstWindowedLowFps(
                frameIntervalsMs, percentile, windowFrameCount, Collections.<Integer>emptySet());
    }

    static double worstWindowedLowFps(
            List<Double> frameIntervalsMs,
            double percentile,
            int windowFrameCount,
            Set<Integer> captureGapIndices) {
        if (frameIntervalsMs == null || frameIntervalsMs.isEmpty()
                || windowFrameCount < MIN_PERCENTILE_FRAME_COUNT
                || windowFrameCount > frameIntervalsMs.size()
                || !Double.isFinite(percentile)
                || percentile <= 0 || percentile > 1) {
            return -1;
        }

        // Sort capture-gap indices once so the hot loop does zero Integer boxing.
        int[] gapIndices = null;
        int gapCount = 0;
        if (captureGapIndices != null && !captureGapIndices.isEmpty()) {
            gapIndices = new int[captureGapIndices.size()];
            for (Integer idx : captureGapIndices) {
                if (idx != null && idx >= 0) gapIndices[gapCount++] = idx;
            }
            if (gapCount > 1) Arrays.sort(gapIndices, 0, gapCount);
        }

        boolean primitive = frameIntervalsMs instanceof SessionData.DoubleList;
        double[] raw = primitive ? ((SessionData.DoubleList) frameIntervalsMs).rawArray() : null;
        int n = frameIntervalsMs.size();

        return windowed(frameIntervalsMs, raw, n, percentile, windowFrameCount, gapIndices, gapCount);
    }

    private static double windowed(List<Double> frameIntervalsMs, double[] raw, int n,
            double percentile, int windowFrameCount, int[] gapIndices, int gapCount) {
        boolean primitive = raw != null;
        // A window must be long enough for the percentile to be meaningful.
        int minimum = (int) Math.ceil(MIN_PERCENTILE_FRAME_COUNT / percentile);
        if (windowFrameCount < minimum) return -1;

        int k = (int) Math.ceil(windowFrameCount * percentile);
        int step = Math.max(1, windowFrameCount / 2);

        double[] ring = new double[windowFrameCount];
        double[] heap = new double[k];
        double worst = -1;
        int segLen = 0;
        int lastEvaluatedEnd = -1;
        int gapCursor = 0;

        for (int i = 0; i < n; i++) {
            if (gapCount > 0) {
                while (gapCursor < gapCount && gapIndices[gapCursor] < i) gapCursor++;
                if (gapCursor < gapCount && gapIndices[gapCursor] == i && segLen > 0) {
                    if (segLen >= windowFrameCount && lastEvaluatedEnd != segLen) {
                        double low = topKLowFps(ring, windowFrameCount, heap, k);
                        if (low >= 0 && (worst < 0 || low < worst)) worst = low;
                    }
                    segLen = 0;
                    lastEvaluatedEnd = -1;
                }
            }

            double interval;
            if (primitive) {
                interval = raw[i];
            } else {
                Double boxed = frameIntervalsMs.get(i);
                if (boxed == null) continue;
                interval = boxed;
            }

            if (!Double.isFinite(interval) || interval < FramePacingSummaryCalculator.MIN_VALID_INTERVAL_MS) continue;

            if (interval > FramePacingSummaryCalculator.RECORDING_GAP_THRESHOLD_MS) {
                if (segLen > 0) {
                    if (segLen >= windowFrameCount && lastEvaluatedEnd != segLen) {
                        double low = topKLowFps(ring, windowFrameCount, heap, k);
                        if (low >= 0 && (worst < 0 || low < worst)) worst = low;
                    }
                    segLen = 0;
                    lastEvaluatedEnd = -1;
                }
                continue;
            }

            ring[segLen % windowFrameCount] = interval;
            segLen++;

            if (segLen >= windowFrameCount && (segLen - windowFrameCount) % step == 0) {
                double low = topKLowFps(ring, windowFrameCount, heap, k);
                if (low >= 0 && (worst < 0 || low < worst)) worst = low;
                lastEvaluatedEnd = segLen;
            }
        }

        // Align one final window to the segment end so a short slowdown
        // near the end is not missed by the fixed half-window stride.
        if (segLen >= windowFrameCount && lastEvaluatedEnd != segLen) {
            double low = topKLowFps(ring, windowFrameCount, heap, k);
            if (low >= 0 && (worst < 0 || low < worst)) worst = low;
        }

        return worst;
    }

    /**
     * Returns frames per elapsed second for the slowest requested fraction of
     * frames. Invalid intervals are ignored; -1 means insufficient usable data.
     *
     * @param frameIntervalsMs individual presentation-to-presentation intervals
     * @param percentile fraction in the range (0, 1], e.g. 0.01 for 1%
     */
    static double averageLowFps(List<Double> frameIntervalsMs, double percentile) {
        if (frameIntervalsMs == null || frameIntervalsMs.isEmpty()
                || !Double.isFinite(percentile)
                || percentile <= 0 || percentile > 1) {
            return -1;
        }

        boolean primitive = frameIntervalsMs instanceof SessionData.DoubleList;
        double[] raw = primitive ? ((SessionData.DoubleList) frameIntervalsMs).rawArray() : null;
        int n = frameIntervalsMs.size();

        return average(frameIntervalsMs, raw, n, percentile);
    }

    private static double average(List<Double> frameIntervalsMs, double[] raw, int n, double percentile) {
        boolean primitive = raw != null;
        int minimumTotalFrameCount =
                (int) Math.ceil(MIN_PERCENTILE_FRAME_COUNT / percentile);

        int validCount = 0;
        for (int i = 0; i < n; i++) {
            double interval;
            if (primitive) {
                interval = raw[i];
            } else {
                Double boxed = frameIntervalsMs.get(i);
                if (boxed == null) continue;
                interval = boxed;
            }
            if (isValidInterval(interval)) validCount++;
        }

        if (validCount < minimumTotalFrameCount) return -1;

        int count = (int) Math.ceil(validCount * percentile);
        double[] heap = new double[count];
        int filled = 0;
        boolean heapBuilt = false;

        for (int i = 0; i < n; i++) {
            double interval;
            if (primitive) {
                interval = raw[i];
            } else {
                Double boxed = frameIntervalsMs.get(i);
                if (boxed == null) continue;
                interval = boxed;
            }
            if (!isValidInterval(interval)) continue;

            if (filled < count) {
                heap[filled++] = interval;
            } else {
                if (!heapBuilt) {
                    buildMinHeap(heap, count);
                    heapBuilt = true;
                }
                if (interval > heap[0]) {
                    heap[0] = interval;
                    siftDown(heap, 0, count);
                }
            }
        }

        return meanLowFpsFromLargestIntervals(heap, count);
    }

    // Older packaged native libraries still calculate arithmetic means of FPS.
    // Reuse the input arrays without copying or boxing the entire recording.
    static void fillFrameLows(double[] stats, double[] raw, int count, int[] gaps, int gapCount,
            double percentile, int window) {
        stats[9] = stats[10] = -1;
        if (!Double.isFinite(percentile) || percentile <= 0 || percentile > 1) return;
        stats[9] = average(null, raw, count, percentile);
        if (window < MIN_PERCENTILE_FRAME_COUNT || window > count) return;
        int[] sorted = gapCount > 0 ? Arrays.copyOf(gaps, gapCount) : null;
        if (sorted != null) Arrays.sort(sorted);
        stats[10] = windowed(null, raw, count, percentile, window, sorted, gapCount);
    }

    private static double topKLowFps(double[] window, int windowSize, double[] heap, int k) {
        System.arraycopy(window, 0, heap, 0, k);
        if (k < windowSize) {
            buildMinHeap(heap, k);
            for (int i = k; i < windowSize; i++) {
                double interval = window[i];
                if (interval > heap[0]) {
                    heap[0] = interval;
                    siftDown(heap, 0, k);
                }
            }
        }
        return meanLowFpsFromLargestIntervals(heap, k);
    }

    private static double meanLowFpsFromLargestIntervals(double[] heap, int k) {
        // Sum the selected frame times in the same order as Rust and Hydra.
        Arrays.sort(heap, 0, k);
        double elapsedMs = 0;
        for (int i = k - 1; i >= 0; i--) elapsedMs += heap[i];
        return 1000.0 * k / elapsedMs;
    }

    private static boolean isValidInterval(double interval) {
        return Double.isFinite(interval)
                && interval >= FramePacingSummaryCalculator.MIN_VALID_INTERVAL_MS
                && interval <= FramePacingSummaryCalculator.RECORDING_GAP_THRESHOLD_MS;
    }

    private static void buildMinHeap(double[] heap, int size) {
        for (int i = (size >>> 1) - 1; i >= 0; i--) {
            siftDown(heap, i, size);
        }
    }

    private static void siftDown(double[] heap, int index, int size) {
        double value = heap[index];
        int half = size >>> 1;
        while (index < half) {
            int child = (index << 1) + 1;
            double minVal = heap[child];
            int right = child + 1;
            if (right < size && heap[right] < minVal) {
                child = right;
                minVal = heap[right];
            }
            if (value <= minVal) break;
            heap[index] = minVal;
            index = child;
        }
        heap[index] = value;
    }
}