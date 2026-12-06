package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WirelessAdbRecoveryPolicyTest {
    @Test public void retriesAreBoundedAndStableSessionResetsBackoff() {
        WirelessAdbRecoveryPolicy p = new WirelessAdbRecoveryPolicy();
        assertTrue(p.due(0));
        long now = 100;
        for (long expected : new long[]{1000,2000,5000,10000,30000,30000}) {
            assertEquals(expected, p.failed(now, -1));
            assertFalse(p.due(now + expected - 1));
            now += expected;
            assertTrue(p.due(now));
        }
        assertEquals(1000, p.failed(now, now - WirelessAdbRecoveryPolicy.STABLE_MS));
        p.reset();
        assertTrue(p.due(now));
    }

    @Test public void recordingMarksOneGapPerOutageAndPhysicalReplacement() {
        WirelessAdbRecoveryPolicy.RecordingGap g = new WirelessAdbRecoveryPolicy.RecordingGap();
        Object a = new Object(), b = new Object(), c = new Object();
        assertFalse(g.observe(true, true, null));
        assertFalse(g.observe(true, true, a));
        assertFalse(g.observe(true, true, a));
        assertTrue(g.observe(true, true, null));
        assertFalse(g.observe(true, true, null));
        assertFalse(g.observe(true, true, b));
        assertTrue(g.observe(true, true, c));
        assertFalse(g.observe(false, true, null));
        assertFalse(g.observe(true, true, c));
        assertFalse(g.observe(true, false, null));
        assertFalse(g.observe(true, true, a));
    }
}
