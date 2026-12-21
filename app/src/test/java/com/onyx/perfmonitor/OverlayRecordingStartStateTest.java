package com.onyx.perfmonitor;

import android.content.SharedPreferences;
import org.junit.Test;
import static org.mockito.Mockito.*;
import static org.junit.Assert.*;

public class OverlayRecordingStartStateTest {
    @Test public void coldStartResetsStaleRecordingOnceAndLeavesRecoveryDataAlone() {
        SharedPreferences prefs = mock(SharedPreferences.class);
        SharedPreferences.Editor editor = mock(SharedPreferences.Editor.class, RETURNS_SELF);
        when(prefs.getBoolean("recording", false)).thenReturn(true);
        when(prefs.edit()).thenReturn(editor);
        OverlayRecordingStartState state = new OverlayRecordingStartState();
        state.initialize(prefs);
        Object token = state.begin();
        state.initialize(prefs);
        assertTrue(state.isPending());
        state.complete(token);
        state.initialize(prefs);
        verify(editor).putBoolean("recording", false);
        verify(editor).putString("owner", "none");
        verify(editor).remove("start_elapsed_ms");
        verify(editor).apply();
        verifyNoMoreInteractions(editor);
    }

    @Test public void startingServiceAfterDashboardRecordingDoesNotResetLiveOwner() {
        SharedPreferences prefs = mock(SharedPreferences.class);
        when(prefs.getBoolean("recording", false)).thenReturn(false, true);
        OverlayRecordingStartState state = new OverlayRecordingStartState();
        state.initialize(prefs);
        state.initialize(prefs);
        verify(prefs, never()).edit();
    }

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
