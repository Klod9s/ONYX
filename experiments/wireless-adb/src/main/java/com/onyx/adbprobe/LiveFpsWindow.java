package com.onyx.adbprobe;

import java.util.NavigableSet;

/** Count only newly observed presentations; reject gaps and reset on layer changes. */
final class LiveFpsWindow {
    private long latest = -1, windowStart = -1, previousRead = -1;
    private int frames;
    private long intervalSum;
    private boolean sawAdvance;

    static final class Result {
        final double fps, intervalMs;
        final boolean advanced, reset;
        Result(double fps, boolean advanced, boolean reset) { this(fps, advanced, reset, -1); }
        Result(double fps, boolean advanced, boolean reset, double intervalMs) {
            this.fps = fps;
            this.intervalMs = intervalMs;
            this.advanced = advanced;
            this.reset = reset;
        }
    }

    void reset() {
        latest = windowStart = previousRead = -1;
        frames = 0;
        intervalSum = 0;
        sawAdvance = false;
    }

    Result accept(NavigableSet<Long> rows, long now) {
        if (rows.isEmpty()) {
            reset();
            return new Result(-1, false, true);
        }
        long newest = rows.last();
        if (latest < 0) {
            latest = newest;
            windowStart = previousRead = now;
            return new Result(-1, false, false);
        }
        // A ring with no overlapping last timestamp can have lost frames.
        // A long wake gap is also not a valid continuous FPS sample.
        if (now <= previousRead || now - previousRead > 750
                || newest < latest || !rows.contains(latest)) {
            reset();
            latest = newest;
            windowStart = previousRead = now;
            return new Result(-1, false, true);
        }
        int added = rows.tailSet(latest, false).size();
        frames += added;
        if (added > 0) intervalSum += newest - latest;
        if (added > 0) sawAdvance = true;
        latest = newest;
        previousRead = now;
        long elapsed = now - windowStart;
        if (elapsed < 1000) return new Result(-1, added > 0, false);
        double fps = frames > 0 ? frames * 1000.0 / elapsed : -1;
        double intervalMs = frames > 0 ? intervalSum / (1e6 * frames) : -1;
        frames = 0;
        intervalSum = 0;
        sawAdvance = false;
        windowStart = now;
        return new Result(fps, added > 0, false, intervalMs);
    }
}
