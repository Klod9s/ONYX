package com.onyx.perfmonitor;

/**
 * Owns the start/stop lifecycle for a monitoring session.
 * MainActivity remains responsible for rendering the associated UI.
 */
final class SessionController {
    private final MainActivity activity;
    private Boolean lastRecording;
    private HydraRecording hydra;
    final BenchmarkTimer benchmark;

    SessionController(MainActivity activity) {
        this.activity = activity;
        benchmark = new BenchmarkTimer(activity.handler);
    }

    void toggle() {
        syncOverlaySessionState();
        if (activity.isOverlaySession()) {
            if (!FloatingFpsService.isServiceAlive()) {
                // Hidden windows can still have a live recorder. Only clear
                // stale state if no service exists to finalize the session.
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
                activity.sessionAccessModes.reset();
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
        activity.startButton.setText(buttonLabel(activity, recording));

        activity.startButton.setBackground(activity.sessionButtonBackground(recording));
    }

    static String buttonLabel(MainActivity activity, boolean recording) {
        int minutes = BenchmarkTimer.selected(activity.getPrefs());
        if (minutes > 0) return (recording ? "Stop benchmark" : "Benchmark") + " · " + minutes + " min";
        return activity.isMinimalUi() ? (recording ? "Stop" : "Record")
                : recording ? "STOP SESSION" : "START SESSION";
    }

    void startSession() {
        syncOverlaySessionState();
        if (activity.running || activity.isOverlaySession()) return;

        activity.samples.clear();
        activity.csv.setLength(0);
        activity.sessionAccessModes.reset();

        SessionCsvFormatter.appendHeader(activity.csv);
        activity.sessionMetadata = SessionMetadata.capture(activity);

        activity.monitoringEngine.resetCpuBaseline();
        long startedAt = activity.monitoringEngine.resetSessionClock();
        if (SessionDataPreferences.framePacingEnabled(activity)) {
            activity.monitoringEngine.beginFrameCapture();
        }
        hydra = new HydraRecording(activity);
        activity.sessionMetadata += hydra.metadata();
        activity.sessionId++;
        activity.running = true;
        activity.overlaySessionUi = false;

        activity.getSharedPreferences("session_state", android.content.Context.MODE_PRIVATE)
                .edit()
                .putBoolean("recording", true)
                .putString("owner", FloatingFpsService.SESSION_OWNER_APP)
                .putLong("start_elapsed_ms", startedAt)
                .apply();

        int session = activity.sessionId;
        benchmark.start(startedAt, BenchmarkTimer.selected(activity.getPrefs()), () -> {
            if (session != activity.sessionId || activity.isOverlaySession()) return;
            stopSession();
            activity.syncSamplingOwner();
        });
        runOnUi(() -> {
            updateRecordingButton(true, true);
            if (activity.summary != null) {
                activity.summary.setText("Session in progress…");
            }
            activity.refreshStatusPill();
        });
    }

    void finishHydra() {
        if (hydra != null) {
            hydra.finish();
            hydra = null;
        }
    }

    void stopSession() {
        if (!OverlayRecordingUiState.ownsAppRecording(activity.running, activity.overlaySessionUi)) return;

        benchmark.cancel();
        activity.running = false;
        finishHydra();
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