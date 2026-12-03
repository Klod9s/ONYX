package com.onyx.perfmonitor;
import org.junit.Test;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public class OverlayRenderCacheTest {
    @Test public void graphCacheDetectsSlidingWindowAndGeometryEvenAtSameSize() {
        GraphPathCache c = new GraphPathCache(60);
        List<Float> v = new ArrayList<>(Arrays.asList(8f, 12f));
        assertTrue(c.changed(v, null, 2, 0, 0, 80, 36, 50));
        assertFalse(c.changed(v, null, 2, 0, 0, 80, 36, 50));
        v.remove(0); v.add(8f);
        assertTrue(c.changed(v, null, 2, 0, 0, 80, 36, 50));
        assertTrue(c.changed(v, null, 2, 1, 0, 80, 36, 50));
        assertTrue(c.changed(v, null, 2, 1, 0, 80, 36, 20));
        assertTrue(c.changed(null, new float[]{12, 8}, 2, 1, 0, 80, 36, 20));
        assertFalse(c.changed(null, new float[]{12, 8}, 2, 1, 0, 80, 36, 20));
    }
    @Test public void roundedTextReusesIdenticalVisibleReadingsAndPreservesUnits() {
        RoundedMetricText c = new RoundedMetricText();
        assertSame(c.get(8.31, 1, " ms"), c.get(8.34, 1, " ms"));
        assertEquals("8.4 ms", c.get(8.35, 1, " ms"));
        assertEquals("8.4%", c.get(8.35, 1, "%"));
        assertEquals("1.01 GHz", c.get(1.005, 2, " GHz"));
        assertEquals("1005 MHz", c.get(1005, 0, " MHz"));
    }
}
