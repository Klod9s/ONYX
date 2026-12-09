package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class RootAccessProbeStateTest {
    private static void deny(RootAccessProbeState s, long now) {
        long token = s.dueGeneration(now);
        assertNotEquals(RootAccessProbeState.NOT_DUE, token);
        s.complete(token, false, now);
    }

    @Test public void pendingCheckIsNotAConfirmedNoRootResult() {
        RootAccessProbeState s = new RootAccessProbeState();
        assertFalse(s.hasCompletedCheck());
        assertFalse(s.hasRoot());
        long old = s.dueGeneration(100);
        s.reset();
        s.complete(old, false, 200);
        assertFalse(s.hasCompletedCheck());
        s.complete(s.dueGeneration(300), false, 300);
        assertTrue(s.hasCompletedCheck());
        assertFalse(s.hasRoot());
        s.reset();
        assertFalse(s.hasCompletedCheck());
    }

    @Test public void normalRetryIntervalsAreUnchanged() {
        RootAccessProbeState s = new RootAccessProbeState();
        deny(s, 100);
        assertEquals(RootAccessProbeState.NOT_DUE, s.dueGeneration(1099));
        deny(s, 1100);
        deny(s, 2100);
        assertEquals(RootAccessProbeState.NOT_DUE, s.dueGeneration(62099));
        long token = s.dueGeneration(62100);
        assertNotEquals(RootAccessProbeState.NOT_DUE, token);
        s.complete(token, true, 62100);
        assertTrue(s.hasRoot());
        assertEquals(RootAccessProbeState.NOT_DUE, s.dueGeneration(92099));
        assertNotEquals(RootAccessProbeState.NOT_DUE, s.dueGeneration(92100));
    }

    @Test public void disconnectBypassesMinuteBackoffAndAllowsLateGrant() {
        RootAccessProbeState s = new RootAccessProbeState();
        s.observeShizuku(true, 100);
        deny(s, 100);
        deny(s, 1100);
        deny(s, 2100);
        s.onShizukuDisconnected(5000);
        for (long now = 5000; now < 15000; now += 1000) deny(s, now);
        long token = s.dueGeneration(15000);
        assertNotEquals(RootAccessProbeState.NOT_DUE, token);
        s.complete(token, true, 15000);
        assertTrue(s.hasRoot());
        assertEquals(RootAccessProbeState.NOT_DUE, s.dueGeneration(16000));
    }

    @Test public void sampledPermissionLossWorksWithoutDeathCallback() {
        RootAccessProbeState s = new RootAccessProbeState();
        s.observeShizuku(true, 100);
        deny(s, 100);
        deny(s, 1100);
        deny(s, 2100);
        s.observeShizuku(false, 3000);
        deny(s, 3000);
        s.observeShizuku(false, 3500);
        assertEquals(RootAccessProbeState.NOT_DUE, s.dueGeneration(3500));
    }

    @Test public void recoveryIsBoundedAndDuplicateDeathDoesNotExtendIt() {
        RootAccessProbeState s = new RootAccessProbeState();
        s.observeShizuku(true, 100);
        s.onShizukuDisconnected(1000);
        for (long now = 1000; now < 16000; now += 1000) deny(s, now);
        s.onShizukuDisconnected(15500);
        assertEquals(RootAccessProbeState.NOT_DUE, s.dueGeneration(16000));
        assertNotEquals(RootAccessProbeState.NOT_DUE, s.dueGeneration(75000));
    }

    @Test public void staleProbeCannotOverwriteDisconnectReset() {
        RootAccessProbeState s = new RootAccessProbeState();
        s.observeShizuku(true, 100);
        long old = s.dueGeneration(100);
        s.onShizukuDisconnected(200);
        s.complete(old, false, 300);
        long next = s.dueGeneration(300);
        assertNotEquals(old, next);
        assertNotEquals(RootAccessProbeState.NOT_DUE, next);
        s.complete(next, true, 400);
        assertTrue(s.hasRoot());
    }

    @Test public void explicitResetKeepsConfirmedRootUntilRechecked() {
        RootAccessProbeState s = new RootAccessProbeState();
        s.complete(s.dueGeneration(100), true, 100);
        s.reset();
        assertTrue(s.hasRoot());
        long token = s.dueGeneration(101);
        assertNotEquals(RootAccessProbeState.NOT_DUE, token);
        s.complete(token, false, 101);
        assertFalse(s.hasRoot());
    }
    @org.junit.Test public void settingsRecheckRespectsRootProbeDeadlines() {
        RootAccessProbeState state = new RootAccessProbeState();
        org.junit.Assert.assertEquals(1000L, state.nextCheckDelay(100));
        state.complete(state.dueGeneration(100), true, 100);
        org.junit.Assert.assertEquals(29_000L, state.nextCheckDelay(1100));
        state.reset();
        org.junit.Assert.assertEquals(1000L, state.nextCheckDelay(1200));
    }
}
