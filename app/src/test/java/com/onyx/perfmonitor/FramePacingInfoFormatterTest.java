package com.onyx.perfmonitor;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;

import org.junit.Test;

public class FramePacingInfoFormatterTest {

    @Test
    public void explainsMetricDefinitionsAndFrameBasedWindow() {
        FramePacingSummaryCalculator.Result result =
                FramePacingSummaryCalculator.calculate(
                        Arrays.asList(16.667, 20.0, 10_001.0),
                        Arrays.asList(16.667, 16.667, 16.667));
        String info = FramePacingInfoFormatter.build(result);
        assertTrue(info.contains("1.5× the session median"));
        assertTrue(info.contains("1.5× the refresh period"));
        assertTrue(info.contains("3× that batch's recorded refresh period"));
        assertTrue(info.contains("longer than 10 seconds"));
        assertTrue(info.contains("within ±5% of the median"));
        assertTrue(info.contains("overlapping 1,000-frame windows"));
        assertTrue(info.contains("1 recording gaps excluded"));
        assertTrue(info.contains("Frame-level metrics require individual presentation intervals"));
    }

    @Test
    public void explainsMissingFrameAndRefreshData() {
        FramePacingSummaryCalculator.Result result =
                FramePacingSummaryCalculator.calculate(Collections.<Double>emptyList());
        String info = FramePacingInfoFormatter.build(result);
        assertTrue(info.contains("no valid individual frame intervals"));
        assertTrue(info.contains("Jank and big-jank counts are unavailable"));
        assertTrue(info.contains("sampled FPS is not substituted"));
        assertFalse(info.contains("1,000 valid frames; this session has"));
    }

    @Test
    public void explainsPartialRefreshMetadataCoverage() {
        FramePacingSummaryCalculator.Result result =
                FramePacingSummaryCalculator.calculate(
                        Arrays.asList(16.0, 20.0), Collections.singletonList(16.0));
        String info = FramePacingInfoFormatter.build(result);
        assertTrue(info.contains("Refresh-period metadata is available for 1 of 2 valid intervals"));
    }
}
