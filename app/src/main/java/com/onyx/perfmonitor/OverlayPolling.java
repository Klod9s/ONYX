package com.onyx.perfmonitor;

/** Two deadlines on the existing serial worker. The base deadline owns recording rows. */
final class OverlayPolling {
    static final String GUIDE = "frame_budget_guide", PEAK = "frame_peak_label";
    static final String ENABLED = "custom_overlay_polling";
    static final String INTERVAL = "overlay_poll_ms", METRICS = "overlay_poll_metrics";
    static final int HARDWARE = MetricMask.CPU_USAGE | MetricMask.CPU_FREQUENCY
            | MetricMask.GPU_USAGE | MetricMask.GPU_FREQUENCY | MetricMask.RAM;
    static final int ALLOWED = HARDWARE | MetricMask.FPS;

    static int interval(int ms) {
        return ms == 250 || ms == 500 || ms == 1000 || ms == 2000 ? ms : 500;
    }

    private long baseAt, customAt;
    private int generation, period, selection, basePeriod;
    private boolean recording;
    private String target = "";
    private Object display, screen;
    private int demand;
    boolean customDue;
    volatile int delayMs = 1000;

    boolean plan(long now, int base, int owner, String pkg, Object scope, Object screenToken,
                 boolean record, int requested, int ms, int mask) {
        int bits = requested & mask & HARDWARE;
        if (owner != generation || basePeriod != base || selection != bits || ms != period
                || !pkg.equals(target) || display != scope || screen != screenToken
                || record != recording || mask != demand || bits == 0) {
            baseAt = customAt = now;
            generation = owner;
            basePeriod = base;
            selection = bits;
            period = ms;
            target = pkg;
            display = scope;
            screen = screenToken;
            recording = record;
            demand = mask;
        }
        // Rates are integer multiples or divisors of both base periods. Keep
        // slower overrides on base ticks so scheduling jitter cannot create
        // adjacent duplicate samples or advance recording deadlines.
        boolean full = now >= baseAt;
        if (full) baseAt = now + base;
        customDue = bits != 0 && (ms <= base || now >= customAt);
        if (full && customDue) customAt = now + ms;
        if (!full && ms < base) customAt = now + ms;
        if (bits != 0 && ms < base && customAt > baseAt - ms / 2)
            customAt = baseAt;
        long next = bits != 0 && ms < base ? Math.min(baseAt, customAt) : baseAt;
        delayMs = (int) Math.max(1, next - now);
        return full;
    }

    void reset() { generation = -1; }

    static void copyMetrics(Sample from, Sample to, int bits) {
        if ((bits & MetricMask.CPU_USAGE) != 0) to.cpu = from.cpu;
        if ((bits & MetricMask.CPU_FREQUENCY) != 0) to.cpuFreqMHz = from.cpuFreqMHz;
        if ((bits & MetricMask.GPU_USAGE) != 0) to.gpuLoadPercent = from.gpuLoadPercent;
        if ((bits & MetricMask.GPU_FREQUENCY) != 0) to.gpuFreqMHz = from.gpuFreqMHz;
        if ((bits & MetricMask.RAM) != 0) {
            to.ramUsagePercent = from.ramUsagePercent;
            to.ramUsedGb = from.ramUsedGb;
        }
    }
}
