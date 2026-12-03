package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class CustomOverlayHistoryTest {
    @Test public void continuousEditIsOneUndoAndRedoStep() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        CustomOverlayHistory h = new CustomOverlayHistory(l, 0);
        Object drag = new Object();
        h.begin(drag);
        l.elements[0].x = 2; h.record(l, 0);
        l.elements[0].x = 8; h.record(l, 0);
        h.end(drag);
        assertEquals(0, h.undo().layout.elements[0].x);
        assertFalse(h.canUndo());
        assertEquals(8, h.redo().layout.elements[0].x);
    }

    @Test public void newEditAfterUndoClearsRedoAndCopiesDoNotAlias() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        CustomOverlayHistory h = new CustomOverlayHistory(l, 0);
        int id = l.importIcon("image");
        l.elements[id].customColor = 0xffabcdef;
        h.record(l, id);
        CustomOverlayHistory.State before = h.undo();
        assertFalse(before.layout.elements[id].enabled);
        CustomOverlayHistory.State after = h.redo();
        assertEquals("image", after.layout.elements[id].imageData);
        assertEquals(Integer.valueOf(0xffabcdef), after.layout.elements[id].customColor);
        after.layout.elements[id].imageData = "changed";
        l = h.undo().layout;
        l.name = "New";
        h.record(l, 0);
        assertFalse(h.canRedo());
        assertEquals("Layout 1", h.undo().layout.name);
    }

    @Test public void noOpDoesNotCreateHistoryOrClearRedo() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        CustomOverlayHistory h = new CustomOverlayHistory(l, 0);
        h.record(l.copy(), 4);
        assertFalse(h.canUndo());
        l.resize(200, 80);
        h.record(l, 0);
        l = h.undo().layout;
        h.record(l.copy(), 2);
        assertTrue(h.canRedo());
    }

    @Test public void historyIsBounded() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        CustomOverlayHistory h = new CustomOverlayHistory(l, 0);
        for (int i = 0; i < 70; i++) {
            l.name = "Edit " + i;
            h.record(l, 0);
        }
        int count = 0;
        while (h.undo() != null) count++;
        assertEquals(CustomOverlayHistory.LIMIT, count);
    }

    @Test public void panningNeverMovesContentBeyondViewportEdges() {
        assertEquals(0f, CustomOverlayPreviewGeometry.clampPan(40, 200, 150), .001f);
        assertEquals(50f, CustomOverlayPreviewGeometry.clampPan(90, 200, 300), .001f);
        assertEquals(-50f, CustomOverlayPreviewGeometry.clampPan(-90, 200, 300), .001f);
        assertEquals(20f, CustomOverlayPreviewGeometry.clampPan(20, 200, 300), .001f);
    }
}
