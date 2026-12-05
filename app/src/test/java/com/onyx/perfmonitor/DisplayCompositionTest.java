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
}
