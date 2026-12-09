package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class DisplayRefreshRateTest {
    @Test public void displayRatesAreRoundedToWholeHertz() {
        assertEquals("60 Hz", DisplayRefreshRate.format(59.94f));
        assertEquals("90 Hz", DisplayRefreshRate.format(90f));
        assertEquals("120 Hz", DisplayRefreshRate.format(119.88f));
        assertEquals("144 Hz", DisplayRefreshRate.format(144f));
    }
    @Test public void invalidRatesRemainUnavailable() {
        assertEquals("-- Hz", DisplayRefreshRate.format(Float.NaN));
        assertEquals("-- Hz", DisplayRefreshRate.format(Float.POSITIVE_INFINITY));
        assertEquals("-- Hz", DisplayRefreshRate.format(0f));
        assertEquals("-- Hz", DisplayRefreshRate.format(-1f));
    }
}
