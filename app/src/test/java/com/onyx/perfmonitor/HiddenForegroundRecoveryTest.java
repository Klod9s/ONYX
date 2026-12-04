package com.onyx.perfmonitor;
import org.junit.Test;
import static org.junit.Assert.*;

public class HiddenForegroundRecoveryTest {
    @Test public void visibleProfilesNeverTriggerExtraVerification() {
        assertFalse(ForegroundLookupPolicy.hiddenRecoveryDue(false, -1, 100));
        assertFalse(ForegroundLookupPolicy.hiddenRecoveryDue(false, 100, 10000));
    }
    @Test public void hiddenVerificationIsBoundedEvenWithFreshTaskCache() {
        assertTrue(ForegroundLookupPolicy.hiddenRecoveryDue(true, -1, 100));
        assertFalse(ForegroundLookupPolicy.hiddenRecoveryDue(true, 100, 3099));
        assertTrue(ForegroundLookupPolicy.hiddenRecoveryDue(true, 100, 3100));
    }
    @Test public void recoveryCanRestartAfterClockReset() {
        assertTrue(ForegroundLookupPolicy.hiddenRecoveryDue(true, 1000, 50));
    }
}
