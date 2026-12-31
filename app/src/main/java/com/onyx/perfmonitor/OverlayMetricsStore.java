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
    static final int CORE_USAGE_INDEX = 21, CORE_FREQ_INDEX = CORE_USAGE_INDEX + CpuTopology.MAX_CORES;
    private static final int CORE_COUNT = CpuTopology.MAX_CORES;
    static final int BATTERY_CURRENT_INDEX = CORE_FREQ_INDEX + CORE_COUNT;
    private static final int CURRENT_CANDIDATE = 16 + 2 * CORE_COUNT;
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

    // Installed only by a visible custom overlay, shared across sampling ownership handoffs.
    static volatile SurfaceResolutionSession surfaceSession;
    // A recording already owns the task listener. Forward its verified task
    // events while hidden instead of acquiring a second sampling lease.
    interface TaskObserver { void task(int owner, DisplayScope scope, String pkg); }
    static volatile TaskObserver recordingObserver;

    static void recordingTask(int owner, DisplayScope scope, String pkg) {
        TaskObserver observer = recordingObserver;
        if (observer != null && isCurrentGeneration(owner) && scope == displayScope)
            observer.task(owner, scope, pkg);
    }

    static volatile FramePeakStream graph;

    static void publishPeak(int owner, DisplayScope scope, String pkg, FpsDetector.Result result) {
        FramePeakStream stream = result.graph;
        if (stream == null || result.peakMs == 0) return;
        synchronized (SAMPLE_LOCK) {
            if (!isCurrentGeneration(owner) || scope != displayScope || stream != graph) return;
            stream.offer(pkg, result.peakMs);
            notifySampleListener(overlaySampleListener);
        }
    }
    private static volatile SampleSnapshot latestSampleSnapshot;
    private static volatile int activeSampleGeneration = 0;
    private static final Object SAMPLE_LOCK = new Object();
    // Independent Monitor and overlay subscriptions. Callbacks only enqueue UI work.
    private static Runnable sampleListener;
    private static Runnable overlaySampleListener;

    static void setOverlaySampleListener(Runnable listener) {
        synchronized (SAMPLE_LOCK) { overlaySampleListener = listener; }
    }

    static void removeOverlaySampleListener(Runnable expected) {
        synchronized (SAMPLE_LOCK) {
            if (overlaySampleListener == expected) overlaySampleListener = null;
        }
    }

    private static void notifySampleListener(Runnable listener) {
        if (listener != null) {
            try { listener.run(); }
            catch (RuntimeException ignored) { /* UI listener cannot break sampling */ }
        }
    }

    static void setSampleListener(Runnable listener) {
        synchronized (SAMPLE_LOCK) { sampleListener = listener; }
    }

    static void removeSampleListener(Runnable expected) {
        synchronized (SAMPLE_LOCK) {
            if (sampleListener == expected) sampleListener = null;
        }
    }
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
            notifySampleListener(overlaySampleListener);
            HardwareProfileEvents.ACCESS.fire();
            HardwareProfileEvents.SAMPLE.fire();
            DeviceCapabilityCheck.onDisplayScopeChanged(id);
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
    private static final String[] lastPublished = new String[CURRENT_CANDIDATE + 1];
    private static final RoundedMetricText[] metricText = new RoundedMetricText[13];
    private static final String[] candidateValues = new String[CURRENT_CANDIDATE + 1];
    private static final String[] coreFreqText = new String[CORE_COUNT];
    private static final long[] coreFreqRounded = new long[CORE_COUNT];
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
        String[] base = new String[]{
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
        String[] result = Arrays.copyOf(base, BATTERY_CURRENT_INDEX + 1);
        Arrays.fill(result, CORE_USAGE_INDEX, CORE_FREQ_INDEX, "--%");
        Arrays.fill(result, CORE_FREQ_INDEX, BATTERY_CURRENT_INDEX, "-- MHz");
        result[BATTERY_CURRENT_INDEX] = "-- mA";
        return result;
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
            boolean hadWadb = latestSampleSnapshot != null && "WADB".equals(latestSampleSnapshot.mode);
            latestSampleSnapshot = null;
            if (hadWadb) HardwareProfileEvents.SAMPLE.fire();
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
        return publishOwnedSampleResolved(sample, mode, generation, overlayActive, foreground,
                android.os.SystemClock::elapsedRealtime);
    }

    // Injectable monotonic clock keeps the real publication path JVM-testable.
    boolean publishOwnedSampleResolved(Sample sample, String mode, int generation,
                               boolean overlayActive, java.util.function.Supplier<String> foreground,
                               java.util.function.LongSupplier clock) {
        synchronized (SAMPLE_LOCK) {
            if (!isCurrentGeneration(generation) || (sample != null && !acceptsDisplaySample(sample))) return false;
            if (overlayActive) OverlayProfileStore.publishForeground(foreground.get());
            if (sample == null) return true;
            String[] before = latestSnapshot;
            SampleSnapshot previous = latestSampleSnapshot;
            boolean estimated = sample.estimatedFps > 0;
            publish(estimated ? sample.estimatedFps : sample.fps,
                    estimated ? GfxInfoFallback.SOURCE : sample.fpsSource, sample.temperatureC,
                    sample.averageFrameTimeMs, sample.cpu, sample.cpuFreqMHz,
                    sample.gpuLoadPercent, sample.gpuFreqMHz, sample.ramUsagePercent,
                    sample.thermalStatus, sample.cpuCoolingState, sample.cpuCoolingMaxState,
                    sample.gpuCoolingState, sample.gpuCoolingMaxState, sample.battery, sample.power, sample.ramUsedGb, sample.hasPower(), sample.cpuTemperatureC, sample.gpuTemperatureC, sample.batteryStatus, sample.socTemperatureC, sample.socTemperatureEstimated, sample.currentMa, sample.currentValid);
            boolean overlayChanged = before != latestSnapshot || previous == null
                    || !previous.mode.equals(mode == null || mode.isEmpty() ? "ANDROID" : mode);
            publishSample(sample, mode, generation, clock.getAsLong(), overlayChanged);
            return true;
        }
    }

    static void publishSample(Sample sample, String mode, int generation) {
        publishSample(sample, mode, generation, android.os.SystemClock.elapsedRealtime());
    }

    static void publishSample(Sample sample, String mode, int generation, long timestampMs) {
        publishSample(sample, mode, generation, timestampMs, true);
    }

    private static void publishSample(Sample sample, String mode, int generation, long timestampMs,
                                      boolean overlayChanged) {
        synchronized (SAMPLE_LOCK) {
            if (generation != activeSampleGeneration || (sample != null && !acceptsDisplaySample(sample))) return;
            SampleSnapshot previous = latestSampleSnapshot;
            if (sample == null) {
                latestSampleSnapshot = null;
                if (previous != null && "WADB".equals(previous.mode)) HardwareProfileEvents.SAMPLE.fire();
                return;
            }
            latestSampleSnapshot = new SampleSnapshot(sample, mode, timestampMs, generation);
            if (HardwareProfileEvents.wadbEvidenceChanged(previous, latestSampleSnapshot, timestampMs))
                HardwareProfileEvents.SAMPLE.fire();
            notifySampleListener(sampleListener);
            if (overlayChanged) notifySampleListener(overlaySampleListener);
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
                gpuCoolingState, gpuCoolingMaxState, batteryLevel, powerWatts, ramUsedGb, powerValid, -1, -1, -1, -1, false, Double.NaN, false);
    }

    void publish(double fps, String fpsSource, double temperatureC, double averageFrameTimeMs,
            double[] cpu, double[] cpuFreqMHz, double gpuLoadPercent, double gpuFreqMHz,
            double ramUsagePercent, int thermalStatus, int cpuCoolingState, int cpuCoolingMaxState,
            int gpuCoolingState, int gpuCoolingMaxState, int batteryLevel, double powerWatts,
            double ramUsedGb, boolean powerValid, double cpuTemp, double gpuTemp, int batteryStatus, double socTemp, boolean socEstimated, double currentMa, boolean currentValid) {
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
            // Reuse existing samples. Percentage strings are shared and frequency
            // strings change only when the rounded MHz value changes.
            for (int i = 0; i < CORE_COUNT; i++) {
                double usage = cpu != null && i < cpu.length ? cpu[i] : -1;
                double freq = cpuFreqMHz != null && i < cpuFreqMHz.length ? cpuFreqMHz[i] : -1;
                values[16 + i] = Double.isFinite(usage) && usage >= 0 && usage <= 100
                        ? batteryText[(int) Math.round(usage)] : "--%";
                if (!Double.isFinite(freq) || freq <= 0) values[16 + CORE_COUNT + i] = "-- MHz";
                else {
                    long rounded = Math.round(freq);
                    if (coreFreqText[i] == null || coreFreqRounded[i] != rounded) {
                        coreFreqRounded[i] = rounded;
                        coreFreqText[i] = rounded + " MHz";
                    }
                    values[16 + CORE_COUNT + i] = coreFreqText[i];
                }
            }
            values[CURRENT_CANDIDATE] = currentValid && Double.isFinite(currentMa)
                    ? metricText[12].get(currentMa, 0, " mA") : "-- mA";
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

            String[] next = new String[BATTERY_CURRENT_INDEX + 1];
            System.arraycopy(values, 0, next, 0, 6);
            next[6] = String.valueOf(thermalStatus);
            next[7] = String.valueOf(cpuCoolingState);
            next[8] = String.valueOf(cpuCoolingMaxState);
            next[9] = String.valueOf(gpuCoolingState);
            next[10] = String.valueOf(gpuCoolingMaxState);
            System.arraycopy(values, 6, next, 11, 10);
            System.arraycopy(values, 16, next, CORE_USAGE_INDEX, 2 * CORE_COUNT);
            next[BATTERY_CURRENT_INDEX] = values[CURRENT_CANDIDATE];
            latestSnapshot = next;
        }
    }
}