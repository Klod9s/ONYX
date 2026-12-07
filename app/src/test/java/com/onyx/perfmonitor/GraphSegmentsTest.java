package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class GraphSegmentsTest {
    @Test public void separateRunsPreserveMissingTimeSlots() {
        float[] y = {Float.NaN, 4, 5, Float.NaN, Float.NaN, 0, Float.NaN, 9, 8};
        int n = y.length;
        int first = GraphSegments.runStart(y, 0, n);
        assertEquals(1, first);
        int end = GraphSegments.runEnd(y, first, n);
        assertEquals(3, end);
        int second = GraphSegments.runStart(y, end, n);
        assertEquals(5, second);
        assertEquals(6, GraphSegments.runEnd(y, second, n));
        assertEquals(7, GraphSegments.runStart(y, 6, n));
        assertEquals(n, GraphSegments.runEnd(y, 7, n));
    }

    @Test public void entirelyMissingHistoryHasNoRuns() {
        float[] y = {Float.NaN, Float.NaN};
        assertEquals(y.length, GraphSegments.runStart(y, 0, y.length));
    }

    @Test public void invalidFrametimesUseOneStableSentinel() {
        for (float v : new float[]{0f, -2f, Float.NaN, Float.POSITIVE_INFINITY})
            assertEquals(GraphSegments.GAP, GraphSegments.normalize(v), 0f);
        assertEquals(16.667f, GraphSegments.normalize(16.667f), 0f);
    }
}
