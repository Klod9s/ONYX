package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class DisplayCompositionTest {
    private static final String DUMP = "Composition list\nLayerStack=0\n"
            + "  Layer [1] SurfaceView[com.example.game/.Main](BLAST)#1\n"
            + "    visible reason= buffer=1 frame=100\n"
            + "LayerStack=20\n"
            + "  Layer [2] Background for SurfaceView[com.example.game/.Main]#2\n"
            + "    visible reason= color=0\n"
            + "  Layer [3] SurfaceView[com.example.game/.Main](BLAST)#3\n"
            + "    visible reason= buffer=3 frame=300\n"
            + "Input list\nLayerStack=20\n"
            + "  Layer [4] com.example.game/.Main#4\n"
            + "    visible reason= buffer=4 frame=400\n";
    @Test public void onlyTargetCompositionIsSelected() {
        String compact = DisplayComposition.select(DUMP, 20);
        assertEquals("SurfaceView[com.example.game/.Main](BLAST)#3\n", DisplayComposition.layers(compact));
        assertEquals(300, SfCounterReading.parse(compact, "com.example.game").frames);
        assertEquals(100, SfCounterReading.parse(DisplayComposition.select(DUMP, 0), "com.example.game").frames);
        assertEquals("", DisplayComposition.select(DUMP, 99));
    }
    @Test public void logicalDisplayIsNotAssumedToEqualStack() {
        String dump = "mBaseDisplayInfo=DisplayInfo{phone, displayId 0, layerStack 0}\n"
                + "mBaseDisplayInfo=DisplayInfo{desktop, displayId 8, layerStack 20}\n";
        assertEquals(20, DisplayComposition.layerStack(dump, 8));
        assertEquals(-1, DisplayComposition.layerStack(dump, 20));
    }
    @Test public void acceptsSpacingVariantsAndDistinguishesEmptyFromFailure() {
        String dump = "Composition list:\r\n LayerStack : 20 \r\n"
                + " Layer [3] SurfaceView[com.example.game/.Main](BLAST)#3\n"
                + " visible reason= buffer=3 frame = 300\nInput list:\n";
        String compact = DisplayComposition.selectOrError(dump, 20);
        assertFalse(DisplayComposition.failed(compact));
        assertEquals(300, SfCounterReading.parse(compact, "com.example.game").frames);
        assertEquals("", DisplayComposition.selectOrError("Composition list:\nLayerStack=20\nInput list\n", 20));
        assertTrue(DisplayComposition.failed(DisplayComposition.selectOrError(dump, 0)));
        assertEquals(20, DisplayComposition.layerStack("DisplayInfo{displayId=8, layerStack=20}", 8));
    }

    @Test public void missingCompositionFailsClosed() {
        assertEquals("", DisplayComposition.select("LayerStack=20\nLayer [3] foo\n", 20));
    }

    @Test public void samsungDexCompositionHeaderKeepsDisplayScope() {
        String dump = "Composition list (top to bottom)\nLayerStack=6\n"
                + "  Layer [3423] VRI-com.tj.skyrim/com.tj.skyrim.SkyrimActivity$_23849#3423\n"
                + "    visible reason= buffer=102430675042315 frame=7\n"
                + "    outputFilter{layerstack:6, toInternalDisplay:false, skipScreenshot:false}\n"
                + "  Layer [3427] 2b8260 SurfaceView[com.tj.skyrim/com.tj.skyrim.SkyrimActivity]@0(BLAST)#3427\n"
                + "    visible reason= buffer=102430675042317 frame=139 contentDirty\n"
                + "    outputFilter{layerstack:6, toInternalDisplay:false, skipScreenshot:false}\n"
                + "  Layer [3428] Background for SurfaceView[com.tj.skyrim/.SkyrimActivity]#3428\n"
                + "    visible reason= color{< 0, 0, 0, 1 >}\n"
                + "LayerStack=0\n"
                + "  Layer [4] SurfaceView[com.tj.skyrim/.SkyrimActivity](BLAST)#4\n"
                + "    visible reason= buffer=4 frame=400\nInput list\n";
        String scoped = DisplayComposition.selectOrError(dump, 6);
        assertFalse(DisplayComposition.failed(scoped));
        assertTrue(DisplayComposition.layers(scoped).contains("(BLAST)#3427"));
        assertFalse(scoped.contains("#3428"));
        assertFalse(scoped.contains("#4\n"));
        assertEquals(139, SfCounterReading.parse(scoped, "com.tj.skyrim").frames);
        assertEquals(400, SfCounterReading.parse(DisplayComposition.select(dump, 0), "com.tj.skyrim").frames);
        assertTrue(DisplayComposition.failed(DisplayComposition.selectOrError(dump, 8)));
    }
}
