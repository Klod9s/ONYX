package com.onyx.adbprobe;

/** Diagnostic wall-clock gaps between helper display callbacks while no window exists. */
final class HiddenProbeStats {
    private long start = -1, last, maxGap;
    private int callbacks;

    synchronized void begin(long now) {
        start = last = now;
        maxGap = 0;
        callbacks = 0;
    }

    synchronized void tick(long now) {
        if (start < 0) return;
        maxGap = Math.max(maxGap, now - last);
        last = now;
        callbacks++;
    }

    synchronized String end(long now) {
        if (start < 0) return "No active hidden interval.";
        long duration = Math.max(0, now - start);
        maxGap = Math.max(maxGap, now - last);
        String summary = "Hidden interval: " + duration + " ms; helper display callbacks="
                + callbacks + "; largest callback gap=" + maxGap
                + " ms (including hide/show boundaries).";
        start = -1;
        return summary;
    }
}
