package com.onyx.perfmonitor;

/** Overlay UI synchronization must never mutate an app-owned recording. */
final class OverlayRecordingUiState {
    enum Change { NONE, RESTORE, CLEAR }
    private OverlayRecordingUiState() {}

    static Change resolve(boolean running, boolean overlayUi, boolean overlayRecording) {
        if (running && !overlayUi) return Change.NONE;
        if (overlayRecording) return overlayUi ? Change.NONE : Change.RESTORE;
        return overlayUi ? Change.CLEAR : Change.NONE;
    }

    static boolean shouldRestoreOnLaunch(boolean recording, boolean overlayOwner,
                                         boolean pendingStart, boolean activeRecorder) {
        return recording && overlayOwner && (pendingStart || activeRecorder);
    }

    static boolean ownsAppRecording(boolean running, boolean overlayUi) {
        return running && !overlayUi;
    }
}
