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
    // SoC temperature is not displayed on the Monitor tab; request it only for other consumers.
    static final MetricMask MONITOR = new MetricMask(ALL_BITS & ~SOC_TEMP);
    static final MetricMask NONE = new MetricMask(0);

    final int bits;

    MetricMask(int bits) {
        this.bits = bits & ALL_BITS;
    }

    boolean has(int flag) {
        return (bits & flag) != 0;
    }

    MetricMask or(MetricMask other) {
        if (other == null || (bits | other.bits) == bits) return this;
        return (bits | other.bits) == other.bits ? other : new MetricMask(bits | other.bits);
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
                | CPU_TEMP | GPU_TEMP | SOC_TEMP | THERMAL | BATTERY_TEMP);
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

    /** What the "data collection" settings allow during recording. */
    static MetricMask fromCollectionSettings(Context context) {
        return fromCollectionSettings(SessionDataPreferences.get(context), thermalSettingOn(context));
    }

    /** Resolve each legacy category once; explicit per-metric choices still win. */
    static MetricMask fromCollectionSettings(SharedPreferences prefs, boolean recordThermal) {
        int b = 0;
        boolean fps = prefs.getBoolean(SessionDataPreferences.FPS, true);
        boolean battery = prefs.getBoolean(SessionDataPreferences.BATTERY, true);
        boolean cpu = prefs.getBoolean(SessionDataPreferences.CPU, true);
        boolean gpu = prefs.getBoolean(SessionDataPreferences.GPU, true);
        boolean ram = prefs.getBoolean(SessionDataPreferences.RAM, true);
        b |= flag(prefs, SessionDataPreferences.FPS_VALUE, fps, FPS);
        if (SessionDataPreferences.framePacingEnabled(prefs, fps)) b |= FRAME_PACING;
        b |= flag(prefs, SessionDataPreferences.BATTERY_LEVEL, battery, BATTERY_LEVEL);
        b |= flag(prefs, SessionDataPreferences.BATTERY_CURRENT, battery, BATTERY_CURRENT);
        b |= flag(prefs, SessionDataPreferences.BATTERY_VOLTAGE, battery, BATTERY_VOLTAGE);
        b |= flag(prefs, SessionDataPreferences.BATTERY_POWER, battery, BATTERY_POWER);
        b |= flag(prefs, SessionDataPreferences.BATTERY_DRAIN, battery, BATTERY_DRAIN);
        b |= flag(prefs, SessionDataPreferences.BATTERY_TEMP, battery, BATTERY_TEMP);
        b |= flag(prefs, SessionDataPreferences.CPU_USAGE, cpu, CPU_USAGE);
        b |= flag(prefs, SessionDataPreferences.CPU_TEMP, cpu, CPU_TEMP);
        b |= flag(prefs, SessionDataPreferences.CPU_FREQUENCY, cpu, CPU_FREQUENCY);
        b |= flag(prefs, SessionDataPreferences.GPU_USAGE, gpu, GPU_USAGE);
        b |= flag(prefs, SessionDataPreferences.GPU_TEMP, gpu, GPU_TEMP);
        b |= flag(prefs, SessionDataPreferences.GPU_FREQUENCY, gpu, GPU_FREQUENCY);
        b |= flag(prefs, SessionDataPreferences.RAM_USAGE, ram, RAM);
        b |= flag(prefs, SessionDataPreferences.SOC_TEMP, true, SOC_TEMP);
        if (recordThermal) b |= THERMAL;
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
     * foreground, Monitor tab selected) requests the Monitor mask. Recording
     * follows the collection settings; the overlay follows its own show_* toggles.
     */
    static MetricMask resolve(Context context, boolean monitorVisible,
                              boolean recording, boolean overlayActive) {
        MetricMask mask = monitorVisible ? MONITOR : NONE;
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

    private static int flag(SharedPreferences prefs, String key, boolean fallback, int bit) {
        return prefs.getBoolean(key, fallback) ? bit : 0;
    }
}
