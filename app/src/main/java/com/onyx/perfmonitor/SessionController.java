package com.onyx.perfmonitor;

/**
 * Owns the start/stop lifecycle for a monitoring session.
 * MainActivity remains responsible for rendering the associated UI.
 */
final class SessionController {
    private final MainActivity activity;
    private Boolean lastRecording;

    SessionController(MainActivity activity) {
        this.activity = activity;
    }

    void toggle() {
        syncOverlaySessionState();
        if (activity.isOverlaySession()) {
            android.content.SharedPreferences overlayPrefs =
                    activity.getSharedPreferences("overlay_settings",
                            android.content.Context.MODE_PRIVATE);
            if (!overlayPrefs.getBoolean("overlay_enabled", false)) {
                // The service may already have been stopped. Clear stale state
                // locally instead of starting it again just to send STOP.
                activity.getSharedPreferences("session_state",
                                android.content.Context.MODE_PRIVATE).edit()
                        .putBoolean("recording", false)
                        .putString("owner", FloatingFpsService.SESSION_OWNER_NONE)
                        .apply();
                syncOverlaySessionState();
                activity.syncSamplingOwner();
                return;
            }
            android.content.Intent stop = new android.content.Intent(
                    activity, FloatingFpsService.class);
            stop.setAction(FloatingFpsService.ACTION_STOP_RECORDING);
            activity.startService(stop);
        } else if (activity.running) {
            stopSession();
        } else {
            startSession();
        }
    }

    void restoreOverlaySession() {
        activity.running = true;
        activity.overlaySessionUi = true;
        activity.sessionId++;
        runOnUi(() -> {
            updateRecordingButton(true, true);
            if (activity.summary != null) {
                activity.summary.setText("Session in progress… (floating overlay)");
            }
            activity.refreshStatusPill();
        });
    }

    void syncOverlaySessionState() {
        // Resolve state on the UI thread, not from a captured stale broadcast.
        runOnUi(() -> {
            OverlayRecordingUiState.Change change = OverlayRecordingUiState.resolve(
                    activity.running, activity.overlaySessionUi, activity.isOverlaySession());
            if (change == OverlayRecordingUiState.Change.RESTORE) {
                restoreOverlaySession();
            } else if (change == OverlayRecordingUiState.Change.CLEAR) {
                activity.running = false;
                activity.overlaySessionUi = false;
                activity.sessionId++;
                activity.samples.clear();
                activity.csv.setLength(0);
                updateRecordingButton(false, true);
                if (activity.summary != null) {
                    activity.summary.setText("Overlay recording ended.");
                }
                activity.refreshStatusPill();
            }
        });
    }

    private void updateRecordingButton(boolean recording) {
        updateRecordingButton(recording, false);
    }

    private void updateRecordingButton(boolean recording, boolean force) {
        if (!force && lastRecording != null && lastRecording == recording) return;
        lastRecording = recording;

        if (activity.startButton == null) return;
        activity.startButton.setText(recording
                ? "STOP SESSION" : "START SESSION");

        activity.startButton.setBackground(recording
                ? GlassStyle.recordingButton(activity.dp(14), activity.dp(1))
                : GlassStyle.primaryButton(activity.getAppAccentColor(),
                activity.dp(14), activity.dp(1)));
    }

    void startSession() {
        syncOverlaySessionState();
        if (activity.running || activity.isOverlaySession()) return;

        activity.samples.clear();
        activity.csv.setLength(0);

        SessionCsvFormatter.appendHeader(activity.csv);

        activity.monitoringEngine.resetCpuBaseline();
        activity.monitoringEngine.resetSessionClock();
        if (SessionDataPreferences.framePacingEnabled(activity)) {
            activity.monitoringEngine.beginFrameCapture();
        }
        activity.sessionId++;
        activity.running = true;
        activity.overlaySessionUi = false;

        activity.getSharedPreferences("session_state", android.content.Context.MODE_PRIVATE)
                .edit()
                .putBoolean("recording", true)
                .putString("owner", FloatingFpsService.SESSION_OWNER_APP)
                .apply();

        runOnUi(() -> {
            updateRecordingButton(true, true);
            if (activity.summary != null) {
                activity.summary.setText("Session in progress…");
            }
            activity.refreshStatusPill();
        });
    }

    void stopSession() {
        if (!OverlayRecordingUiState.ownsAppRecording(activity.running, activity.overlaySessionUi)) return;

        activity.running = false;
        activity.monitoringEngine.endFrameCapture();
        activity.getSharedPreferences("session_state", android.content.Context.MODE_PRIVATE)
                .edit()
                .putBoolean("recording", false)
                .putString("owner", FloatingFpsService.SESSION_OWNER_NONE)
                .apply();
        activity.sessionId++;

        String result = activity.makeSummary();

        runOnUi(() -> {
            updateRecordingButton(false, true);
            if (activity.summary != null) {
                activity.summary.setText(result);
            }
            activity.refreshStatusPill();
        });

        if (!activity.samples.isEmpty()) {
            activity.saveSession(result);
        }
    }

    private void runOnUi(Runnable action) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            action.run();
        } else {
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed()) {
                    action.run();
                }
            });
        }
    }
}