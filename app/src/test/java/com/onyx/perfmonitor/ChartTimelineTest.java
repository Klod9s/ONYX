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

    @Test public void sharedPinSurvivesTemporaryInspectionAndClearsOnReset() {
        ChartTimeline pane = new ChartTimeline(2, 12);
        ChartTimeline other = new ChartTimeline(0, 20);
        int[] calls = new int[2];
        pane.observe(() -> calls[0]++);
        pane.observe(() -> calls[1]++);
        pane.tap(6);
        pane.inspect(8);
        pane.release();
        assertEquals(6, pane.cursor, 0);
        assertTrue(Double.isNaN(other.cursor));
        pane.tap(6);
        assertTrue(Double.isNaN(pane.cursor));
        pane.window.begin();
        assertTrue(pane.window.scale(.5, .5));
        pane.moved();
        assertEquals(7, pane.at(.5), .002);
        assertEquals(20, other.end(), 0);
        pane.tap(6);
        pane.window.reset();
        pane.moved();
        assertTrue(Double.isNaN(pane.cursor));
        assertEquals(7, calls[0]);
        assertEquals(calls[0], calls[1]);
    }
}
