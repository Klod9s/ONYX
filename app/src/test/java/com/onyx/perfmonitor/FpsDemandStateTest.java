package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class FpsDemandStateTest {
    @Test public void repeatedDemandDoesNotInvalidateAnInFlightProbe() {
        FpsDemandState state = new FpsDemandState();
        assertTrue(state.update(true, 100));
        FpsDemandState.Snapshot active = state.snapshot();
        assertFalse(state.update(true, 200));
        assertTrue(state.accepts(active));
    }

    @Test public void suspendAndResumeRejectsOldProbeEvenForSamePackage() {
        FpsDemandState state = new FpsDemandState();
        state.update(true, 100);
        FpsDemandState.Snapshot old = state.snapshot();
        state.update(false, 200);
        assertFalse(state.accepts(old));
        state.update(true, 300);
        assertFalse(state.accepts(old));
        assertTrue(state.accepts(state.snapshot()));
    }

    @Test public void idleRetentionIsNotExtendedByRepeatedHiddenSamples() {
        FpsDemandState state = new FpsDemandState();
        state.update(true, 100);
        state.update(false, 200);
        assertFalse(state.update(false, 14000));
        assertFalse(FpsDemandState.expired(state.snapshot(), 15000, 15199));
        assertTrue(FpsDemandState.expired(state.snapshot(), 15000, 15200));
    }

    @Test public void sampleLeaseExpiresEvenWhileParked() {
        FpsDemandState state = new FpsDemandState();
        state.update(true, 100);
        state.update(false, 200);
        assertFalse(FpsDemandState.expired(state.snapshot(), 200, 3200));
        assertTrue(FpsDemandState.expired(state.snapshot(), 200, 3201));
        state.update(true, 3300);
        assertFalse(FpsDemandState.expired(state.snapshot(), 3300, 6300));
        assertTrue(FpsDemandState.expired(state.snapshot(), 3300, 6301));
    }

    @Test public void hiddenOverlayDoesNotOverrideOtherFrameConsumers() {
        assertTrue(MetricMask.ALL.or(MetricMask.NONE).needsFrameData());
        assertTrue(new MetricMask(MetricMask.FRAME_PACING).or(MetricMask.NONE).needsFrameData());
        assertFalse(new MetricMask(MetricMask.CPU_USAGE).or(MetricMask.NONE).needsFrameData());
    }
    @Test public void parkedWaitUsesEarlierLeaseOrRetentionDeadline() {
        FpsDemandState state = new FpsDemandState();
        state.update(true, 100);
        state.update(false, 200);
        FpsDemandState.Snapshot parked = state.snapshot();
        assertEquals(3001L, FpsDemandState.parkedWaitMs(parked, 200, 200));
        assertEquals(2001L, FpsDemandState.parkedWaitMs(parked, 200, 1200));
        assertEquals(1L, FpsDemandState.parkedWaitMs(parked, 200, 3200));
        assertEquals(200L, FpsDemandState.parkedWaitMs(parked, 15000, 15000));
        assertTrue(FpsDemandState.expired(parked, 15000, 15200));
    }
}
