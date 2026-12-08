package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class P9ProfileTest {
    @Test public void disabledProfilingDoesNotReadAndroidClocks() {
        assertNull(P9Profile.mark(false));
    }

    @Test public void durationsRejectUnavailableOrReversedClock() {
        assertEquals(0, P9Profile.delta(500, 500));
        assertEquals(250, P9Profile.delta(500, 750));
        assertEquals(-1, P9Profile.delta(-1, 750));
        assertEquals(-1, P9Profile.delta(500, -1));
        assertEquals(-1, P9Profile.delta(750, 500));
    }

    @Test public void missingStampsDoNotEnterAggregation() {
        P9Profile profile = new P9Profile();
        profile.record("test", null, null);
        profile.record("test", new P9Profile.Stamp(1, 1), null);
        profile.clear();
    }
}
