package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WadbRequestPolicyTest {
    @Test public void deadlinesLeaveTimeForReplyAndTransportCleanup() {
        assertTrue(WadbRequestPolicy.LEGACY_MS < WadbRequestPolicy.REPLY_MS);
        assertTrue(WadbRequestPolicy.REPLY_MS < WadbRequestPolicy.ACTIVE_MS);
        assertTrue(WadbRequestPolicy.ACTIVE_MS < WadbRequestPolicy.CONSUMER_MS);
    }

    @Test public void queueDelayDoesNotRetireRecentlyStartedRequest() {
        assertFalse(WadbRequestPolicy.activeDeadlineExpired(-1, 6500));
        assertFalse(WadbRequestPolicy.activeDeadlineExpired(4500, 6500));
        assertFalse(WadbRequestPolicy.activeDeadlineExpired(500, 6499));
        assertTrue(WadbRequestPolicy.activeDeadlineExpired(500, 6500));
    }

    @Test public void drainedGapPreservesOnlyReadyLiveOfflineHelper() {
        Throwable drained = new WadbOfflineLane.SchedulingGap("read", 9000);
        assertTrue(WadbRequestPolicy.retainAfterSchedulingGap(true, true, drained));
        assertFalse(WadbRequestPolicy.retainAfterSchedulingGap(false, true, drained));
        assertFalse(WadbRequestPolicy.retainAfterSchedulingGap(true, false, drained));
        assertFalse(WadbRequestPolicy.retainAfterSchedulingGap(true, true,
                new java.io.IOException("still blocked")));
        assertFalse(WadbRequestPolicy.retainAfterSchedulingGap(true, true,
                new java.io.IOException("unknown transaction state", drained)));
        assertFalse(WadbRequestPolicy.retainAfterSchedulingGap(true, true,
                new SecurityException("revoked")));
    }

    @Test public void offlineConsumerCannotRetireTransportBeforeBinderLaneFinishes() {
        assertFalse(WadbRequestPolicy.retireOnConsumerDeadline(true, 500, 6500));
        assertFalse(WadbRequestPolicy.retireOnConsumerDeadline(true, 500, 60000));
        assertTrue(WadbRequestPolicy.retireOnConsumerDeadline(false, 500, 6500));
        assertFalse(WadbRequestPolicy.retireOnConsumerDeadline(false, 500, 6499));
        assertFalse(WadbRequestPolicy.retireOnConsumerDeadline(false, -1, 6500));
    }

    @Test public void invalidRequestsAreRejectedBeforeAccessingStream() throws Exception {
        // Null stream is intentional: reaching any write would fail the test.
        WirelessAdbHelperChannel channel = new WirelessAdbHelperChannel(null, () -> false, null);
        rejects(() -> channel.latency("bad\nlayer"));
        rejects(() -> channel.legacyLatency("bad\tlayer"));
        rejects(() -> channel.counter("bad package"));
        rejects(() -> channel.legacyCounter("bad package"));
        rejects(() -> channel.metrics("/proc/self/mem", "", 0));
        rejects(() -> channel.profiledMetrics("bad\nprofile"));
        rejects(() -> channel.probeRead("/etc/passwd"));
        rejects(() -> channel.probeList("/sys/../data"));
    }

    private interface Request { String read() throws Exception; }

    private static void rejects(Request request) throws Exception {
        try {
            request.read();
            fail("Expected local rejection");
        } catch (WadbRequestPolicy.LocalRejection expected) {
            assertNotNull(expected.getMessage());
        }
    }
}
