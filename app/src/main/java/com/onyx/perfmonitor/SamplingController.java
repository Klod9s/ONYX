package com.onyx.perfmonitor;

import android.os.Handler;

/**
 * Coordinates background sampling and delivery of samples to the Activity.
 * The Activity remains the owner of session state and UI rendering.
 */
final class SamplingController {
    private final MainActivity activity;
    private final P9Profile uiProfile = new P9Profile();
    private boolean busy;
    private int lastBatterySessionId = -1;
    private int lastBatteryPercent = -1;
    private long lastBatteryChangeTimeMs = -1;
    private boolean screenInteractive = true;
    private boolean screenReceiverRegistered;
    private android.hardware.display.DisplayManager displayManager;
    private final android.hardware.display.DisplayManager.DisplayListener displayListener =
            new android.hardware.display.DisplayManager.DisplayListener() {
                @Override public void onDisplayAdded(int id) { onDisplayStateChanged(); }
                @Override public void onDisplayRemoved(int id) { onDisplayStateChanged(); }
                @Override public void onDisplayChanged(int id) { onDisplayStateChanged(); }
            };

    private boolean activityDisplayInteractive() {
        android.view.Display display = activity.getWindow().getDecorView().getDisplay();
        int id = display == null ? -1 : display.getDisplayId();
        // Preserve ordinary phone-only sleep semantics.
        if (id == 0 && OverlayMetricsStore.displayScope().id < 0) id = -1;
        return ScreenSamplingState.interactiveForDisplay(activity, id);
    }

    private void onDisplayStateChanged() {
        boolean previous = screenInteractive;
        refreshScreenState();
        if (previous == screenInteractive) return;
        if (activity.isAppForeground) activity.syncSamplingOwner();
        else if (isNeeded()) wake();
    }
    private final android.content.BroadcastReceiver screenReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context context, android.content.Intent intent) {
            boolean previous = screenInteractive;
            refreshScreenState();
            if (previous != screenInteractive && activity.getSharedPreferences("app_settings",
                    android.content.Context.MODE_PRIVATE).getBoolean(PerformanceTimings.PREF, false)) {
                android.util.Log.d("OnyxScreenSampling", "app interactive=" + screenInteractive
                        + " recording=" + (activity.running && !activity.isOverlaySession())
                        + " suspended=" + activity.monitoringEngine.isScreenSuspended());
            }
            if (activity.isAppForeground) activity.syncSamplingOwner();
            else if (isNeeded()) wake();
        }
    };

    void registerScreenReceiver() {
        android.content.IntentFilter filter =
                new android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF);
        filter.addAction(android.content.Intent.ACTION_SCREEN_ON);
        androidx.core.content.ContextCompat.registerReceiver(activity, screenReceiver, filter,
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
        screenReceiverRegistered = true;
        displayManager = activity.getSystemService(android.hardware.display.DisplayManager.class);
        if (displayManager != null) displayManager.registerDisplayListener(displayListener, activity.handler);
        screenInteractive = activityDisplayInteractive();
        syncScreenGate();
    }

    void unregisterScreenReceiver() {
        if (displayManager != null) {
            displayManager.unregisterDisplayListener(displayListener);
            displayManager = null;
        }
        if (screenReceiverRegistered) {
            activity.unregisterReceiver(screenReceiver);
            screenReceiverRegistered = false;
        }
    }

    void refreshScreenState() {
        screenInteractive = activityDisplayInteractive();
        syncScreenGate();
    }

    private void syncScreenGate() {
        activity.monitoringEngine.setScreenSuspended(ScreenSamplingState.shouldSuspend(
                screenInteractive, activity.running && !activity.isOverlaySession()));
    }

    private final Runnable sampler = new Runnable() {
        @Override
        public void run() {
            if (busy || !isNeeded()) return;
            syncScreenGate();
            OverlayMetricsStore.setAppSamplingNeeded(true);
            final int generation = OverlayMetricsStore.appSampleGeneration();
            busy = true;

            final int currentSessionId = activity.sessionId;
            final boolean recording = activity.running
                    && !activity.isOverlaySession();
            final boolean overlayActive = screenInteractive && MetricMask.overlayActive(activity);
            final ScreenSamplingState.Snapshot screen = activity.monitoringEngine.screenSampleToken();
            final MetricMask collection = recording
                    ? MetricMask.fromCollectionSettings(activity) : MetricMask.NONE;
            final MetricMask mask = screenInteractive && activity.isAppForeground && activity.selectedTab == 0
                    ? MetricMask.ALL : collection;

            try {
                activity.worker.execute(() -> {
                String detected = "ANDROID";
                Sample taken = null;
                final long sampleStartMs = android.os.SystemClock.elapsedRealtime();

                try {
                    if (OverlayMetricsStore.isCurrentGeneration(generation)
                            && activity.monitoringEngine.acceptsScreenSample(screen)) {
                        taken = activity.monitoringEngine.sample(recording, mask, overlayActive, generation);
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
                    activity.monitoringEngine.stopOwnedSampling();
                }
                final String mode = detected;
                final Sample sample = taken;

                activity.runOnUiThread(() -> {
                    busy = false;

                    if (currentSessionId != activity.sessionId || !isNeeded()
                            || !activity.monitoringEngine.acceptsScreenSample(screen)
                            || !OverlayMetricsStore.isCurrentGeneration(generation)) {
                        scheduleAt(sampleStartMs + 500L);
                        return;
                    }
                    if (screenInteractive && activity.isAppForeground && activity.selectedTab == 0) {
                        activity.setMonitoringStatus(mode, activity.running);
                    }
                    if (!activity.overlayMetricsStore.publishOwnedSample(sample, mode, generation)) {
                        scheduleAt(sampleStartMs + 500L);
                        return;
                    }
                    if (OverlayMetricsStore.acceptsDisplaySample(sample)) {
                        if (recording && activity.running && !activity.isOverlaySession()) {
                            P9Profile.Stamp recordStart = P9Profile.mark(activity.monitoringEngine.profilingEnabled());
                            Sample sessionSample = new Sample();
                            SessionDataPreferences.copyForSession(sample, collection, sessionSample, true);
                            if (lastBatterySessionId != currentSessionId) {
                                lastBatterySessionId = currentSessionId;
                                lastBatteryPercent = -1;
                                lastBatteryChangeTimeMs = -1;
                            }
                            if (sample.battery >= 0 && sample.battery <= 100) {
                                if (lastBatteryPercent < 0) {
                                    lastBatteryPercent = sample.battery;
                                    lastBatteryChangeTimeMs = sample.timeMs;
                                } else if (sample.battery != lastBatteryPercent) {
                                    if (collection.has(MetricMask.BATTERY_DRAIN)) {
                                        int drop = lastBatteryPercent - sample.battery;
                                        long elapsed = sample.timeMs - lastBatteryChangeTimeMs;
                                        if (drop > 0 && elapsed > 0) {
                                            sessionSample.secondsPerPercent =
                                                    (elapsed / 1000.0) / drop;
                                        }
                                    }
                                    lastBatteryPercent = sample.battery;
                                    lastBatteryChangeTimeMs = sample.timeMs;
                                }
                            }

                            activity.sessionAccessModes.observe(sessionSample,
                                    collection.has(MetricMask.FRAME_PACING));
                            activity.samples.add(sessionSample);
                            SessionCsvFormatter.appendSample(activity.csv, sessionSample);
                            if (recordStart != null)
                                uiProfile.record(mode + "/app/record", recordStart, P9Profile.mark(true));
                        }

                        if (screenInteractive && activity.isAppForeground && activity.selectedTab == 0) {
                            P9Profile.Stamp renderStart = P9Profile.mark(activity.monitoringEngine.profilingEnabled());
                            activity.render(sample);
                            if (renderStart != null)
                                uiProfile.record(mode + "/app/render", renderStart, P9Profile.mark(true));
                        }
                    }

                    scheduleAt(sampleStartMs + 500L);
                });
                });
            } catch (java.util.concurrent.RejectedExecutionException ignored) {
                busy = false;
            }
        }
    };

    private Sample lastMirroredSample;
    private String lastMirroredMode;

    private ForegroundRefreshCoalescer mirrorRefresh;
    private Runnable mirrorListener;

    private void renderOverlayMirror() {
        if (!shouldMirrorOverlay()) return;
        OverlayMetricsStore.SampleSnapshot snap = OverlayMetricsStore.readSampleSnapshot();
        if (snap == null) return;
        if (!snap.mode.equals(lastMirroredMode)) {
            lastMirroredMode = snap.mode;
            activity.cachedMonitoringMode = snap.mode;
            activity.setMonitoringStatus(snap.mode, true);
        }
        if (snap.sample != lastMirroredSample) {
            lastMirroredSample = snap.sample;
            activity.render(snap.sample);
        }
    }

    private void stopMonitorMirror() {
        if (mirrorListener != null) OverlayMetricsStore.removeSampleListener(mirrorListener);
        if (mirrorRefresh != null) mirrorRefresh.close();
        mirrorListener = null;
        mirrorRefresh = null;
    }

    private boolean shouldMirrorOverlay() {
        return screenInteractive && activity.isOverlaySession()
                && activity.isAppForeground
                && activity.selectedTab == 0;
    }

    private void syncMonitorMirror() {
        boolean visible = screenInteractive && activity.isAppForeground && activity.selectedTab == 0;
        OverlayMetricsStore.setMonitorVisible(visible);
        OverlayMetricsStore.setAppSamplingNeeded(isNeeded());
        stopMonitorMirror();
        lastMirroredSample = null;
        lastMirroredMode = null;
        if (shouldMirrorOverlay()) {
            mirrorRefresh = new ForegroundRefreshCoalescer(activity.handler::post,
                    activity.handler::removeCallbacks, this::renderOverlayMirror);
            mirrorListener = mirrorRefresh::request;
            // Register before initial read so a concurrent publication cannot be missed.
            OverlayMetricsStore.setSampleListener(mirrorListener);
            renderOverlayMirror();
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
        return screenInteractive && activity.isAppForeground
                && (activity.selectedTab == 0
                    || (android.os.Build.VERSION.SDK_INT >= 30
                            && WirelessAdbBackend.selectedForDisplay(activity)
                        && DeviceCapabilityCheck.activeLive(android.os.SystemClock.elapsedRealtime()) != null));
    }

    private void resetCpuBaselineAsync() {
        try {
            activity.worker.execute(() -> activity.monitoringEngine.resetCpuBaseline());
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
    }

    void onMonitorTabChanged() {
        syncScreenGate();
        syncMonitorMirror();
        activity.handler.removeCallbacks(sampler);
        if (isNeeded()) {
            wake();
        } else {
            activity.monitoringEngine.stopOwnedSampling();
            resetCpuBaselineAsync();
        }
    }

    void schedule() {
        syncScreenGate();
        if (isNeeded()) {
            activity.handler.postDelayed(sampler, 500);
        } else {
            resetCpuBaselineAsync();
        }
    }

    private void scheduleAt(long targetTimeMs) {
        syncScreenGate();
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
        syncScreenGate();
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
        stopMonitorMirror();
        OverlayMetricsStore.setMonitorVisible(false);
        OverlayMetricsStore.setAppSamplingNeeded(false);
        activity.monitoringEngine.stopOwnedSampling();
        lastMirroredSample = null;
        lastMirroredMode = null;
    }
}