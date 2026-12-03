package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class CustomOverlayGraphTest {
    @Test public void partialHistoryOccupiesOnlyItsShareOfGraphWidth() {
        assertEquals(0f, CustomOverlayView.graphX(0, 118f, 60), 0.001f);
        assertEquals(2f, CustomOverlayView.graphX(1, 118f, 60), 0.001f);
        assertEquals(20f, CustomOverlayView.graphX(10, 118f, 60), 0.001f);
        assertEquals(118f, CustomOverlayView.graphX(59, 118f, 60), 0.001f);
    }
}
