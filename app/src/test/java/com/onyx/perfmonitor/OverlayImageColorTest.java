package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class OverlayImageColorTest {
    private static float[] apply(float[] matrix, float r, float g, float b, float a) {
        float[] out = new float[4];
        for (int i = 0; i < 4; i++) {
            int j = i * 5;
            out[i] = matrix[j]*r + matrix[j+1]*g + matrix[j+2]*b + matrix[j+3]*a + matrix[j+4];
        }
        return out;
    }

    @Test public void zeroHuePreservesOriginal() {
        assertArrayEquals(new float[]{40, 120, 210, 96},
                apply(OverlayImageColor.hueMatrix(0), 40, 120, 210, 96), .001f);
    }

    @Test public void huePreservesNeutralPixelsAndAlpha() {
        for (int h = -180; h <= 180; h += 30) {
            assertArrayEquals(new float[]{120,120,120,80},
                    apply(OverlayImageColor.hueMatrix(h),120,120,120,80), .001f);
        }
        float[] shifted = apply(OverlayImageColor.hueMatrix(90), 255, 0, 0, 128);
        assertNotEquals(255f, shifted[0], .001f);
        assertEquals(128f, shifted[3], .001f);
    }

    @Test public void colorizationKeepsContrastAndTransparency() {
        float[] matrix = OverlayImageColor.colorizeMatrix(0xff00aaff);
        float[] dark = apply(matrix, 0,0,0,0);
        float[] bright = apply(matrix, 255,255,255,128);
        assertTrue(dark[2] > 0);
        assertTrue(bright[2] > dark[2]);
        assertEquals(170f, bright[1], .001f);
        assertEquals(255f, bright[2], .001f);
        assertEquals(0f, dark[3], .001f);
        assertEquals(128f, bright[3], .001f);
    }

    @Test public void independentHueSettingsAreCopiedAndDoNotRequestSampling() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        l.addElement(CustomOverlayLayout.RECORDING_STATUS);
        CustomOverlayLayout.Element status = l.elements[CustomOverlayLayout.RECORDING_STATUS];
        assertFalse(status.colorizeRecording);
        assertFalse(status.colorizeIdle);
        status.imageData = "original";
        status.recordingHue = 60;
        status.idleHue = -90;
        status.colorizeIdle = true;
        l.elements[CustomOverlayLayout.BACKGROUND].imageHue = 30;
        l.elements[CustomOverlayLayout.CUSTOM_FRAME].imageHue = -45;
        CustomOverlayLayout copy = l.copy();
        assertTrue(l.sameContent(copy));
        assertEquals("original", copy.elements[CustomOverlayLayout.RECORDING_STATUS].imageData);
        assertEquals(0, l.maskBits());
        copy.elements[CustomOverlayLayout.RECORDING_STATUS].idleHue = 0;
        assertFalse(l.sameContent(copy));
    }
}
