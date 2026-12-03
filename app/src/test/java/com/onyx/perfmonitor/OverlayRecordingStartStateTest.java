package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class OverlayRecordingStartStateTest {
    @Test public void openingActivityDuringPendingStartRestoresOverlay() {
        OverlayRecordingStartState state = new OverlayRecordingStartState();
        Object token = state.begin();
        assertTrue(OverlayRecordingUiState.shouldRestoreOnLaunch(true, true, state.isPending(), false));
        state.complete(token);
        assertFalse(state.isPending());
        assertTrue(OverlayRecordingUiState.shouldRestoreOnLaunch(true, true, state.isPending(), true));
    }

    @Test public void stalePreferencesDoNotRestoreWithoutLiveRequestOrRecorder() {
        assertFalse(OverlayRecordingUiState.shouldRestoreOnLaunch(true, true, false, false));
        assertFalse(OverlayRecordingUiState.shouldRestoreOnLaunch(true, false, true, true));
        assertFalse(OverlayRecordingUiState.shouldRestoreOnLaunch(false, true, true, true));
    }

    @Test public void oldCompletionCannotClearNewPendingStart() {
        OverlayRecordingStartState state = new OverlayRecordingStartState();
        Object old = state.begin();
        state.complete(old);
        Object next = state.begin();
        state.complete(old);
        state.complete(null);
        assertTrue(state.isPending());
        state.complete(next);
        assertFalse(state.isPending());
    }

    @Test public void failedOrCancelledStartDoesNotLeavePendingState() {
        OverlayRecordingStartState state = new OverlayRecordingStartState();
        state.complete(state.begin());
        assertFalse(OverlayRecordingUiState.shouldRestoreOnLaunch(true, true, state.isPending(), false));
    }
}
