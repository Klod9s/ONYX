package com.onyx.perfmonitor;

import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import org.junit.Test;
import static org.junit.Assert.*;

public class ChartTimelineTest {
    @Test public void batchesRespectTimeGapsAndKeepMeasuredPeaks() {
        SessionData.DoubleList values = new SessionData.DoubleList();
        for (double ms : new double[]{16, 100, 16, 20, 20}) values.addDouble(ms);
        FrameChartData data = new FrameChartData(values, Collections.singleton(3),
                Arrays.asList(1., 2., 6.), Arrays.asList(3., 3., 5.));
        assertEquals(.984, data.time(1), .00001);
        assertEquals(1, data.time(2), .00001);
        assertEquals(5.98, data.time(3), .00001);
        assertEquals(-1, data.nearest(3));
        assertEquals(1, data.nearest(.984));
        assertEquals(100, data.value(data.peak(data.lowerBound(.9), data.lowerBound(1))), 0);
        assertEquals(5, data.lowerBound(7));
    }

    @Test public void coarseAndOverlappingBatchesKeepTimeOrder() {
        SessionData.DoubleList values = new SessionData.DoubleList();
        for (int i = 0; i < 6; i++) values.addDouble(20);
        FrameChartData data = new FrameChartData(values, Collections.emptySet(),
                Arrays.asList(1., 1., 1.01), Arrays.asList(2., 4., 6.));
        for (int i = 1; i < 6; i++) assertTrue(data.time(i) > data.time(i - 1));
        assertEquals(1.01, data.time(5), .00001);
        assertEquals(20, data.average, 0);
    }

    @Test public void nearestReadsOnlyRealValidSamples() {
        java.util.List<Double> times = Arrays.asList(0., 1., 3., 4.);
        BitSet valid = new BitSet();
        assertEquals(-1, ChartTimeline.nearest(times, valid, 2));
        valid.set(0);
        valid.set(2);
        assertEquals(0, ChartTimeline.nearest(times, valid, 1));
        assertEquals(2, ChartTimeline.nearest(times, valid, 2.1));
        assertEquals(2, ChartTimeline.nearest(times, valid, 5));
    }

    @Test public void onlyActiveChartOwnsTheLabelEvenAtTheSameTime() {
        ChartTimeline pane = new ChartTimeline(0, 30);
        Object fps = new Object(), frames = new Object();
        pane.tap(fps, 12);
        pane.inspect(frames, 12);
        assertTrue(pane.showsLabel(frames));
        assertFalse(pane.showsLabel(fps));
        pane.release();
        assertTrue(pane.showsLabel(fps));
        pane.tap(frames, 12);
        assertTrue(pane.showsLabel(frames));
        assertFalse(pane.showsLabel(fps));
        pane.tap(frames, 12);
        assertFalse(pane.showsLabel(frames));
        assertTrue(Double.isNaN(pane.cursor));
        assertEquals("01:02.007", ChartTimeline.label(62.007, true));
        assertEquals("1:01:01.023", ChartTimeline.label(3661.023, true));
    }

    @Test public void sensorBlocksKeepFirstExtremaAndIgnoreMissingReadings() {
        double[] series = new double[35];
        Arrays.fill(series, 60);
        series[1] = -1;
        series[5] = series[15] = 1;
        series[3] = series[6] = 85;
        series[32] = 101;
        ChartExtrema index = new ChartExtrema(series, series.length);
        for (int i = 0; i < series.length; i++) if (series[i] >= 0) index.include(i);
        assertEquals(5, index.low(0));
        assertEquals(3, index.high(0));
        assertEquals(16, index.high(16));
        assertEquals(32, index.high(32));
        assertEquals(33, index.low(32));
    }

    @Test public void indexedPeaksMatchDirectScanWithTiesGapsAndPartialBlocks() {
        java.util.Random random = new java.util.Random(213);
        SessionData.DoubleList values = new SessionData.DoubleList();
        for (int i = 0; i < 100003; i++) values.addDouble(i % 9 == 0 ? -1 : 5 + random.nextInt(90));
        FrameChartData data = new FrameChartData(values, Collections.singleton(7521));
        for (int i = 0; i < 500; i++) {
            int start = random.nextInt(data.count);
            int end = Math.min(data.count, start + random.nextInt(10000));
            int expected = -1;
            for (int j = start; j < end; j++)
                if (data.value(j) > 0 && (expected < 0 || data.value(j) > data.value(expected))) expected = j;
            assertEquals(expected, data.peak(start, end));
        }
    }

    @Test public void sharedPinSurvivesTemporaryInspectionAndClearsOnReset() {
        ChartTimeline pane = new ChartTimeline(2, 12);
        ChartTimeline other = new ChartTimeline(0, 20);
        int[] calls = new int[2];
        pane.observe(() -> calls[0]++);
        pane.observe(() -> calls[1]++);
        pane.tap(this, 6);
        pane.inspect(this, 8);
        pane.release();
        assertEquals(6, pane.cursor, 0);
        assertTrue(Double.isNaN(other.cursor));
        pane.tap(this, 6);
        assertTrue(Double.isNaN(pane.cursor));
        pane.window.begin();
        assertTrue(pane.window.scale(.5, .5));
        pane.moved();
        assertEquals(7, pane.at(.5), .002);
        assertEquals(20, other.end(), 0);
        pane.tap(this, 6);
        pane.window.reset();
        pane.moved();
        assertTrue(Double.isNaN(pane.cursor));
        assertEquals(7, calls[0]);
        assertEquals(calls[0], calls[1]);
    }
}
