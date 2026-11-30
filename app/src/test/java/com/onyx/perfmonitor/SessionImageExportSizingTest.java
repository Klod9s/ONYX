package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SessionImageExportSizingTest {

    @Test
    public void preservesDimensionsWhenSourceIsWithinBothLimits() {
        SessionImageExportSizing.Dimensions dimensions =
                SessionImageExportSizing.calculate(1920, 1080);

        assertEquals(1.0, dimensions.scale, 0.000001);
        assertEquals(1920, dimensions.width);
        assertEquals(1080, dimensions.height);
    }

    @Test
    public void limitsLongestEdgeToMaximumDimension() {
        SessionImageExportSizing.Dimensions dimensions =
                SessionImageExportSizing.calculate(40000, 1000);

        assertEquals(0.75, dimensions.scale, 0.000001);
        assertEquals(30000, dimensions.width);
        assertEquals(750, dimensions.height);
        assertTrue(dimensions.width <= SessionImageExportSizing.MAX_IMAGE_DIMENSION);
        assertTrue(dimensions.height <= SessionImageExportSizing.MAX_IMAGE_DIMENSION);
    }

    @Test
    public void limitsTotalPixelsForLargeSessionImages() {
        SessionImageExportSizing.Dimensions dimensions =
                SessionImageExportSizing.calculate(10000, 5000);

        assertTrue((long) dimensions.width * dimensions.height
                <= SessionImageExportSizing.MAX_IMAGE_PIXELS);
        assertTrue(dimensions.width < 10000);
        assertTrue(dimensions.height < 5000);
    }

    @Test
    public void appliesDimensionAndPixelLimitsTogether() {
        SessionImageExportSizing.Dimensions dimensions =
                SessionImageExportSizing.calculate(40000, 40000);

        assertTrue(dimensions.width <= SessionImageExportSizing.MAX_IMAGE_DIMENSION);
        assertTrue(dimensions.height <= SessionImageExportSizing.MAX_IMAGE_DIMENSION);
        assertTrue((long) dimensions.width * dimensions.height
                <= SessionImageExportSizing.MAX_IMAGE_PIXELS);
        assertTrue(dimensions.scale < 0.75);
    }

    @Test
    public void rejectsZeroOrNegativeSourceDimensions() {
        assertNull(SessionImageExportSizing.calculate(0, 100));
        assertNull(SessionImageExportSizing.calculate(100, 0));
        assertNull(SessionImageExportSizing.calculate(-1, 100));
        assertNull(SessionImageExportSizing.calculate(100, -1));
    }
}
