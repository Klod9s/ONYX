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

        assertEquals(48.0,
                FramePercentileCalculator.averageLowFps(intervals, 0.01),
                0.0001);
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
        for (int i = 0; i < 1590; i++) intervals.add(1000.0 / 60.0);
        for (int i = 0; i < 10; i++) intervals.add(25.0);

        assertEquals(40.0,
                FramePercentileCalculator.worstWindowedLowFps(intervals, 0.01, 1000),
                0.0001);
    }


    // Same vector as Hydra's CSV test. The final window includes all ten stalls.
    @Test public void mixedFrameTimesAndLastWindowMatchHydra() {
        List<Double> iv = new ArrayList<>(Collections.nCopies(1990, 10.0));
        iv.addAll(Collections.nCopies(5, 20.0));
        iv.addAll(Collections.nCopies(5, 40.0));
        assertEquals(50.0, FramePercentileCalculator.averageLowFps(iv, .01), 1e-9);
        assertEquals(10000.0 / 300, FramePercentileCalculator.worstWindowedLowFps(iv, .01, 1000), 1e-9);
    }

    @Test public void legacyNativeCorrectionHonorsCountAndCaptureBreaks() {
        double[] raw = new double[1201];
        java.util.Arrays.fill(raw, 10);
        raw[1200] = 5000; // spare capacity
        java.util.Arrays.fill(raw, 1195, 1200, 30);
        int[] breaks = {600, 500};
        double[] stats = new double[11];
        stats[0] = 7;
        FramePercentileCalculator.fillFrameLows(stats, raw, 1200, breaks, 1, .01, 1000);
        assertEquals(7, stats[0], 0);
        assertEquals(12000.0 / 220, stats[9], 1e-9);
        assertEquals(-1, stats[10], 0);
        FramePercentileCalculator.fillFrameLows(stats, raw, 1200, null, 0, .01, 1000);
        assertEquals(50.0, stats[10], 1e-9);
    }
}
