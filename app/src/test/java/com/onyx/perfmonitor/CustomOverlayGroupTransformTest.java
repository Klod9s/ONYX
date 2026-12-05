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

    @Test public void groupScalePreservesRatioAndPositions() {
        CustomOverlayLayout l = layout();
        int[] original = l.groupScales();
        l.scaleGroup(members(), original, CustomOverlayLayout.FPS, 200);
        assertEquals(200, l.elements[CustomOverlayLayout.FPS].scalePercent);
        assertEquals(300, l.elements[CustomOverlayLayout.GRAPH].scalePercent);
        assertEquals(20, l.elements[CustomOverlayLayout.FPS].x);
        assertEquals(70, l.elements[CustomOverlayLayout.GRAPH].x);
        l.scaleGroup(members(), original, CustomOverlayLayout.FPS, 100);
        assertEquals(100, l.elements[CustomOverlayLayout.FPS].scalePercent);
        assertEquals(150, l.elements[CustomOverlayLayout.GRAPH].scalePercent);
    }

    @Test public void groupScaleStopsAtFirstMemberLimit() {
        CustomOverlayLayout l = layout();
        l.elements[CustomOverlayLayout.GRAPH].x = 520;
        l.scaleGroup(members(), l.groupScales(), CustomOverlayLayout.FPS, 200);
        assertEquals(133, l.elements[CustomOverlayLayout.FPS].scalePercent);
        assertEquals(200, l.elements[CustomOverlayLayout.GRAPH].scalePercent);
        assertEquals(520, l.elements[CustomOverlayLayout.GRAPH].x);
    }
}
