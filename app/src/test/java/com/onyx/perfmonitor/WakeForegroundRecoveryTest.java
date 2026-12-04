package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WakeForegroundRecoveryTest {
    @Test public void missingOrTransientTargetRetriesWithoutTaskEvent() {
        assertTrue(ForegroundLookupPolicy.wakeRecoveryDue("", 11000, -1, 1000));
        assertTrue(ForegroundLookupPolicy.wakeRecoveryDue("com.android.systemui", 11000, 1000, 2000));
        assertFalse(ForegroundLookupPolicy.wakeRecoveryDue("com.miui.home", 11000, -1, 1000));
    }

    @Test public void recoveryIsRateLimitedAndBounded() {
        assertFalse(ForegroundLookupPolicy.wakeRecoveryDue("", 11000, 1000, 1999));
        assertTrue(ForegroundLookupPolicy.wakeRecoveryDue("", 11000, 1000, 2000));
        assertFalse(ForegroundLookupPolicy.wakeRecoveryDue("", 11000, 1000, 11000));
        assertFalse(ForegroundLookupPolicy.wakeRecoveryDue("", 0, -1, 1000));
    }
}
