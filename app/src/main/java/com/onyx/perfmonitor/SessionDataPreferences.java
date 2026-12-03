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
        SharedPreferences prefs = get(context);
        Sample s = new Sample();
        s.timeMs = source.timeMs;
        s.app = source.app;
        s.charging = source.charging;
        // Thermal status is only saved while "Show thermal throttling" is on.
        boolean recordThermal = context
                .getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                .getBoolean("show_thermal_throttling", true);
        s.thermalStatus = recordThermal
                ? source.thermalStatus : ThermalStatusReader.UNAVAILABLE;
        s.coolingDeviceActive = recordThermal
                ? source.coolingDeviceActive : ThermalCoolingReader.UNAVAILABLE;
        s.currentMa = -1;
        s.voltage = -1;
        s.power = -1;
        s.temperatureC = -1;
        s.battery = -1;

        if (metricEnabled(prefs, FPS_VALUE, FPS)) {
            s.fps = source.fps;
            s.fpsSource = source.fpsSource;
        }

        if (framePacingEnabled(prefs)) {
            s.averageFrameTimeMs = source.averageFrameTimeMs;
            s.frameTimeStdDevMs = source.frameTimeStdDevMs;
            s.stutterCount = source.stutterCount;
            s.frameRefreshPeriodMs = source.frameRefreshPeriodMs;
            s.frameIntervalsMs.addAll(source.frameIntervalsMs);
            s.droppedFrameGaps = source.droppedFrameGaps;
        }

        if (metricEnabled(prefs, BATTERY_CURRENT, BATTERY)) {
            s.currentMa = source.currentMa;
        }
        if (metricEnabled(prefs, BATTERY_VOLTAGE, BATTERY)) {
            s.voltage = source.voltage;
        }
        if (metricEnabled(prefs, BATTERY_POWER, BATTERY)) {
            s.power = source.power;
        }
        if (metricEnabled(prefs, BATTERY_TEMP, BATTERY)) {
            s.temperatureC = source.temperatureC;
        }
        if (metricEnabled(prefs, BATTERY_LEVEL, BATTERY)) {
            s.battery = source.battery;
        } else {
            s.battery = -1;
        }
        if (metricEnabled(prefs, BATTERY_DRAIN, BATTERY)) {
            s.secondsPerPercent = source.secondsPerPercent;
        }

        if (metricEnabled(prefs, CPU_USAGE, CPU)) {
            if (s.cpu.length == source.cpu.length)
                System.arraycopy(source.cpu, 0, s.cpu, 0, source.cpu.length);
            else s.cpu = Arrays.copyOf(source.cpu, source.cpu.length);
        } else {
            Arrays.fill(s.cpu, -1);
        }
        if (metricEnabled(prefs, CPU_FREQUENCY, CPU)) {
            if (s.cpuFreqMHz.length == source.cpuFreqMHz.length)
                System.arraycopy(source.cpuFreqMHz, 0, s.cpuFreqMHz, 0, source.cpuFreqMHz.length);
            else s.cpuFreqMHz = Arrays.copyOf(source.cpuFreqMHz, source.cpuFreqMHz.length);
        } else {
            Arrays.fill(s.cpuFreqMHz, -1);
        }
        if (metricEnabled(prefs, CPU_TEMP, CPU)) {
            s.cpuTemperatureC = source.cpuTemperatureC;
        }

        if (metricEnabled(prefs, GPU_FREQUENCY, GPU)) {
            s.gpuFreqMHz = source.gpuFreqMHz;
        }
        if (metricEnabled(prefs, GPU_USAGE, GPU)) {
            s.gpuLoadPercent = source.gpuLoadPercent;
        }
        if (metricEnabled(prefs, GPU_TEMP, GPU)) {
            s.gpuTemperatureC = source.gpuTemperatureC;
        }

        if (metricEnabled(prefs, RAM_USAGE, RAM)) {
            s.ramUsagePercent = source.ramUsagePercent;
        }
        return s;
    }
}
