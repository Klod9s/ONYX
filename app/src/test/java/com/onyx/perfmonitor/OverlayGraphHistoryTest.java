package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public class OverlayGraphHistoryTest {
    @Test public void ringMatchesPreviousHistoryAcrossWrapsGapsAndResets() {
        float[] readings = {8f, 16f, 20f, 0f, -1f, Float.NaN,
                Float.POSITIVE_INFINITY, 8f, 8f};
        Random random = new Random(81);
        for (int capacity : new int[]{1, 2, 5, 60}) {
            OverlayGraphHistory ring = new OverlayGraphHistory(capacity);
            List<Float> old = new ArrayList<>();
            for (int i = 0; i < 3000; i++) {
                if (i % 137 == 0) {
                    ring.clear();
                    old.clear();
                }
                float next = readings[random.nextInt(readings.length)];
                assertEquals(OverlayRenderState.appendGraphPoint(old, next, capacity),
                        ring.append(next));
                assertEquals(old, ring);
            }
        }
    }

    @Test public void constantWindowDoesNotChangeRevisionUntilNewPointArrives() {
        OverlayGraphHistory ring = new OverlayGraphHistory(60);
        for (int i = 0; i < 60; i++) assertTrue(ring.append(8.3f));
        long revision = ring.revision();
        assertFalse(ring.append(8.3f));
        assertEquals(revision, ring.revision());
        assertTrue(ring.append(16.7f));
        assertEquals(revision + 1, ring.revision());
        for (int i = 0; i < 59; i++) assertTrue(ring.append(16.7f));
        assertFalse(ring.append(16.7f));
        ring.clear();
        assertEquals(0, ring.size());
        assertTrue(ring.append(16.7f));
    }

    @Test public void cacheTracksRingRevisionIdentityAndGeometry() {
        OverlayGraphHistory ring = new OverlayGraphHistory(2);
        ring.append(8f);
        ring.append(12f);
        GraphPathCache cache = new GraphPathCache(60);
        assertTrue(cache.changed(ring, null, 2, 0, 0, 80, 36, 50));
        assertFalse(cache.changed(ring, null, 2, 0, 0, 80, 36, 50));
        ring.append(8f);
        assertTrue(cache.changed(ring, null, 2, 0, 0, 80, 36, 50));
        assertFalse(cache.changed(ring, null, 2, 0, 0, 80, 36, 50));
        assertTrue(cache.changed(ring, null, 2, 0, 0, 120, 36, 50));
        OverlayGraphHistory another = new OverlayGraphHistory(2);
        another.append(7f);
        another.append(9f);
        assertTrue(cache.changed(another, null, 2, 0, 0, 120, 36, 50));
        assertTrue(cache.changed(null, new float[]{7f, 9f}, 2, 0, 0, 120, 36, 50));
        assertTrue(cache.changed(another, null, 2, 0, 0, 120, 36, 50));
    }
}
