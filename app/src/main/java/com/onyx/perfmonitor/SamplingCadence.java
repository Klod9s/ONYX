package com.onyx.perfmonitor;

/** Monotonic read deadlines; cached unavailable values also have a deadline. */
final class SamplingCadence {
    static final long THERMAL_MS = 2000;
    static final long RAM_MS = 2000;
    static final long CAPACITY_MS = 10000;
    static final long LEGACY_BATTERY_TEMP_MS = 5000;
    static final int TEMPERATURE_BITS = MetricMask.CPU_TEMP | MetricMask.GPU_TEMP | MetricMask.SOC_TEMP;
    static final int CAPACITY_BITS = MetricMask.BATTERY_LEVEL | MetricMask.BATTERY_DRAIN;

    private SamplingCadence() {}

    static boolean due(long now, long last, long interval) {
        return last < 0 || now < last || now - last >= interval;
    }

    static MetricMask readMask(MetricMask demand, boolean throttle, long now,
                               long thermalAt, long capacityAt, long legacyTempAt) {
        if (!throttle) return demand;
        int bits = demand.bits;
        if (!due(now, thermalAt, THERMAL_MS)) bits &= ~TEMPERATURE_BITS;
        if (!due(now, capacityAt, CAPACITY_MS)) bits &= ~CAPACITY_BITS;
        if (!due(now, legacyTempAt, LEGACY_BATTERY_TEMP_MS)) bits &= ~MetricMask.BATTERY_TEMP;
        return bits == demand.bits ? demand : new MetricMask(bits);
    }
}
