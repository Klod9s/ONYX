package com.onyx.perfmonitor;

import android.os.Handler;

/**
 * Coordinates background sampling and delivery of samples to the Activity.
 * The Activity remains the owner of session state and UI rendering.
 */
final class SamplingController {
    private final MainActivity activity;
    private boolean busy;

    private final Runnable sampler = new Runnable() {
        @Override
        public void run() {
            if (busy || !isNeeded()) return;
            OverlayMetricsStore.setAppSamplingNeeded(true);
            final int generation = OverlayMetricsStore.appSampleGeneration();
            busy = true;

            final int currentSessionId = activity.sessionId;
            final boolean recording = activity.running
                    && !activity.isOverlaySession();
            final boolean overlayActive = MetricMask.overlayActive(activity);
            final MetricMask mask = MetricMask.resolve(
                    activity,
                    activity.isAppForeground && activity.selectedTab == 0,
                    recording,
                    false);

            activity.worker.execute(() -> {
                String detected = "ANDROID";
                Sample taken = null;
                final long sampleStartMs = android.os.SystemClock.elapsedRealtime();

                try {
                    if (OverlayMetricsStore.isCurrentGeneration(generation)) {
                        taken = activity.monitoringEngine.sample(recording, mask, overlayActive);
                    }
                    detected = activity.monitoringEngine.getMonitoringMode();
                    activity.cachedMonitoringMode = detected;

                    if ("SHIZUKU".equals(detected)
                            && !activity.monitoringEngine.hasLiveShizukuService()) {
                        activity.runOnUiThread(() -> {
                            if (!activity.isFinishing() && !activity.isDestroyed()
                                    && !activity.monitoringEngine.hasLiveShizukuService()) {
                                activity.startShizukuService();
                            }
                        });
                    }
                } catch (Throwable error) {
                    android.util.Log.e("ONYX_SAMPLE", "sample failed", error);
                }

                if (!OverlayMetricsStore.isCurrentGeneration(generation)) {
                    activity.monitoringEngine.stopFpsLoop();
                }
                final String mode = detected;
                final Sample sample = taken;
                final String foreground = activity.monitoringEngine.overlayForegroundForSample(sample);

                activity.runOnUiThread(() -> {
                    busy = false;

                    if (currentSessionId != activity.sessionId || !isNeeded()
                            || !OverlayMetricsStore.isCurrentGeneration(generation)) {
                        scheduleAt(sampleStartMs + 500L);
                        return;
                    }
                    if (activity.isAppForeground && activity.selectedTab == 0) {
                        activity.setStatus(mode
                                + (activity.running ? " · RECORDING" : " · READY"), false);
                    }
                    if (!activity.overlayMetricsStore.publishOwnedSample(
                            sample, mode, generation, overlayActive && MetricMask.overlayActive(activity),
                            foreground)) {
                        scheduleAt(sampleStartMs + 500L);
                        return;
                    }
                    if (sample != null) {
                        if (activity.running && !activity.isOverlaySession()) {
                            if (!activity.samples.isEmpty()) {
                                Sample previous = activity.samples.get(
                                        activity.samples.size() - 1);

                                int drop = previous.battery - sample.battery;
                                long elapsed = sample.timeMs - previous.timeMs;

                                boolean previousBatteryValid =
                                        previous.battery >= 0 && previous.battery <= 100;
                                boolean currentBatteryValid =
                                        sample.battery >= 0 && sample.battery <= 100;

                                if (previousBatteryValid && currentBatteryValid
                                        && drop > 0 && elapsed > 0) {
                                    sample.secondsPerPercent =
                                            (elapsed / 1000.0) / drop;
                                }
                            }

                            Sample sessionSample = SessionDataPreferences.forSession(
                                    sample, activity);
                            activity.samples.add(sessionSample);
                            SessionCsvFormatter.appendSample(activity.csv, sessionSample);
                        }

                        if (activity.isAppForeground && activity.selectedTab == 0) {
                            activity.render(sample);
                        }
                    }

                    scheduleAt(sampleStartMs + 500L);
                });
            });
        }
    };

    private Sample lastMirroredSample;
    private String lastMirroredMode;

    private final Runnable overlayMirror = new Runnable() {
        @Override
        public void run() {
            if (!shouldMirrorOverlay()) return;
            OverlayMetricsStore.SampleSnapshot snap =
                    OverlayMetricsStore.readSampleSnapshot();
            if (snap != null) {
                if (!snap.mode.equals(lastMirroredMode)) {
                    lastMirroredMode = snap.mode;
                    activity.cachedMonitoringMode = snap.mode;
                    activity.setStatus(snap.mode + " · RECORDING", false);
                }
                if (snap.sample != lastMirroredSample) {
                    lastMirroredSample = snap.sample;
                    activity.render(snap.sample);
                }
            }
            activity.handler.postDelayed(this, 500L);
        }
    };

    private boolean shouldMirrorOverlay() {
        return activity.isOverlaySession()
                && activity.isAppForeground
                && activity.selectedTab == 0;
    }

    private void syncMonitorMirror() {
        boolean visible = activity.isAppForeground && activity.selectedTab == 0;
        OverlayMetricsStore.setMonitorVisible(visible);
        OverlayMetricsStore.setAppSamplingNeeded(isNeeded());
        activity.handler.removeCallbacks(overlayMirror);
        lastMirroredSample = null;
        lastMirroredMode = null;
        if (shouldMirrorOverlay()) {
            overlayMirror.run();
        }
    }

    SamplingController(MainActivity activity) {
        this.activity = activity;
    }

    /**
     * Whether the app's own engine should be sampling. Exactly one engine
     * samples at a time: the app (Monitor tab in the foreground, or an
     * app-owned session) or the overlay service (everything else).
     */
    boolean isNeeded() {
        if (activity.isOverlaySession()) return false;   // service owns it
        if (activity.running) return true;               // app-owned session
        return activity.isAppForeground && activity.selectedTab == 0;
    }

    private void resetCpuBaselineAsync() {
        try {
            activity.worker.execute(() -> activity.monitoringEngine.resetCpuBaseline());
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
    }

    void onMonitorTabChanged() {
        syncMonitorMirror();
        activity.handler.removeCallbacks(sampler);
        if (isNeeded()) {
            wake();
        } else {
            activity.monitoringEngine.stopFpsLoop();
            resetCpuBaselineAsync();
        }
    }

    void schedule() {
        if (isNeeded()) {
            activity.handler.postDelayed(sampler, 500);
        } else {
            resetCpuBaselineAsync();
        }
    }

    private void scheduleAt(long targetTimeMs) {
        if (isNeeded()) {
            long delayMs = Math.max(
                    0L,
                    targetTimeMs - android.os.SystemClock.elapsedRealtime()
            );
            activity.handler.postDelayed(sampler, delayMs);
        } else {
            resetCpuBaselineAsync();
        }
    }

    void wake() {
        syncMonitorMirror();
        activity.handler.removeCallbacks(sampler);
        if (isNeeded()) {
            sampler.run();
        } else {
            resetCpuBaselineAsync();
        }
    }

    void stop() {
        activity.handler.removeCallbacks(sampler);
        activity.handler.removeCallbacks(overlayMirror);
        OverlayMetricsStore.setMonitorVisible(false);
        OverlayMetricsStore.setAppSamplingNeeded(false);
        activity.monitoringEngine.stopFpsLoop();
        lastMirroredSample = null;
        lastMirroredMode = null;
    }
}