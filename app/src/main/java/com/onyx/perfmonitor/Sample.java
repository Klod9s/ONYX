package com.onyx.perfmonitor;

import java.util.Arrays;

/**
 * Holds one performance-monitoring sample.
 * Package-private so the monitoring and session classes
 * in this package can access it.
 */
final class Sample {

    long timeMs;
    boolean overlayUpdateOnly; // Intermediate selected metrics never become recording rows.
    String app;
    String accessMode = ""; // Actual backend for this accepted sample.
    // Runtime-only epoch; never serialized into sessions.
    OverlayMetricsStore.DisplayScope displayScope;

    double fps = -1;
    // UI-only. Session writers and benchmark calculations use fps exclusively.
    double estimatedFps = -1;
    double currentMa;
    // Runtime acquisition validity (a signed -1 mA can be a real reading).
    boolean currentValid;
    double voltage;
    double power = -1;
    // The legacy -1 sentinel collides with a real signed power reading.
    boolean powerValid;

    boolean hasPower() {
        return Double.isFinite(power) && (power != -1 || powerValid);
    }

    double temperatureC;
    double ramUsagePercent = -1;
    double ramUsedGb = -1; // Display-only; not a new session CSV metric.
    double cpuTemperatureC = -1;
    double gpuTemperatureC = -1;
    double socTemperatureC = -1;
    boolean socTemperatureEstimated;
    int thermalStatus = ThermalStatusReader.UNAVAILABLE;
    int coolingDeviceActive = ThermalCoolingReader.UNAVAILABLE;
    int cpuCoolingState = ThermalCoolingReader.UNAVAILABLE;
    int cpuCoolingMaxState = ThermalCoolingReader.UNAVAILABLE;
    int gpuCoolingState = ThermalCoolingReader.UNAVAILABLE;
    int gpuCoolingMaxState = ThermalCoolingReader.UNAVAILABLE;

    int battery;
    double secondsPerPercent = -1;

    boolean charging;
    int batteryStatus = -1;
    boolean batteryUnplugged;

    double[] cpu = new double[CpuTopology.MAX_CORES];
    double[] cpuFreqMHz = new double[CpuTopology.MAX_CORES];

    double gpuFreqMHz = -1;
    double gpuLoadPercent = -1;

    String fpsSource = "";

    // Frame pacing (-1 means unavailable)
    double averageFrameTimeMs = -1;
    double frameTimeStdDevMs = -1;
    int stutterCount = -1; // Sampled median-based hitch count; legacy CSV column position.
    double frameRefreshPeriodMs = -1;
    final SessionData.DoubleList frameIntervalsMs = new SessionData.DoubleList();
    int droppedFrameGaps = 0;

    Sample() {
        Arrays.fill(cpuFreqMHz, -1);
    }
}