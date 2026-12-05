package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class ScreenSamplingStateTest {
    @Test public void onlyNonRecordingScreenOffSuspends() {
        assertFalse(ScreenSamplingState.shouldSuspend(true, false));
        assertFalse(ScreenSamplingState.shouldSuspend(true, true));
        assertFalse(ScreenSamplingState.shouldSuspend(false, true));
        assertTrue(ScreenSamplingState.shouldSuspend(false, false));
    }

    @Test public void externalScreenRemainsActiveIndependentlyOfPhone() {
        assertTrue(ScreenSamplingState.displayInteractive(17, android.view.Display.STATE_ON, false));
        assertFalse(ScreenSamplingState.displayInteractive(0, android.view.Display.STATE_OFF, true));
        assertFalse(ScreenSamplingState.displayInteractive(17, android.view.Display.STATE_OFF, true));
        assertFalse(ScreenSamplingState.displayInteractive(17, android.view.Display.STATE_UNKNOWN, true));
        assertTrue(ScreenSamplingState.displayInteractive(-1, android.view.Display.STATE_OFF, true));
        assertFalse(ScreenSamplingState.displayInteractive(-1, android.view.Display.STATE_ON, false));
    }

    @Test public void repeatedStateKeepsEpoch() {
        ScreenSamplingState state = new ScreenSamplingState();
        ScreenSamplingState.Snapshot active = state.snapshot();
        assertFalse(state.update(false));
        assertTrue(state.accepts(active));
        assertTrue(state.update(true));
        ScreenSamplingState.Snapshot idle = state.snapshot();
        assertFalse(state.update(true));
        assertSame(idle, state.snapshot());
        assertFalse(state.accepts(idle));
    }

    @Test public void rapidOffOnRejectsPreviousSample() {
        ScreenSamplingState state = new ScreenSamplingState();
        ScreenSamplingState.Snapshot before = state.snapshot();
        state.update(true);
        assertFalse(state.accepts(before));
        state.update(false);
        assertFalse(state.accepts(before));
        assertTrue(state.accepts(state.snapshot()));
    }

    @Test public void recordingCanStartAndStopWhileScreenOff() {
        ScreenSamplingState state = new ScreenSamplingState();
        state.update(ScreenSamplingState.shouldSuspend(false, false));
        state.update(ScreenSamplingState.shouldSuspend(false, true));
        ScreenSamplingState.Snapshot recording = state.snapshot();
        assertTrue(state.accepts(recording));
        assertFalse(state.update(ScreenSamplingState.shouldSuspend(true, true)));
        assertTrue(state.accepts(recording));
        state.update(ScreenSamplingState.shouldSuspend(false, false));
        assertFalse(state.accepts(recording));
    }
}
