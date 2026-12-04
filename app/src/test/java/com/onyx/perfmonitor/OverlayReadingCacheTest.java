package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class OverlayReadingCacheTest {
    private static String[] published() {
        String[] values = new String[15];
        values[0] = "60";
        values[2] = "16.7 ms";
        values[3] = "20%";
        values[11] = "BLAST";
        return values;
    }

    private static FpsDetector.Result live(double fps, double ms, String source) {
        return new FpsDetector.Result(fps, source, false, ms, -1, -1);
    }

    @Test public void identicalOverridesReuseSnapshotWithoutMutatingPublishedValues() {
        OverlayReadingCache cache = new OverlayReadingCache();
        String[] base = published();
        String[] first = cache.resolve(base, live(99.9, 10.01, "latency"));
        assertSame(first, cache.resolve(base, live(100.1, 10.04, "latency")));
        assertNotSame(base, first);
        assertEquals("60", base[0]);
        assertEquals("16.7 ms", base[2]);
        assertEquals("BLAST", base[11]);
        assertEquals("100", first[0]);
        assertEquals("10.0 ms", first[2]);
        assertEquals("latency", first[11]);
    }

    @Test public void changedLiveReadingDoesNotModifyArrayHeldByCustomView() {
        OverlayReadingCache cache = new OverlayReadingCache();
        String[] base = published();
        String[] first = cache.resolve(base, live(100, 10, "latency"));
        String[] next = cache.resolve(base, live(90, 11.15, "latency"));
        assertNotSame(first, next);
        assertEquals("100", first[0]);
        assertEquals("10.0 ms", first[2]);
        assertEquals("90", next[0]);
        assertEquals(String.format(java.util.Locale.US, "%.1f ms", 11.15), next[2]);
    }

    @Test public void newBasePreservesOtherMetricsEvenWhenLiveFpsIsUnchanged() {
        OverlayReadingCache cache = new OverlayReadingCache();
        String[] base = published();
        String[] first = cache.resolve(base, live(100, 10, "latency"));
        String[] updated = base.clone();
        updated[3] = "50%";
        String[] next = cache.resolve(updated, live(100, 10, "latency"));
        assertNotSame(first, next);
        assertEquals("20%", first[3]);
        assertEquals("50%", next[3]);
    }

    @Test public void missingLiveOrMatchingOverrideUsesOriginalSnapshot() {
        OverlayReadingCache cache = new OverlayReadingCache();
        String[] base = published();
        assertSame(base, cache.resolve(base, live(60, 16.7, "BLAST")));
        cache.resolve(base, live(100, 10, "latency"));
        assertSame(base, cache.resolve(base, null));
        assertSame(base, cache.resolve(base, live(60, -1, "BLAST")));
    }

    @Test public void sourceChangeAndUnavailableFrameTimeDoNotRetainOldOverrides() {
        OverlayReadingCache cache = new OverlayReadingCache();
        String[] base = published();
        String[] first = cache.resolve(base, live(100, 10, "latency"));
        String[] next = cache.resolve(base, live(100, -1, "counter"));
        assertNotSame(first, next);
        assertEquals("16.7 ms", next[2]);
        assertEquals("counter", next[11]);
    }
}
