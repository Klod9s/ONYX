package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class CustomOverlayGroupTransformTest {
    private static CustomOverlayLayout layout() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        l.enableIndependentInteraction();
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        for (int id : new int[]{CustomOverlayLayout.FPS, CustomOverlayLayout.GRAPH}) {
            CustomOverlayLayout.Element e = l.elements[id];
            e.enabled = true;
            e.x = id == CustomOverlayLayout.FPS ? 20 : 70;
            e.y = 10;
            e.width = 40;
            e.height = 20;
            e.scalePercent = id == CustomOverlayLayout.FPS ? 100 : 150;
        }
        return l;
    }

    private static boolean[] members() {
        boolean[] selected = new boolean[CustomOverlayLayout.COUNT];
        selected[CustomOverlayLayout.FPS] = true;
        selected[CustomOverlayLayout.GRAPH] = true;
        return selected;
    }

    @Test public void groupMoveClampsAsAUnitAndPreservesSpacing() {
        CustomOverlayLayout l = layout();
        int[] xs = l.groupPositions(true), ys = l.groupPositions(false);
        l.moveGroup(members(), xs, ys, 1000, -100);
        assertEquals(490, l.elements[CustomOverlayLayout.FPS].x);
        assertEquals(540, l.elements[CustomOverlayLayout.GRAPH].x);
        assertEquals(0, l.elements[CustomOverlayLayout.FPS].y);
        assertEquals(0, l.elements[CustomOverlayLayout.GRAPH].y);
        l.moveGroup(members(), xs, ys, 3, 4);
        assertEquals(23, l.elements[CustomOverlayLayout.FPS].x);
        assertEquals(73, l.elements[CustomOverlayLayout.GRAPH].x);
    }

    @Test public void groupScalePreservesRatioAndProportionalSpacing() {
        CustomOverlayLayout l = layout();
        l.elements[CustomOverlayLayout.GRAPH].y = 40;
        CustomOverlayLayout.GroupScale group = new CustomOverlayLayout.GroupScale(l, members(), CustomOverlayLayout.FPS);
        l.scaleGroup(group, 200);
        assertEquals(200, l.elements[CustomOverlayLayout.FPS].scalePercent);
        assertEquals(300, l.elements[CustomOverlayLayout.GRAPH].scalePercent);
        assertEquals(20, l.elements[CustomOverlayLayout.FPS].x);
        assertEquals(120, l.elements[CustomOverlayLayout.GRAPH].x);
        assertEquals(70, l.elements[CustomOverlayLayout.GRAPH].y);
        assertTrue(group.matches(l, members(), CustomOverlayLayout.FPS));
        l.scaleGroup(group, 50);
        assertEquals(50, l.elements[CustomOverlayLayout.FPS].scalePercent);
        assertEquals(75, l.elements[CustomOverlayLayout.GRAPH].scalePercent);
        assertEquals(45, l.elements[CustomOverlayLayout.GRAPH].x);
        assertEquals(25, l.elements[CustomOverlayLayout.GRAPH].y);
        l.scaleGroup(group, 100);
        assertEquals(100, l.elements[CustomOverlayLayout.FPS].scalePercent);
        assertEquals(150, l.elements[CustomOverlayLayout.GRAPH].scalePercent);
        assertEquals(70, l.elements[CustomOverlayLayout.GRAPH].x);
        assertEquals(40, l.elements[CustomOverlayLayout.GRAPH].y);
    }

    @Test public void groupScaleStopsAtWorkspaceBoundaryAsAUnit() {
        CustomOverlayLayout l = layout();
        l.elements[CustomOverlayLayout.GRAPH].x = 520;
        CustomOverlayLayout.GroupScale group = new CustomOverlayLayout.GroupScale(l, members(), CustomOverlayLayout.FPS);
        l.scaleGroup(group, 200);
        assertEquals(103, l.elements[CustomOverlayLayout.FPS].scalePercent);
        assertEquals(155, l.elements[CustomOverlayLayout.GRAPH].scalePercent);
        assertEquals(535, l.elements[CustomOverlayLayout.GRAPH].x);
        assertTrue(l.elements[CustomOverlayLayout.GRAPH].x + l.elements[CustomOverlayLayout.GRAPH].scaledWidth() <= 600);
    }

    @Test public void smallStepsDoNotLoseSpacingAndExternalMovesInvalidateBaseline() {
        CustomOverlayLayout l = layout();
        l.elements[CustomOverlayLayout.GRAPH].x = 63;
        CustomOverlayLayout.GroupScale group = new CustomOverlayLayout.GroupScale(l, members(), CustomOverlayLayout.FPS);
        for (int p = 101; p <= 150; p++) {
            l.scaleGroup(group, p);
            assertTrue(group.matches(l, members(), CustomOverlayLayout.FPS));
        }
        assertEquals(85, l.elements[CustomOverlayLayout.GRAPH].x);
        assertEquals(225, l.elements[CustomOverlayLayout.GRAPH].scalePercent);
        for (int p = 149; p >= 100; p--) l.scaleGroup(group, p);
        assertEquals(63, l.elements[CustomOverlayLayout.GRAPH].x);
        assertEquals(150, l.elements[CustomOverlayLayout.GRAPH].scalePercent);
        l.elements[CustomOverlayLayout.GRAPH].x++;
        assertFalse(group.matches(l, members(), CustomOverlayLayout.FPS));
    }

    @Test public void groupScaleUsesGroupOriginEvenWithAnotherAnchor() {
        CustomOverlayLayout l = layout();
        CustomOverlayLayout.GroupScale group = new CustomOverlayLayout.GroupScale(l, members(), CustomOverlayLayout.GRAPH);
        l.scaleGroup(group, 300);
        assertEquals(20, l.elements[CustomOverlayLayout.FPS].x);
        assertEquals(120, l.elements[CustomOverlayLayout.GRAPH].x);
        assertEquals(200, l.elements[CustomOverlayLayout.FPS].scalePercent);
        assertEquals(300, l.elements[CustomOverlayLayout.GRAPH].scalePercent);
    }
}
