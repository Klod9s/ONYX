package com.onyx.perfmonitor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class OverlayRenderStateTest {
    @Test public void unchangedStrokeDoesNotMutateDrawableAgain() {
        OverlayRenderState state = new OverlayRenderState();
        Object drawable = new Object();
        assertTrue(state.needsStroke(drawable, 1, 123));
        state.strokeApplied(drawable, 1, 123);
        assertFalse(state.needsStroke(drawable, 1, 123));
        assertTrue(state.needsStroke(drawable, 1, 456));
        state.strokeApplied(drawable, 1, 456);
        assertTrue(state.needsStroke(drawable, 1, 123));
    }

    @Test public void newDrawableWidthAndTransparentBorderRequireUpdate() {
        OverlayRenderState state = new OverlayRenderState();
        Object first = new Object(), second = new Object();
        state.strokeApplied(first, 1, 123);
        assertTrue(state.needsStroke(second, 1, 123));
        assertTrue(state.needsStroke(first, 2, 123));
        assertTrue(state.needsStroke(first, 1, 0));
        state.strokeApplied(second, 1, 0);
        assertFalse(state.needsStroke(second, 1, 0));
    }

    @Test public void partialConstantHistoryStillFillsTheGraph() {
        List<Float> history = new ArrayList<>();
        for (int i = 0; i < 3; i++)
            assertTrue(OverlayRenderState.appendGraphPoint(history, 8f, 3));
        assertEquals(Arrays.asList(8f, 8f, 8f), history);
        assertFalse(OverlayRenderState.appendGraphPoint(history, 8f, 3));
        assertEquals(Arrays.asList(8f, 8f, 8f), history);
    }

    @Test public void repeatedNewestPointStillShiftsNonconstantHistory() {
        List<Float> history = new ArrayList<>(Arrays.asList(8f, 12f, 8f));
        assertTrue(OverlayRenderState.appendGraphPoint(history, 8f, 3));
        assertEquals(Arrays.asList(12f, 8f, 8f), history);
        assertTrue(OverlayRenderState.appendGraphPoint(history, 8f, 3));
        assertEquals(Arrays.asList(8f, 8f, 8f), history);
        assertFalse(OverlayRenderState.appendGraphPoint(history, 8f, 3));
        assertTrue(OverlayRenderState.appendGraphPoint(history, 16f, 3));
        assertEquals(Arrays.asList(8f, 8f, 16f), history);
    }

    @Test public void invalidPointsAdvanceTimeAndDoNotBridgeValidHistory() {
        List<Float> history = new ArrayList<>(Arrays.asList(8f, 8f, 8f));
        for (float value : new float[]{0f, -1f, Float.NaN})
            assertTrue(OverlayRenderState.appendGraphPoint(history, value, 3));
        assertEquals(Arrays.asList(-1f, -1f, -1f), history);
        assertFalse(OverlayRenderState.appendGraphPoint(history, Float.POSITIVE_INFINITY, 3));
        assertTrue(OverlayRenderState.appendGraphPoint(history, 16f, 3));
        assertEquals(Arrays.asList(-1f, -1f, 16f), history);
        history.clear();
        assertTrue(OverlayRenderState.appendGraphPoint(history, 8f, 3));
        assertEquals(Arrays.asList(8f), history);
    }

    @Test public void mixedHistoryShiftsEvenWhenNewestIsAnotherGap() {
        List<Float> history = new ArrayList<>(Arrays.asList(16f, -1f, -1f));
        assertTrue(OverlayRenderState.appendGraphPoint(history, -1f, 3));
        assertEquals(Arrays.asList(-1f, -1f, -1f), history);
    }

}
