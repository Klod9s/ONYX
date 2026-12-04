package com.onyx.perfmonitor;
import org.junit.Test;
import static org.junit.Assert.*;

public class ForegroundLookupPolicyTest {
    @Test public void keepsExistingRefreshIntervalsAndRefreshesEmptyCache() {
        assertTrue(ForegroundLookupPolicy.due("", 1000, 1001, 1500));
        assertFalse(ForegroundLookupPolicy.due("com.example.game", 1000, 1999, 1000));
        assertTrue(ForegroundLookupPolicy.due("com.example.game", 1000, 2000, 1000));
        assertFalse(ForegroundLookupPolicy.due("com.example.game", 1000, 2499, 1500));
        assertTrue(ForegroundLookupPolicy.due("com.example.game", 1000, 2500, 1500));
    }

    @Test public void rootRecoveryForcesFreshTaskWithoutDroppingEnabledEvents() {
        assertEquals("T", ForegroundLookupPolicy.rootFreshCommand(false, false));
        assertEquals("T", ForegroundLookupPolicy.rootFreshCommand(false, true));
        assertEquals("V", ForegroundLookupPolicy.rootFreshCommand(true, false));
        assertEquals("W", ForegroundLookupPolicy.rootFreshCommand(true, true));
    }

    @Test public void rootHelperRetriesAreBoundedAndForegroundHasSeparateBudget() {
        assertEquals(2_000L, ForegroundLookupPolicy.rootHelperRetryDelayMs(1));
        assertEquals(10_000L, ForegroundLookupPolicy.rootHelperRetryDelayMs(2));
        assertEquals(60_000L, ForegroundLookupPolicy.rootHelperRetryDelayMs(3));
        assertEquals(1_500L, ForegroundLookupPolicy.ROOT_FOREGROUND_REPLY_MS);
    }

    @Test public void hiddenRecoveryCadenceIsUnchanged() {
        assertFalse(ForegroundLookupPolicy.hiddenRecoveryDue(false, -1, 1000));
        assertTrue(ForegroundLookupPolicy.hiddenRecoveryDue(true, -1, 1000));
        assertFalse(ForegroundLookupPolicy.hiddenRecoveryDue(true, 1000, 3999));
        assertTrue(ForegroundLookupPolicy.hiddenRecoveryDue(true, 1000, 4000));
    }
}
