package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

public class FramePercentileCalculatorTest {

    @Test
    public void computesOnePercentLowFromSlowestIndividualFrames() {
        List<Double> intervals = new ArrayList<>();
        for (int i = 0; i < 990; i++) intervals.add(1000.0 / 60.0);
        for (int i = 0; i < 10; i++) intervals.add(20.0);

        assertEquals(50.0,
                FramePercentileCalculator.averageLowFps(intervals, 0.01),
                0.0001);
    }

    @Test
    public void computesPointOnePercentLowWithAtLeastTenSlowFrames() {
        List<Double> intervals = new ArrayList<>();

        for (int i = 0; i < 9990; i++) intervals.add(1000.0 / 60.0);
        for (int i = 0; i < 10; i++) intervals.add(25.0);

        assertEquals(40.0,
                FramePercentileCalculator.averageLowFps(intervals, 0.001),
                0.0001);
    }

    @Test
    public void ignoresInvalidIntervals() {
        List<Double> intervals = new ArrayList<>();

        for (int i = 0; i < 990; i++) {
            intervals.add(1000.0 / 60.0);
        }

        intervals.add(Double.NaN);
        intervals.add(0.0);
        intervals.add(-1.0);

        for (int i = 0; i < 10; i++) {
            intervals.add(20.0);
        }

        assertEquals(50.0,
                FramePercentileCalculator.averageLowFps(intervals, 0.01),
                0.0001);
    }


    @Test
    public void excludesRecordingGapsFromFramePercentiles() {
        List<Double> intervals = new ArrayList<>();

        for (int i = 0; i < 990; i++) {
            intervals.add(1000.0 / 60.0);
        }

        intervals.add(10_001.0);

        for (int i = 0; i < 10; i++) {
            intervals.add(20.0);
        }

        assertEquals(50.0,
                FramePercentileCalculator.averageLowFps(intervals, 0.01),
                0.0001);
    }

    @Test
    public void returnsUnavailableWhenOnePercentSampleHasFewerThanTenFrames() {
        List<Double> intervals = new ArrayList<>();

        for (int i = 0; i < 900; i++) {
            intervals.add(1000.0 / 60.0);
        }

        assertEquals(-1.0,
                FramePercentileCalculator.averageLowFps(intervals, 0.01),
                0.0);
    }

    @Test
    public void returnsUnavailableWhenPointOnePercentSampleHasFewerThanTenFrames() {
        List<Double> intervals = new ArrayList<>();

        for (int i = 0; i < 9000; i++) {
            intervals.add(1000.0 / 60.0);
        }

        assertEquals(-1.0,
                FramePercentileCalculator.averageLowFps(intervals, 0.001),
                0.0);
    }

    @Test
    public void returnsUnavailableWhenNoValidFrameIntervalsExist() {
        assertEquals(-1.0,
                FramePercentileCalculator.averageLowFps(
                        Collections.singletonList(-1.0), 0.01),
                0.0);
        assertTrue(FramePercentileCalculator.averageLowFps(
                Collections.<Double>emptyList(), 0.001) < 0);
    }
    @Test
    public void windowedLowFindsBriefSlowdownHiddenBySessionWidePercentile() {
        List<Double> intervals = new ArrayList<>();
        for (int i = 0; i < 10; i++) intervals.add(25.0);
        for (int i = 0; i < 1990; i++) intervals.add(1000.0 / 60.0);

        assertEquals(50.0,
                FramePercentileCalculator.averageLowFps(intervals, 0.01),
                0.1);
        assertEquals(40.0,
                FramePercentileCalculator.worstWindowedLowFps(intervals, 0.01, 1000),
                0.0001);
    }

    @Test
    public void windowedLowDoesNotJoinIntervalsAcrossRecordingGap() {
        List<Double> intervals = new ArrayList<>();
        for (int i = 0; i < 500; i++) intervals.add(1000.0 / 60.0);
        intervals.add(FramePacingSummaryCalculator.RECORDING_GAP_THRESHOLD_MS + 1);
        for (int i = 0; i < 500; i++) intervals.add(25.0);

        assertEquals(-1.0,
                FramePercentileCalculator.worstWindowedLowFps(intervals, 0.01, 1000),
                0.0);
    }

    @Test
    public void windowedLowIncludesFinalWindowAtEndOfRecordingSegment() {
        List<Double> intervals = new ArrayList<>();
        for (int i = 0; i < 600; i++) intervals.add(1000.0 / 60.0);
        for (int i = 0; i < 1000; i++) intervals.add(25.0);

        assertEquals(40.0,
                FramePercentileCalculator.worstWindowedLowFps(intervals, 0.01, 1000),
                0.0001);
    }

}
