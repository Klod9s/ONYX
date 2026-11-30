package com.onyx.perfmonitor;

import java.util.Locale;

/** Builds the methodology and data-availability explanation for frame pacing metrics. */
final class FramePacingInfoFormatter {
    private FramePacingInfoFormatter() {
    }

    static String build(FramePacingSummaryCalculator.Result result) {
        StringBuilder message = new StringBuilder();
        if (result == null || result.validIntervalCount == 0) {
            message.append("Frame-level metrics are unavailable: no valid individual frame "
                    + "intervals were collected for this session.");
        } else {
            message.append(String.format(Locale.US, "%d valid frame intervals analyzed.",
                    result.validIntervalCount));
            if (result.recordingGapCount > 0) {
                message.append(String.format(Locale.US,
                        "\n%d recording gaps excluded (%.1f s total).",
                        result.recordingGapCount, result.recordingGapDurationMs / 1000.0));
            }
            if (result.validIntervalCount < 1000) {
                message.append(String.format(Locale.US,
                        "\nFrame lows require at least 1,000 valid frames; this session has %d.",
                        result.validIntervalCount));
            }
        }
        message.append("\n\nMETHODOLOGY")
                .append("\nAverage frame time: arithmetic mean of valid individual frame intervals.")
                .append("\nFrame-time variation: population standard deviation of those intervals.")
                .append("\nHitches: intervals greater than 1.5× the session median frame interval.")
                .append("\nJank: intervals greater than 1.5× the refresh period recorded for their capture batch.")
                .append("\nBig jank: intervals greater than 3× that batch's recorded refresh period.")
                .append("\nRecording gap: an interval longer than 10 seconds; counted separately and excluded from frame statistics.")
                .append("\nFPS stability: sampled FPS readings within ±5% of the median sampled FPS.")
                .append("\n1% frame low: arithmetic mean FPS of the slowest 1% of individual frames.")
                .append("\nWorst 1% / 1,000 frames: the lowest 1% frame low across overlapping 1,000-frame windows; windows never cross recording gaps.");
        if (result == null || result.refreshRateIntervalCount == 0) {
            message.append("\n\nJank and big-jank counts are unavailable because no valid refresh-period metadata was captured.");
        } else if (result.refreshRateIntervalCount < result.validIntervalCount) {
            message.append(String.format(Locale.US,
                    "\n\nRefresh-period metadata is available for %d of %d valid intervals; jank counts use only those intervals.",
                    result.refreshRateIntervalCount, result.validIntervalCount));
        }
        message.append("\n\nFrame-level metrics require individual presentation intervals. If the device or active FPS source does not provide them, those metrics remain unavailable; sampled FPS is not substituted.");
        return message.toString();
    }
}
