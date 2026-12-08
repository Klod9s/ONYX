package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * The set of metrics that something (Monitor page, floating overlay, active
 * recording) actually needs right now. The engine reads only these.
 *
 * The hardware path profile is never edited by this: probing still only removes
 * unusable paths. The mask is applied at read time, so turning a metric back
 * on needs no re-scan.
 */
final class MetricMask {
    static final int FPS = 1;
    static final int FRAME_PACING = 1 << 1;   // frame-time graph, intervals, stutters
    static final int BATTERY_LEVEL = 1 << 2;
    static final int BATTERY_CURRENT = 1 << 3;
    static final int BATTERY_VOLTAGE = 1 << 4;
    static final int BATTERY_POWER = 1 << 5;  // needs current + voltage
    static final int BATTERY_DRAIN = 1 << 6;  // needs level
    static final int BATTERY_TEMP = 1 << 7;
    static final int CPU_USAGE = 1 << 8;
    static final int CPU_TEMP = 1 << 9;
    static final int CPU_FREQUENCY = 1 << 10;
    static final int GPU_USAGE = 1 << 11;
    static final int GPU_TEMP = 1 << 12;
    static final int GPU_FREQUENCY = 1 << 13;
    static final int RAM = 1 << 14;
    static final int THERMAL = 1 << 15;       // thermal status + cooling devices

    // Overlay graph/text needs the average only, not live hitch/variance work.
    static final int FRAME_TIME_AVERAGE = 1 << 16;
    static final int SOC_TEMP = 1 << 17;
    static final int ALL_BITS = (1 << 18) - 1;

    static final MetricMask ALL = new MetricMask(ALL_BITS);
    static final MetricMask NONE = new MetricMask(0);

    final int bits;

    MetricMask(int bits) {
        this.bits = bits & ALL_BITS;
    }

    boolean has(int flag) {
        return (bits & flag) != 0;
    }

    MetricMask or(MetricMask other) {
        return other == null ? this : new MetricMask(bits | other.bits);
    }

    // ---- derived needs (what a source has to read to serve the flags) ----

    boolean needsFrameData() {
        return has(FPS | FRAME_PACING | FRAME_TIME_AVERAGE);
    }

    boolean needsBatteryCurrent() {
        return has(BATTERY_CURRENT | BATTERY_POWER);
    }

    boolean needsBatteryVoltage() {
        return has(BATTERY_VOLTAGE | BATTERY_POWER);
    }

    boolean needsBatteryLevel() {
        return has(BATTERY_LEVEL | BATTERY_DRAIN);
    }

    boolean needsBatterySysfs() {
        return needsBatteryCurrent() || needsBatteryVoltage() || needsBatteryLevel();
    }

    boolean needsCpuUsage() {
        return has(CPU_USAGE);
    }

    boolean needsCpuFrequency() {
        return has(CPU_FREQUENCY);
    }

    boolean needsGpuFrequency() {
        return has(GPU_FREQUENCY);
    }

    boolean needsGpuUsage() {
        return has(GPU_USAGE);
    }

    boolean needsGpuSysfs() {
        return has(GPU_FREQUENCY | GPU_USAGE);
    }

    boolean needsCpuTemp() {
        return has(CPU_TEMP | SOC_TEMP);
    }

    boolean needsGpuTemp() {
        return has(GPU_TEMP | SOC_TEMP);
    }

    boolean needsThermalSysfs() {
        return has(CPU_TEMP | GPU_TEMP | SOC_TEMP);
    }

    boolean needsCoolingSysfs() {
        return has(THERMAL);
    }

    /** Only for the privileged reader, not the displayed/recorded metric mask. */
    MetricMask forCoolingRead(boolean cached, long readAt, long now, long ttl) {
        if (has(THERMAL) && cached && now >= readAt && now - readAt < ttl)
            return new MetricMask(bits & ~THERMAL);
        return this;
    }

    /** True when any sysfs or /proc/stat section read by Shizuku / root helper is needed. */
    boolean needsSysfsMetrics() {
        return needsBatterySysfs()
                || has(CPU_USAGE | CPU_FREQUENCY | GPU_FREQUENCY | GPU_USAGE
                | CPU_TEMP | GPU_TEMP | SOC_TEMP | THERMAL);
    }

    /** True when the legacy root shell script (which also reads battery/temp) is needed. */
    boolean needsRootShellMetrics() {
        return needsSysfsMetrics() || has(BATTERY_TEMP);
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof MetricMask && ((MetricMask) o).bits == bits;
    }

    @Override
    public int hashCode() {
        return bits;
    }

    // ---- building from settings ----

    /** What the "data collection" settings allow. Used for the Monitor page and recording. */
    static MetricMask fromCollectionSettings(Context context) {
        SharedPreferences prefs = SessionDataPreferences.get(context);
        int b = 0;
        if (SessionDataPreferences.metricEnabled(prefs,
                SessionDataPreferences.FPS_VALUE, SessionDataPreferences.FPS)) b |= FPS;
        if (SessionDataPreferences.framePacingEnabled(prefs)) b |= FRAME_PACING;
        b |= flag(prefs, SessionDataPreferences.BATTERY_LEVEL,
                SessionDataPreferences.BATTERY, BATTERY_LEVEL);
        b |= flag(prefs, SessionDataPreferences.BATTERY_CURRENT,
                SessionDataPreferences.BATTERY, BATTERY_CURRENT);
        b |= flag(prefs, SessionDataPreferences.BATTERY_VOLTAGE,
                SessionDataPreferences.BATTERY, BATTERY_VOLTAGE);
        b |= flag(prefs, SessionDataPreferences.BATTERY_POWER,
                SessionDataPreferences.BATTERY, BATTERY_POWER);
        b |= flag(prefs, SessionDataPreferences.BATTERY_DRAIN,
                SessionDataPreferences.BATTERY, BATTERY_DRAIN);
        b |= flag(prefs, SessionDataPreferences.BATTERY_TEMP,
                SessionDataPreferences.BATTERY, BATTERY_TEMP);
        b |= flag(prefs, SessionDataPreferences.CPU_USAGE,
                SessionDataPreferences.CPU, CPU_USAGE);
        b |= flag(prefs, SessionDataPreferences.CPU_TEMP,
                SessionDataPreferences.CPU, CPU_TEMP);
        b |= flag(prefs, SessionDataPreferences.CPU_FREQUENCY,
                SessionDataPreferences.CPU, CPU_FREQUENCY);
        b |= flag(prefs, SessionDataPreferences.GPU_USAGE,
                SessionDataPreferences.GPU, GPU_USAGE);
        b |= flag(prefs, SessionDataPreferences.GPU_TEMP,
                SessionDataPreferences.GPU, GPU_TEMP);
        b |= flag(prefs, SessionDataPreferences.GPU_FREQUENCY,
                SessionDataPreferences.GPU, GPU_FREQUENCY);
        b |= flag(prefs, SessionDataPreferences.RAM_USAGE,
                SessionDataPreferences.RAM, RAM);
        b |= flag(prefs, SessionDataPreferences.SOC_TEMP, SessionDataPreferences.SOC_TEMP, SOC_TEMP);
        if (thermalSettingOn(context)) b |= THERMAL;
        return new MetricMask(b);
    }

    /** What the floating overlay currently draws. */
    static MetricMask fromOverlaySettings(Context context) {
        return fromOverlaySettings(OverlayProfileStore.global(context));
    }

    static MetricMask fromOverlaySettings(OverlayProfileStore.Config p) {
        if (p.hidden) return NONE;
        CustomOverlayLayout custom = p.customLayout();
        if (custom != null) return forOverlayLayout(custom.maskBits());
        int b = 0;
        if (p.getBoolean("show_fps", true)) b |= FPS;
        if (p.getBoolean("show_frame_time_graph", true)) b |= FRAME_TIME_AVERAGE;
        // Battery temp and the thermal-status flame that sits beside it.
        if (p.getBoolean("show_temperature", true)) b |= BATTERY_TEMP | THERMAL;
        if (p.getBoolean("show_cpu", true)) b |= CPU_USAGE;
        if (p.getBoolean("show_cpu_freq", true)) b |= CPU_FREQUENCY;
        if (p.getBoolean("show_gpu", true)) b |= GPU_USAGE;
        if (p.getBoolean("show_gpu_freq", true)) b |= GPU_FREQUENCY;
        if (p.getBoolean("show_ram", true)) b |= RAM;
        return new MetricMask(b);
    }

    static MetricMask forOverlayLayout(int layoutBits) {
        if ((layoutBits & FRAME_PACING) != 0)
            layoutBits = (layoutBits & ~FRAME_PACING) | FRAME_TIME_AVERAGE;
        return new MetricMask(layoutBits);
    }

    /**
     * Union of every consumer that is active. The live Monitor page (app in the
     * foreground, Monitor tab selected) always reads everything. Recording
     * follows the collection settings; the overlay follows its own show_* toggles.
     */
    static MetricMask resolve(Context context, boolean monitorVisible,
                              boolean recording, boolean overlayActive) {
        if (monitorVisible) return ALL;
        MetricMask mask = NONE;
        if (recording) mask = mask.or(fromCollectionSettings(context));
        if (overlayActive) mask = mask.or(fromOverlaySettings(context));
        return mask;
    }

    static boolean overlayActive(Context context) {
        return context.getSharedPreferences("overlay_settings", Context.MODE_PRIVATE)
                .getBoolean("overlay_enabled", false);
    }

    private static boolean thermalSettingOn(Context context) {
        return context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                .getBoolean("show_thermal_throttling", true);
    }

    private static int flag(SharedPreferences prefs, String key, String legacy, int bit) {
        return SessionDataPreferences.metricEnabled(prefs, key, legacy) ? bit : 0;
    }
}
