package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class GpuPathRecoveryTest {
    private static final String[] PATHS = {"a", "b"};

    @Test public void disabledMetricPreservesPathAndDoesNotAdvanceDiscovery() {
        GpuPathRecovery recovery = new GpuPathRecovery();
        assertEquals("", recovery.candidate(0, false, "", PATHS));
        assertEquals("a", recovery.candidate(1, true, "", PATHS));
        assertEquals("known", recovery.afterRead(false, "known", "", false));
        assertEquals("b", recovery.candidate(2, true, "", PATHS));
    }

    @Test public void exhaustedCandidatesRetryWithCappedBackoff() {
        GpuPathRecovery recovery = new GpuPathRecovery();
        long now = 0;
        for (long delay : new long[]{15000, 30000, 60000, 120000, 120000}) {
            assertEquals("a", recovery.candidate(now, true, "", PATHS));
            assertEquals("b", recovery.candidate(now, true, "", PATHS));
            assertEquals("", recovery.candidate(now + delay - 1, true, "", PATHS));
            now += delay;
        }
    }

    @Test public void temporaryFailureDoesNotInvalidateKnownPath() {
        GpuPathRecovery recovery = new GpuPathRecovery();
        assertEquals("known", recovery.afterRead(true, "known", "", false));
        assertEquals("known", recovery.afterRead(false, "known", "", false));
        assertEquals("known", recovery.afterRead(true, "known", "", false));
        assertEquals("", recovery.afterRead(true, "known", "invalid", false));
        assertEquals("a", recovery.candidate(1, true, "", PATHS));
    }

    @Test public void validZeroLoadAndRecoveredPathsResetFailureEvidence() {
        GpuPathRecovery recovery = new GpuPathRecovery();
        recovery.afterRead(true, "known", "", false);
        recovery.afterRead(true, "known", "", false);
        assertEquals("known", recovery.afterRead(true, "known", "known", true));
        assertEquals("known", recovery.afterRead(true, "known", "", false));
        assertEquals("", recovery.afterRead(true, "", "invalid", false));
        assertEquals("a", recovery.candidate(0, true, "", PATHS));
    }

    @Test public void frequencyAllowlistMatchesPrivilegedReader() {
        for (String path : GpuFrequency.EXTRA_PATHS)
            assertTrue(path, WirelessAdbHelperChannel.validPath(path));
        assertTrue(WirelessAdbHelperChannel.validPath(""));
        assertFalse(WirelessAdbHelperChannel.validPath("/proc/self/mem"));
        assertFalse(WirelessAdbHelperChannel.validPath("/sys/../proc/stat"));
        assertFalse(WirelessAdbHelperChannel.validPath("/sys/foo/.."));
        assertFalse(WirelessAdbHelperChannel.validPath("/sys/foo;id"));
    }
}
