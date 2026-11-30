package com.onyx.perfmonitor;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class SessionStatsCacheTest {

    private static final String LINE = "12.3 min  \u00b7  avg 118 FPS  \u00b7  \u22124% battery";

    @Test
    public void reusesSummaryWhenFileIsUnchanged() {
        String stored = SessionStatsCache.encode(1700000000000L, 4096L, LINE);
        assertEquals(LINE, SessionStatsCache.decode(stored, 1700000000000L, 4096L));
    }

    @Test
    public void ignoresSummaryWhenModifiedTimeChanged() {
        String stored = SessionStatsCache.encode(1700000000000L, 4096L, LINE);
        assertNull(SessionStatsCache.decode(stored, 1700000000001L, 4096L));
    }

    @Test
    public void ignoresSummaryWhenSizeChanged() {
        String stored = SessionStatsCache.encode(1700000000000L, 4096L, LINE);
        assertNull(SessionStatsCache.decode(stored, 1700000000000L, 4097L));
    }

    @Test
    public void ignoresMissingOrMalformedEntries() {
        assertNull(SessionStatsCache.decode(null, 1L, 1L));
        assertNull(SessionStatsCache.decode("", 1L, 1L));
        assertNull(SessionStatsCache.decode("garbage", 1L, 1L));
        assertNull(SessionStatsCache.decode("v1|abc|1|line", 1L, 1L));
        assertNull(SessionStatsCache.decode("v1|1|1|", 1L, 1L));
    }

    @Test
    public void ignoresEntriesFromAnotherFormatVersion() {
        assertNull(SessionStatsCache.decode("v0|1|1|" + LINE, 1L, 1L));
        assertNull(SessionStatsCache.decode("v2|1|1|" + LINE, 1L, 1L));
    }

    @Test
    public void keepsPipeCharactersInsideTheSummary() {
        String stored = SessionStatsCache.encode(5L, 6L, "a|b|c");
        assertEquals("a|b|c", SessionStatsCache.decode(stored, 5L, 6L));
    }
}
