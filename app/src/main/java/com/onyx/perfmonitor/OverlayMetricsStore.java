package com.onyx.perfmonitor;

import android.content.Context;

import java.util.Arrays;

/**
 * Publishes the latest sampled metrics for the floating overlay in memory.
 *
 * MainActivity and FloatingFpsService share the same process, so an in-memory
 * volatile snapshot avoids writing overlay_live.xml to flash on every tick.
 */
public final class OverlayMetricsStore {

    static final int BATTERY_LEVEL_INDEX = 14;
    static final int POWER_INDEX = 15;
    static final int RAM_GB_INDEX = 16;
    static final int CPU_TEMP_INDEX = 17, GPU_TEMP_INDEX = 18, CHARGING_STATUS_INDEX = 19;
    static final int SOC_TEMP_INDEX = 20;
    private static volatile String[] latestSnapshot = emptySnapshot();
    static final class SampleSnapshot {
        final Sample sample;
        final String mode;
        final long timestampMs;
        final int generation;

        SampleSnapshot(Sample sample, String mode, long timestampMs, int generation) {
            this.sample = sample;
            this.mode = (mode == null || mode.isEmpty()) ? "ANDROID" : mode;
            this.timestampMs = timestampMs;
            this.generation = generation;
        }
    }

    private static volatile SampleSnapshot latestSampleSnapshot;
    private static volatile int activeSampleGeneration = 0;
    private static final Object SAMPLE_LOCK = new Object();
    static final class DisplayScope {
        final int id;
        DisplayScope(int id) { this.id = id; }
    }
    private static volatile DisplayScope displayScope = new DisplayScope(-1);
    static DisplayScope displayScope() { return displayScope; }

    static void setDisplayScope(int id) {
        setDisplayScope(id, android.os.SystemClock.elapsedRealtime());
    }

    static void setDisplayScope(int id, long now) {
        synchronized (SAMPLE_LOCK) {
            if (displayScope.id == id) return;
            displayScope = new DisplayScope(id);
            latestSampleSnapshot = null;
            synchronized (SNAPSHOT_LOCK) {
                latestSnapshot = emptySnapshot();
                Arrays.fill(lastPublished, null);
            }
            OverlayProfileStore.clearForeground(now);
        }
    }

    static boolean acceptsDisplaySample(Sample sample) {
        return sample != null && (sample.displayScope == null || sample.displayScope == displayScope);
    }

    static void publishDisplayForeground(int generation, DisplayScope scope, String foreground) {
        synchronized (SAMPLE_LOCK) {
            if (scope == displayScope && isCurrentGeneration(generation))
                OverlayProfileStore.publishForeground(foreground);
        }
    }

    private static volatile boolean monitorVisible;
    private static volatile boolean appSamplingNeeded;

    private static final Object SNAPSHOT_LOCK = new Object();
    private static final String[] lastPublished = new String[16];
    private static final RoundedMetricText[] metricText = new RoundedMetricText[12];
    private static final String[] candidateValues = new String[16];
    private static final String[] batteryText = new String[101];
    private static long lastRoundedFps = Long.MIN_VALUE;
    private static String roundedFpsText;
    static {
        for (int i = 0; i < metricText.length; i++) metricText[i] = new RoundedMetricText();
        for (int i = 0; i < batteryText.length; i++) batteryText[i] = i + "%";
    }
    private static int lastThermalStatus = Integer.MIN_VALUE;
    private static int lastCpuCoolingState = Integer.MIN_VALUE;
    private static int lastCpuCoolingMaxState = Integer.MIN_VALUE;
    private static int lastGpuCoolingState = Integer.MIN_VALUE;
    private static int lastGpuCoolingMaxState = Integer.MIN_VALUE;


    public OverlayMetricsStore(Context context) {
        // Context kept for constructor compatibility; storage is in-memory.
    }

    static String chargingText(int status) {
        switch (status) {
            case android.os.BatteryManager.BATTERY_STATUS_CHARGING: return "Charging";
            case android.os.BatteryManager.BATTERY_STATUS_FULL: return "Full";
            case android.os.BatteryManager.BATTERY_STATUS_DISCHARGING: return "Discharging";
            case android.os.BatteryManager.BATTERY_STATUS_NOT_CHARGING: return "Not charging";
            default: return "--";
        }
    }

    private static String[] emptySnapshot() {
        return new String[]{
                "--",
                "--°C",
                "--.- ms",
                "--%",
                "--%",
                "--%",
                String.valueOf(ThermalStatusReader.UNAVAILABLE),
                String.valueOf(ThermalCoolingReader.UNAVAILABLE),
                String.valueOf(ThermalCoolingReader.UNAVAILABLE),
                String.valueOf(ThermalCoolingReader.UNAVAILABLE),
                String.valueOf(ThermalCoolingReader.UNAVAILABLE),
                "",
                "-- GHz",
                "-- MHz",
                "--%",
                "-- W",
                "-- GB", "--°C", "--°C", "--", "--°C"
        };
    }

    /** Returns a mutable copy of the latest published overlay values. */
    public static String[] read() {
        return latestSnapshot.clone();
    }

    /** Internal rendering only: published arrays are immutable after publication.
     * Never mutate or expose this reference to a caller that expects a mutable copy. */
    static String[] renderSnapshot() {
        return latestSnapshot;
    }
    static int nextSampleGeneration() {
        synchronized (SAMPLE_LOCK) {
            int next = ++activeSampleGeneration;
            latestSampleSnapshot = null;
            return next;
        }
    }

    /** Owner changes and publication share the same lock, so obsolete workers cannot publish. */
    static void setAppSamplingNeeded(boolean needed) {
        synchronized (SAMPLE_LOCK) {
            if (appSamplingNeeded == needed) return;
            appSamplingNeeded = needed;
            nextSampleGeneration();
        }
    }

    static boolean isAppSamplingNeeded() {
        return appSamplingNeeded;
    }

    static int appSampleGeneration() {
        synchronized (SAMPLE_LOCK) {
            return appSamplingNeeded ? activeSampleGeneration : 0;
        }
    }

    static int claimServiceSampling() {
        synchronized (SAMPLE_LOCK) {
            return appSamplingNeeded ? 0 : nextSampleGeneration();
        }
    }

    static void releaseServiceSampling(int generation) {
        synchronized (SAMPLE_LOCK) {
            if (!appSamplingNeeded && generation != 0 && generation == activeSampleGeneration) {
                nextSampleGeneration();
            }
        }
    }

    static boolean isCurrentGeneration(int generation) {
        return generation != 0 && generation == activeSampleGeneration;
    }

    static void publishOwnedForeground(int generation, String foreground) {
        synchronized (SAMPLE_LOCK) {
            if (isCurrentGeneration(generation)) OverlayProfileStore.publishForeground(foreground);
        }
    }

    boolean publishOwnedSample(Sample sample, String mode, int generation) {
        return publishOwnedSampleResolved(sample, mode, generation, false, () -> "");
    }

    boolean publishOwnedSample(Sample sample, String mode, int generation,
                               boolean overlayActive, String foreground) {
        return publishOwnedSampleResolved(sample, mode, generation, overlayActive, () -> foreground);
    }

    boolean publishOwnedSampleResolved(Sample sample, String mode, int generation,
                               boolean overlayActive, java.util.function.Supplier<String> foreground) {
        synchronized (SAMPLE_LOCK) {
            if (!isCurrentGeneration(generation) || (sample != null && !acceptsDisplaySample(sample))) return false;
            if (overlayActive) OverlayProfileStore.publishForeground(foreground.get());
            if (sample == null) return true;
            publish(sample.fps, sample.fpsSource, sample.temperatureC,
                    sample.averageFrameTimeMs, sample.cpu, sample.cpuFreqMHz,
                    sample.gpuLoadPercent, sample.gpuFreqMHz, sample.ramUsagePercent,
                    sample.thermalStatus, sample.cpuCoolingState, sample.cpuCoolingMaxState,
                    sample.gpuCoolingState, sample.gpuCoolingMaxState, sample.battery, sample.power, sample.ramUsedGb, sample.hasPower(), sample.cpuTemperatureC, sample.gpuTemperatureC, sample.batteryStatus, sample.socTemperatureC, sample.socTemperatureEstimated);
            publishSample(sample, mode, generation);
            return true;
        }
    }

    static void publishSample(Sample sample, String mode, int generation) {
        publishSample(sample, mode, generation, android.os.SystemClock.elapsedRealtime());
    }

    static void publishSample(Sample sample, String mode, int generation, long timestampMs) {
        synchronized (SAMPLE_LOCK) {
            if (generation != activeSampleGeneration || (sample != null && !acceptsDisplaySample(sample))) return;
            if (sample == null) {
                latestSampleSnapshot = null;
                return;
            }
            latestSampleSnapshot = new SampleSnapshot(sample, mode, timestampMs, generation);
        }
    }

    static SampleSnapshot readSampleSnapshot() {
        synchronized (SAMPLE_LOCK) {
            return latestSampleSnapshot;
        }
    }

    static void setMonitorVisible(boolean visible) {
        monitorVisible = visible;
    }

    static boolean isMonitorVisible() {
        return monitorVisible;
    }

    public void publish(
            double fps,
            String fpsSource,
            double temperatureC,
            double averageFrameTimeMs,
            double[] cpu,
            double gpuLoadPercent,
            double ramUsagePercent,
            int thermalStatus,
            int cpuCoolingState,
            int cpuCoolingMaxState,
            int gpuCoolingState,
            int gpuCoolingMaxState
    ) {
        publish(fps, fpsSource, temperatureC, averageFrameTimeMs,
                cpu, null, gpuLoadPercent, -1, ramUsagePercent,
                thermalStatus, cpuCoolingState, cpuCoolingMaxState,
                gpuCoolingState, gpuCoolingMaxState);
    }

    public void publish(
            double fps,
            String fpsSource,
            double temperatureC,
            double averageFrameTimeMs,
            double[] cpu,
            double[] cpuFreqMHz,
            double gpuLoadPercent,
            double gpuFreqMHz,
            double ramUsagePercent,
            int thermalStatus,
            int cpuCoolingState,
            int cpuCoolingMaxState,
            int gpuCoolingState,
            int gpuCoolingMaxState
    ) {
        publish(fps, fpsSource, temperatureC, averageFrameTimeMs, cpu, cpuFreqMHz,
                gpuLoadPercent, gpuFreqMHz, ramUsagePercent, thermalStatus, cpuCoolingState,
                cpuCoolingMaxState, gpuCoolingState, gpuCoolingMaxState, -1);
    }

    void publish(
            double fps, String fpsSource, double temperatureC, double averageFrameTimeMs,
            double[] cpu, double[] cpuFreqMHz, double gpuLoadPercent, double gpuFreqMHz,
            double ramUsagePercent, int thermalStatus, int cpuCoolingState, int cpuCoolingMaxState,
            int gpuCoolingState, int gpuCoolingMaxState, int batteryLevel
    ) {
        publish(fps, fpsSource, temperatureC, averageFrameTimeMs, cpu, cpuFreqMHz,
                gpuLoadPercent, gpuFreqMHz, ramUsagePercent, thermalStatus, cpuCoolingState,
                cpuCoolingMaxState, gpuCoolingState, gpuCoolingMaxState, batteryLevel, -1);
    }

    void publish(
            double fps, String fpsSource, double temperatureC, double averageFrameTimeMs,
            double[] cpu, double[] cpuFreqMHz, double gpuLoadPercent, double gpuFreqMHz,
            double ramUsagePercent, int thermalStatus, int cpuCoolingState, int cpuCoolingMaxState,
            int gpuCoolingState, int gpuCoolingMaxState, int batteryLevel, double powerWatts
    ) {
        publish(fps, fpsSource, temperatureC, averageFrameTimeMs, cpu, cpuFreqMHz,
                gpuLoadPercent, gpuFreqMHz, ramUsagePercent, thermalStatus, cpuCoolingState,
                cpuCoolingMaxState, gpuCoolingState, gpuCoolingMaxState, batteryLevel, powerWatts, -1);
    }

    void publish(
            double fps, String fpsSource, double temperatureC, double averageFrameTimeMs,
            double[] cpu, double[] cpuFreqMHz, double gpuLoadPercent, double gpuFreqMHz,
            double ramUsagePercent, int thermalStatus, int cpuCoolingState, int cpuCoolingMaxState,
            int gpuCoolingState, int gpuCoolingMaxState, int batteryLevel, double powerWatts, double ramUsedGb
    ) {
        publish(fps, fpsSource, temperatureC, averageFrameTimeMs, cpu, cpuFreqMHz,
                gpuLoadPercent, gpuFreqMHz, ramUsagePercent, thermalStatus, cpuCoolingState,
                cpuCoolingMaxState, gpuCoolingState, gpuCoolingMaxState, batteryLevel, powerWatts,
                ramUsedGb, Double.isFinite(powerWatts) && powerWatts != -1);
    }

    void publish(
            double fps, String fpsSource, double temperatureC, double averageFrameTimeMs,
            double[] cpu, double[] cpuFreqMHz, double gpuLoadPercent, double gpuFreqMHz,
            double ramUsagePercent, int thermalStatus, int cpuCoolingState, int cpuCoolingMaxState,
            int gpuCoolingState, int gpuCoolingMaxState, int batteryLevel, double powerWatts,
            double ramUsedGb, boolean powerValid
    ) {
        publish(fps, fpsSource, temperatureC, averageFrameTimeMs, cpu, cpuFreqMHz, gpuLoadPercent,
                gpuFreqMHz, ramUsagePercent, thermalStatus, cpuCoolingState, cpuCoolingMaxState,
                gpuCoolingState, gpuCoolingMaxState, batteryLevel, powerWatts, ramUsedGb, powerValid, -1, -1, -1, -1, false);
    }

    private void publish(double fps, String fpsSource, double temperatureC, double averageFrameTimeMs,
            double[] cpu, double[] cpuFreqMHz, double gpuLoadPercent, double gpuFreqMHz,
            double ramUsagePercent, int thermalStatus, int cpuCoolingState, int cpuCoolingMaxState,
            int gpuCoolingState, int gpuCoolingMaxState, int batteryLevel, double powerWatts,
            double ramUsedGb, boolean powerValid, double cpuTemp, double gpuTemp, int batteryStatus, double socTemp, boolean socEstimated) {
        double cpuTotal = 0;
        int cpuCount = 0;

        if (cpu != null) {
            for (double value : cpu) {
                if (value >= 0) {
                    cpuTotal += value;
                    cpuCount++;
                }
            }
        }

        double averageCpu = cpuCount > 0 ? cpuTotal / cpuCount : -1;

        double maxCpuFreq = -1;
        if (cpuFreqMHz != null) {
            for (double value : cpuFreqMHz) {
                if (Double.isFinite(value) && value > maxCpuFreq) {
                    maxCpuFreq = value;
                }
            }
        }
        synchronized (SNAPSHOT_LOCK) {
            String[] values = candidateValues;
            long roundedFps = Math.round(fps);
            if (roundedFpsText == null || lastRoundedFps != roundedFps) {
                lastRoundedFps = roundedFps;
                roundedFpsText = String.valueOf(roundedFps);
            }
            values[0] = fps < 0 ? "--" : roundedFpsText;
            values[1] = temperatureC < 0 ? "--°C" : metricText[0].get(temperatureC, 1, "°C");
            values[2] = averageFrameTimeMs < 0 ? "--.- ms" : metricText[1].get(averageFrameTimeMs, 1, " ms");
            values[3] = averageCpu < 0 ? "--%" : metricText[2].get(averageCpu, 0, "%");
            values[4] = gpuLoadPercent < 0 ? "--%" : metricText[3].get(gpuLoadPercent, 0, "%");
            values[5] = ramUsagePercent < 0 ? "--%" : metricText[4].get(ramUsagePercent, 0, "%");
            values[6] = fpsSource == null ? "" : fpsSource;
            values[7] = maxCpuFreq <= 0 ? "-- GHz" : maxCpuFreq >= 1000
                    ? metricText[5].get(maxCpuFreq / 1000, 2, " GHz") : metricText[5].get(maxCpuFreq, 0, " MHz");
            values[8] = !Double.isFinite(gpuFreqMHz) || gpuFreqMHz <= 0 ? "-- MHz" : gpuFreqMHz >= 1000
                    ? metricText[6].get(gpuFreqMHz / 1000, 2, " GHz") : metricText[6].get(gpuFreqMHz, 0, " MHz");
            values[9] = batteryLevel >= 0 && batteryLevel <= 100
                    ? batteryText[batteryLevel] : "--%";
            // Explicit validity keeps a real -1 W reading visible.
            values[10] = !powerValid || !Double.isFinite(powerWatts)
                    ? "-- W" : metricText[7].get(powerWatts, 2, " W");
            values[11] = !Double.isFinite(ramUsedGb) || ramUsedGb < 0
                    ? "-- GB" : metricText[8].get(ramUsedGb, 1, " GB");

            values[12] = Double.isFinite(cpuTemp) && cpuTemp > 0 ? metricText[9].get(cpuTemp, 1, "°C") : "--°C";
            values[13] = Double.isFinite(gpuTemp) && gpuTemp > 0 ? metricText[10].get(gpuTemp, 1, "°C") : "--°C";
            values[14] = chargingText(batteryStatus);
            values[15] = Double.isFinite(socTemp) && socTemp > 0
                    ? metricText[11].get(socTemp, 1, socEstimated ? "°C~" : "°C") : "--°C";
            if (Arrays.equals(values, lastPublished)
                    && thermalStatus == lastThermalStatus
                    && cpuCoolingState == lastCpuCoolingState
                    && cpuCoolingMaxState == lastCpuCoolingMaxState
                    && gpuCoolingState == lastGpuCoolingState
                    && gpuCoolingMaxState == lastGpuCoolingMaxState) return;

            System.arraycopy(values, 0, lastPublished, 0, values.length);
            lastThermalStatus = thermalStatus;
            lastCpuCoolingState = cpuCoolingState;
            lastCpuCoolingMaxState = cpuCoolingMaxState;
            lastGpuCoolingState = gpuCoolingState;
            lastGpuCoolingMaxState = gpuCoolingMaxState;

            latestSnapshot = new String[]{
                    values[0],
                    values[1],
                    values[2],
                    values[3],
                    values[4],
                    values[5],
                    String.valueOf(thermalStatus),
                    String.valueOf(cpuCoolingState),
                    String.valueOf(cpuCoolingMaxState),
                    String.valueOf(gpuCoolingState),
                    String.valueOf(gpuCoolingMaxState),
                    values[6],
                    values[7],
                    values[8],
                    values[9],
                    values[10],
                    values[11], values[12], values[13], values[14], values[15]
            };
        }
    }
}