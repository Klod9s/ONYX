package com.onyx.perfmonitor;

/** Main-thread render snapshots. Neither source nor returned arrays may be mutated. */
final class OverlayReadingCache {
    private final RoundedMetricText frameTime = new RoundedMetricText();
    private long lastFps = Long.MIN_VALUE;
    private String fpsText;
    private boolean lastEstimated;
    private String[] base, composed;

    String[] resolve(String[] published, FpsDetector.Result live) {
        if (live == null) {
            // Drop any override so a mode/ownership change cannot retain it.
            base = composed = null;
            return published;
        }
        long fps = Math.round(live.fps);
        boolean estimated = live.estimated();
        if (fpsText == null || fps != lastFps || estimated != lastEstimated) {
            lastFps = fps;
            lastEstimated = estimated;
            fpsText = estimated ? "~" + fps : String.valueOf(fps);
        }
        String frame = estimated ? "--.- ms" : live.averageFrameTimeMs > 0
                ? frameTime.get(live.averageFrameTimeMs, 1, " ms") : published[2];
        String source = live.source;
        if (java.util.Objects.equals(published[0], fpsText)
                && java.util.Objects.equals(published[2], frame)
                && java.util.Objects.equals(published[11], source)) {
            base = composed = null;
            return published;
        }
        if (base == published && composed != null
                && java.util.Objects.equals(composed[0], fpsText)
                && java.util.Objects.equals(composed[2], frame)
                && java.util.Objects.equals(composed[11], source)) return composed;

        // CustomOverlayView may still hold the previous array for its dirty
        // check. Always publish a fresh array when the displayed content changes.
        String[] next = published.clone();
        next[0] = fpsText;
        next[2] = frame;
        next[11] = source;
        base = published;
        composed = next;
        return next;
    }
}
