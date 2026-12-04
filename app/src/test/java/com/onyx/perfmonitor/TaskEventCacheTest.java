package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class TaskEventCacheTest {
    private static final String GAME = "com.example.game";

    @Test public void cacheAvailableAfterInitialQuery() {
        TaskEventCache cache = new TaskEventCache();
        cache.publish(cache.generation(), GAME, 100);
        assertEquals(GAME, cache.cached(101, 3000));
        cache.invalidate();
        assertTrue(cache.hasObservedEvent());
        assertEquals("", cache.cached(102, 3000));
        cache.publish(cache.generation(), GAME, 103);
        assertEquals(GAME, cache.cached(104, 3000));
    }

    @Test public void callbackForcesQueryAndMissedCallbackExpires() {
        TaskEventCache cache = new TaskEventCache();
        cache.invalidate();
        cache.publish(cache.generation(), GAME, 100);
        assertEquals(GAME, cache.cached(30099, TaskEventCache.ROOT_MAX_AGE_MS));
        assertEquals("", cache.cached(30100, TaskEventCache.ROOT_MAX_AGE_MS));
        assertEquals(GAME, cache.cached(30099, TaskEventCache.SHIZUKU_MAX_AGE_MS));
        assertEquals("", cache.cached(30100, TaskEventCache.SHIZUKU_MAX_AGE_MS));
        cache.invalidate();
        assertEquals("", cache.cached(101, 3000));
    }

    @Test public void eventDuringQueryCannotPublishCleanCache() {
        TaskEventCache cache = new TaskEventCache();
        cache.invalidate();
        long before = cache.generation();
        cache.invalidate();
        cache.publish(before, GAME, 100);
        assertEquals("", cache.cached(101, 3000));
        cache.publish(cache.generation(), GAME, 102);
        assertEquals(GAME, cache.cached(103, 3000));
    }

    @Test public void failedQueryOrConnectionResetClearsCache() {
        TaskEventCache cache = new TaskEventCache();
        cache.invalidate();
        cache.publish(cache.generation(), GAME, 100);
        cache.publish(cache.generation(), ExperimentalLatencyTransport.ERROR_PREFIX + "timeout", 101);
        assertEquals("", cache.cached(102, 3000));
        cache.publish(cache.generation(), GAME, 103);
        cache.reset();
        assertFalse(cache.hasObservedEvent());
        assertEquals("", cache.cached(104, 3000));
        cache.publish(cache.generation(), GAME, 105);
        assertEquals(GAME, cache.cached(106, 3000));
    }
}
