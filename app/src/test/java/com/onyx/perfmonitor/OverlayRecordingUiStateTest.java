package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class OverlayRecordingUiStateTest {
    @Test public void lateOverlayEventCannotClearAppRecording() {
        assertEquals(OverlayRecordingUiState.Change.NONE,
                OverlayRecordingUiState.resolve(true, false, false));
        assertEquals(OverlayRecordingUiState.Change.NONE,
                OverlayRecordingUiState.resolve(true, false, true));
        assertTrue(OverlayRecordingUiState.ownsAppRecording(true, false));
    }

    @Test public void stoppedOverlayClearsOnlyItsOwnUi() {
        assertEquals(OverlayRecordingUiState.Change.CLEAR,
                OverlayRecordingUiState.resolve(true, true, false));
        assertFalse(OverlayRecordingUiState.ownsAppRecording(true, true));
        assertEquals(OverlayRecordingUiState.Change.NONE,
                OverlayRecordingUiState.resolve(false, false, false));
    }

    @Test public void resumedActivityRestoresActiveOverlayOnce() {
        assertEquals(OverlayRecordingUiState.Change.RESTORE,
                OverlayRecordingUiState.resolve(false, false, true));
        assertEquals(OverlayRecordingUiState.Change.NONE,
                OverlayRecordingUiState.resolve(true, true, true));
    }
}
