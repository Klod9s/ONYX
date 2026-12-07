package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Arrays;

/** Shared recording preferences and per-session sample filtering. */
final class SessionDataPreferences {
    static final String PREFS = "data_collection";

    // Legacy category keys are retained as migration fallbacks.
    static final String FPS = "collect_fps";
    static final String BATTERY = "collect_battery";
    static final String CPU = "collect_cpu";
    static final String GPU = "collect_gpu";
    static final String RAM = "collect_ram";

    static final String FPS_VALUE = "collect_fps_value";
    static final String FRAME_PACING = "collect_frame_pacing";
    static final String FRAME_AVERAGE = "collect_frame_average";
    static final String FRAME_VARIATION = "collect_frame_variation";
    static final String FRAME_STUTTERS = "collect_frame_stutters";
    static final String FRAME_INTERVALS = "collect_frame_intervals";

    static final String BATTERY_LEVEL = "collect_battery_level";
    static final String BATTERY_CURRENT = "collect_battery_current";
    static final String BATTERY_VOLTAGE = "collect_battery_voltage";
    static final String BATTERY_POWER = "collect_battery_power";
    static final String BATTERY_DRAIN = "collect_battery_drain";
    static final String BATTERY_TEMP = "collect_battery_temp";

    static final String CPU_USAGE = "collect_cpu_usage";
    static final String CPU_TEMP = "collect_cpu_temp";
    static final String CPU_FREQUENCY = "collect_cpu_frequency";

    static final String GPU_USAGE = "collect_gpu_usage";
    static final String GPU_TEMP = "collect_gpu_temp";
    static final String SOC_TEMP = "collect_soc_temp";
    static final String GPU_FREQUENCY = "collect_gpu_frequency";

    static final String RAM_USAGE = "collect_ram_usage";

    private SessionDataPreferences() {}

    static SharedPreferences get(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean enabled(Context context, String key) {
        return get(context).getBoolean(key, true);
    }

    private static boolean metricEnabled(Context context, String key, String legacyCategory) {
        return metricEnabled(get(context), key, legacyCategory);
    }

    private static boolean metricEnabled(SharedPreferences prefs, String key, String legacyCategory) {
        return prefs.getBoolean(key, prefs.getBoolean(legacyCategory, true));
    }

    static boolean metricEnabledForSettings(
            Context context, String key, String legacyCategory) {
        return metricEnabled(context, key, legacyCategory);
    }

    static boolean framePacingEnabled(Context context) {
        return framePacingEnabled(get(context));
    }

    private static boolean framePacingEnabled(SharedPreferences prefs) {
        if (prefs.contains(FRAME_PACING)) {
            return prefs.getBoolean(FRAME_PACING, true);
        }
        // Migrate the previous individual controls into one combined setting.
        return metricEnabled(prefs, FRAME_AVERAGE, FPS)
                || metricEnabled(prefs, FRAME_VARIATION, FPS)
                || metricEnabled(prefs, FRAME_STUTTERS, FPS)
                || metricEnabled(prefs, FRAME_INTERVALS, FPS);
    }

    static Sample forSession(Sample source, Context context) {
        if (source == null) return null;
        Sample target = new Sample();
        copyForSession(source, context, target);
        return target;
    }

    /** Target is private to the synchronous recorder; never publish or alias the source. */
    static void copyForSession(Sample source, Context context, Sample target) {
        SharedPreferences prefs = get(context);
        boolean recordThermal = context
                .getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                .getBoolean("show_thermal_throttling", true);
        copyForSession(source, prefs, recordThermal, target);
    }

    static void copyForSession(Sample source, SharedPreferences prefs,
                               boolean recordThermal, Sample s) {
        if (source == s) throw new IllegalArgumentException("Distinct samples required");
        s.timeMs = source.timeMs;
        s.app = source.app;
        s.accessMode = source.accessMode;
        s.charging = source.charging;
        s.thermalStatus = recordThermal
                ? source.thermalStatus : ThermalStatusReader.UNAVAILABLE;
        s.coolingDeviceActive = recordThermal
                ? source.coolingDeviceActive : ThermalCoolingReader.UNAVAILABLE;

        boolean fpsEnabled = metricEnabled(prefs, FPS_VALUE, FPS);
        s.fps = fpsEnabled ? source.fps : -1;
        s.fpsSource = fpsEnabled ? source.fpsSource : "";

        boolean pacing = framePacingEnabled(prefs);
        s.averageFrameTimeMs = pacing ? source.averageFrameTimeMs : -1;
        s.frameTimeStdDevMs = pacing ? source.frameTimeStdDevMs : -1;
        s.stutterCount = pacing ? source.stutterCount : -1;
        s.frameRefreshPeriodMs = pacing ? source.frameRefreshPeriodMs : -1;
        s.droppedFrameGaps = pacing ? source.droppedFrameGaps : 0;
        s.frameIntervalsMs.clear();
        if (pacing) {
            for (int i = 0; i < source.frameIntervalsMs.size(); i++) {
                s.frameIntervalsMs.add(source.frameIntervalsMs.get(i));
            }
        }

        s.currentMa = metricEnabled(prefs, BATTERY_CURRENT, BATTERY) ? source.currentMa : -1;
        s.voltage = metricEnabled(prefs, BATTERY_VOLTAGE, BATTERY) ? source.voltage : -1;
        boolean powerEnabled = metricEnabled(prefs, BATTERY_POWER, BATTERY);
        s.power = powerEnabled ? source.power : -1;
        s.powerValid = powerEnabled && source.hasPower();
        s.temperatureC = metricEnabled(prefs, BATTERY_TEMP, BATTERY) ? source.temperatureC : -1;
        s.battery = metricEnabled(prefs, BATTERY_LEVEL, BATTERY) ? source.battery : -1;
        s.secondsPerPercent = metricEnabled(prefs, BATTERY_DRAIN, BATTERY)
                ? source.secondsPerPercent : -1;

        s.cpu = copyCoreValues(source.cpu, s.cpu, metricEnabled(prefs, CPU_USAGE, CPU));
        s.cpuFreqMHz = copyCoreValues(source.cpuFreqMHz, s.cpuFreqMHz,
                metricEnabled(prefs, CPU_FREQUENCY, CPU));
        s.cpuTemperatureC = metricEnabled(prefs, CPU_TEMP, CPU) ? source.cpuTemperatureC : -1;
        s.gpuFreqMHz = metricEnabled(prefs, GPU_FREQUENCY, GPU) ? source.gpuFreqMHz : -1;
        s.gpuLoadPercent = metricEnabled(prefs, GPU_USAGE, GPU) ? source.gpuLoadPercent : -1;
        s.gpuTemperatureC = metricEnabled(prefs, GPU_TEMP, GPU) ? source.gpuTemperatureC : -1;
        s.socTemperatureC = metricEnabled(prefs, SOC_TEMP, SOC_TEMP) ? source.socTemperatureC : -1;
        s.socTemperatureEstimated = s.socTemperatureC > 0 && source.socTemperatureEstimated;
        s.ramUsagePercent = metricEnabled(prefs, RAM_USAGE, RAM) ? source.ramUsagePercent : -1;
    }

    private static double[] copyCoreValues(double[] source, double[] target, boolean enabled) {
        int length = enabled ? source.length : CpuTopology.MAX_CORES;
        if (target.length != length) target = new double[length];
        if (enabled) System.arraycopy(source, 0, target, 0, length);
        else Arrays.fill(target, -1);
        return target;
    }
}
