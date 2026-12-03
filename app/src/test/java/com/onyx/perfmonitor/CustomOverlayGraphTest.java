package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class CustomOverlayGraphTest {
    @Test public void partialHistoryOccupiesOnlyItsShareOfGraphWidth() {
        assertEquals(0f, CustomOverlayGraphGeometry.graphX(0, 118f, 60), 0.001f);
        assertEquals(2f, CustomOverlayGraphGeometry.graphX(1, 118f, 60), 0.001f);
        assertEquals(20f, CustomOverlayGraphGeometry.graphX(10, 118f, 60), 0.001f);
        assertEquals(118f, CustomOverlayGraphGeometry.graphX(59, 118f, 60), 0.001f);
    }
}
