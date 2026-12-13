package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class SessionDurationTest {
    @Test public void formatsHoursMinutesAndSeconds() {
        assertEquals("00:00", SessionDuration.format(0));
        assertEquals("00:00", SessionDuration.format(-1));
        assertEquals("00:09", SessionDuration.format(9));
        assertEquals("01:00", SessionDuration.format(60));
        assertEquals("12:34", SessionDuration.format(754));
        assertEquals("59:59", SessionDuration.format(3599));
        assertEquals("01:00:00", SessionDuration.format(3600));
        assertEquals("100:00:01", SessionDuration.format(360001));
    }

    @Test public void idleOrInvalidClockDoesNotScheduleRefresh() {
        assertEquals(0L, SessionDuration.seconds(-1, 10000));
        assertEquals(0L, SessionDuration.nextDelay(-1, 10000));
        assertEquals(0L, SessionDuration.seconds(10000, 9999));
        assertEquals(0L, SessionDuration.nextDelay(10000, 9999));
    }

    @Test public void usesActualElapsedTimeAndAlignsNextSecond() {
        assertEquals(0L, SessionDuration.seconds(500, 1499));
        assertEquals(1L, SessionDuration.nextDelay(500, 1499));
        assertEquals(1L, SessionDuration.seconds(500, 1500));
        assertEquals(1000L, SessionDuration.nextDelay(500, 1500));
        assertEquals(120L, SessionDuration.seconds(500, 120999));
        assertEquals(501L, SessionDuration.nextDelay(500, 120999));
    }
}
