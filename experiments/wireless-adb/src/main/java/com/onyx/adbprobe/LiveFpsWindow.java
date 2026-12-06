package com.onyx.adbprobe;

import java.util.NavigableSet;

/** Count only newly observed presentations; reject gaps and reset on layer changes. */
final class LiveFpsWindow {
    private long latest = -1, windowStart = -1, previousRead = -1;
    private int frames;
    private boolean sawAdvance;

    static final class Result {
        final double fps;
        final boolean advanced, reset;
        Result(double fps, boolean advanced, boolean reset) {
            this.fps = fps;
            this.advanced = advanced;
            this.reset = reset;
        }
    }

    void reset() {
        latest = windowStart = previousRead = -1;
        frames = 0;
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
        if (added > 0) sawAdvance = true;
        latest = newest;
        previousRead = now;
        long elapsed = now - windowStart;
        if (elapsed < 1000) return new Result(-1, added > 0, false);
        double fps = sawAdvance ? frames * 1000.0 / elapsed : -1;
        frames = 0;
        windowStart = now;
        return new Result(fps, added > 0, false);
    }
}
