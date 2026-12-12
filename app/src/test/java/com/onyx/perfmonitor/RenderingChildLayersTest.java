package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.Arrays;

public class RenderingChildLayersTest {
    @Test public void findsUnnamedScanoutAndRejectsCursorAndBackground() {
        String list = "RequestedLayerState{gndrm-scanout#68275 parentId=68272}\n"
                + "RequestedLayerState{gndrm-cursor#68276 parentId=68272}\n"
                + "RequestedLayerState{gndrm-scanout#68275BackgroundColorLayer#2147483661 parentId=68275 !handle z=-2147483648}\n"
                + "RequestedLayerState{SurfaceView[app.gamenative/app.gamenative.MainActivity](BLAST)#68272 parentId=68271}\n"
                + "RequestedLayerState{SurfaceView[app.gamenative/app.gamenative.MainActivity]#68271 parentId=68159}";
        assertEquals(Arrays.asList("gndrm-scanout#68275"), RenderingChildLayers.candidates(list, "app.gamenative"));
    }

    @Test public void rejectsUnrelatedAndPackagePrefixMatches() {
        String list = "RequestedLayerState{SurfaceView[app.gamenative.other/Main]#1 parentId=8}\n"
                + "RequestedLayerState{unrelated#2 parentId=1}\n"
                + "RequestedLayerState{orphan#3 parentId=99}\n"
                + "RequestedLayerState{Task=4#4 parentId=8}\n"
                + "RequestedLayerState{app.gamenative/Main#5 parentId=4}\n"
                + "RequestedLayerState{unproven#6 parentId=5}";
        assertTrue(RenderingChildLayers.candidates(list, "app.gamenative").isEmpty());
    }

    @Test public void handlesReplacementAndNestedChildren() {
        String list = "RequestedLayerState{SurfaceView[app.gamenative/Main]#1 parentId=8}\n"
                + "RequestedLayerState{render-container#2 parentId=1}\n"
                + "RequestedLayerState{scanout#3 parentId=2}";
        assertEquals(Arrays.asList("render-container#2", "scanout#3"),
                RenderingChildLayers.candidates(list, "app.gamenative"));
        assertTrue(RenderingChildLayers.candidates("scanout#3", "app.gamenative").isEmpty());
    }

    @Test public void rejectsCyclesAndConflictingIds() {
        assertTrue(RenderingChildLayers.candidates(
                "RequestedLayerState{x#1 parentId=2}\nRequestedLayerState{y#2 parentId=1}",
                "app.gamenative").isEmpty());
        assertTrue(RenderingChildLayers.candidates(
                "RequestedLayerState{x#1 parentId=2}\nRequestedLayerState{y#1 parentId=3}",
                "app.gamenative").isEmpty());
    }
}
