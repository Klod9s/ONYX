package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class WirelessAdbForegroundPolicyTest {
    @Test public void structuredOffDisablesListenerAndEagerButNotDirectFallback() {
        WirelessAdbForegroundPolicy p = new WirelessAdbForegroundPolicy(true, false, true, true, 37, true);
        assertTrue(p.direct);
        assertFalse(p.structured);
        assertFalse(p.events);
        assertFalse(p.eager);
        assertEquals("", p.command(false));
        assertEquals(1, p.flags());
    }
    @Test public void directAndStructuredAreIndependent() {
        WirelessAdbForegroundPolicy p = new WirelessAdbForegroundPolicy(false, true, false, true, 37, true);
        assertFalse(p.direct);
        assertTrue(p.structured);
        assertFalse(p.eager);
        assertEquals("T", p.command(false));
        assertEquals("T", p.command(true));
    }
    @Test public void eventCacheRequiresAndroid12AndEagerRequiresOwner() {
        WirelessAdbForegroundPolicy old = new WirelessAdbForegroundPolicy(true, true, true, true, 30, true);
        assertFalse(old.events);
        assertEquals("T", old.command(false));
        WirelessAdbForegroundPolicy passive = new WirelessAdbForegroundPolicy(true, true, true, true, 37, false);
        assertTrue(passive.events);
        assertFalse(passive.eager);
        assertEquals("WE", passive.command(false));
        assertEquals("WV", passive.command(true));
        WirelessAdbForegroundPolicy push = new WirelessAdbForegroundPolicy(true, true, true, true, 37, true);
        assertTrue(push.eager);
        assertEquals("WQ", push.command(false));
        assertEquals("WW", push.command(true));
    }
    @Test public void framedEventReplyDistinguishesUnsupportedAndInactive() {
        assertNull(WirelessAdbForegroundPolicy.parseEventReply(""));
        assertNull(WirelessAdbForegroundPolicy.parseEventReply("com.example.game"));
        assertNull(WirelessAdbForegroundPolicy.parseEventReply("ONYX_WADB_FG2:2:bad"));
        WirelessAdbForegroundPolicy.EventReply inactive =
                WirelessAdbForegroundPolicy.parseEventReply(
                        WirelessAdbForegroundPolicy.eventReply(false, "com.example.game"));
        assertNotNull(inactive);
        assertFalse(inactive.active);
        assertEquals("com.example.game", inactive.result);
        WirelessAdbForegroundPolicy.EventReply active =
                WirelessAdbForegroundPolicy.parseEventReply(
                        WirelessAdbForegroundPolicy.eventReply(true, ""));
        assertNotNull(active);
        assertTrue(active.active);
        assertEquals("", active.result);
    }
    @Test public void eventCacheIsBoundedEvenWhenNoCallbacksArrive() {
        assertEquals(1000L, WirelessAdbForegroundPolicy.eventCacheMaxAge(false));
        assertEquals(5000L, WirelessAdbForegroundPolicy.eventCacheMaxAge(true));
    }
    @Test public void brokenEventPathCanRetryPlainStructured() {
        assertTrue(WirelessAdbForegroundPolicy.retryPlainStructured(null));
        assertTrue(WirelessAdbForegroundPolicy.retryPlainStructured(""));
        assertTrue(WirelessAdbForegroundPolicy.retryPlainStructured(ExperimentalLatencyTransport.ERROR_PREFIX + "busy"));
        assertFalse(WirelessAdbForegroundPolicy.retryPlainStructured("com.example.game"));
    }
    @Test public void systemUiCannotSuppressForegroundFallback() {
        assertEquals("", WirelessAdbForegroundPolicy.candidate("com.android.systemui"));
        assertEquals("", WirelessAdbForegroundPolicy.candidate(" com.android.systemui "));
        assertEquals("", WirelessAdbForegroundPolicy.candidate(null));
        assertEquals("com.example.game", WirelessAdbForegroundPolicy.candidate("com.example.game"));
        String error = ExperimentalLatencyTransport.ERROR_PREFIX + "busy";
        assertEquals(error, WirelessAdbForegroundPolicy.candidate(error));
    }
    @Test public void hiddenRecoveryBypassesStaleTaskAndPreservesToggles() throws Exception {
        WirelessAdbForegroundPolicy all = new WirelessAdbForegroundPolicy(true, true, true, true, 37, true);
        assertEquals("com.example.visible", all.recoverHidden(
                () -> "com.example.visible",
                () -> { throw new AssertionError("Unneeded task query"); },
                () -> { throw new AssertionError("Unneeded dumpsys"); }));
        assertEquals("com.example.visible", all.recoverHidden(
                () -> "com.android.systemui",
                () -> "com.example.visible",
                () -> { throw new AssertionError("Unneeded dumpsys"); }));
        WirelessAdbForegroundPolicy legacy = new WirelessAdbForegroundPolicy(false, false, true, true, 37, true);
        assertEquals("com.example.visible", legacy.recoverHidden(
                () -> { throw new AssertionError("Disabled window query"); },
                () -> { throw new AssertionError("Disabled task query"); },
                () -> "com.example.visible"));
        assertEquals("", all.recoverHidden(() -> "", () -> "", () -> "com.android.systemui"));
    }
    @Test public void onlyExactNotificationMarkerIsOutOfBand() {
        assertTrue(WirelessAdbForegroundPolicy.isTaskSignal(RootMetricsHelper.TASK_CHANGED_MARKER));
        assertFalse(WirelessAdbForegroundPolicy.isTaskSignal(RootMetricsHelper.END_MARKER));
        assertFalse(WirelessAdbForegroundPolicy.isTaskSignal("com.example.game"));
        assertFalse(WirelessAdbForegroundPolicy.isTaskSignal(RootMetricsHelper.TASK_CHANGED_MARKER + "x"));
    }
}
