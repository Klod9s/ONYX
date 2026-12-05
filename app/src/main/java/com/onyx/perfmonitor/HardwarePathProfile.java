package com.onyx.perfmonitor;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The result of one completed hardware path scan for one access mode: only the
 * telemetry nodes that passed. Immutable. "No profile" (null) means the scan
 * was never run, so the built-in discovery stays in charge; a profile whose
 * lists are empty means the scan finished and found nothing usable.
 */
final class HardwarePathProfile {
    static final int SCHEMA_VERSION = 1;

    // Metric keys, "<category>.<name>"; the category/name pair is also the JSON layout.
    static final String CPU_USAGE = "cpu.usage";
    static final String CPU_FREQUENCY = "cpu.frequency";
    static final String CPU_TEMPERATURE = "cpu.temperature";
    static final String GPU_FREQUENCY = "gpu.frequency";
    static final String GPU_LOAD = "gpu.load";
    static final String GPU_TEMPERATURE = "gpu.temperature";
    static final String POWER_CURRENT = "power.current";
    static final String POWER_VOLTAGE = "power.voltage";
    static final String POWER_CAPACITY = "power.capacity";
    static final String THERMAL_COOLING = "thermal.cooling";
    static final String SOC_TEMPERATURE = "thermal.soc_temperature";

    static final String[] ALL_METRICS = {
            CPU_USAGE, CPU_FREQUENCY, CPU_TEMPERATURE,
            GPU_FREQUENCY, GPU_LOAD, GPU_TEMPERATURE,
            POWER_CURRENT, POWER_VOLTAGE, POWER_CAPACITY,
            THERMAL_COOLING, SOC_TEMPERATURE
    };

    static final String GROUP_THERMAL = "Thermal";
    static final String GROUP_CPU = "CPU";
    static final String GROUP_GPU = "GPU";
    static final String GROUP_POWER = "Power";
    static final String[] GROUPS = {GROUP_THERMAL, GROUP_CPU, GROUP_GPU, GROUP_POWER};

    static final String STATUS_PASS = "pass";
    /** Read fine but gave a value that cannot be judged (e.g. idle zero): kept, not pruned. */
    static final String STATUS_INCONCLUSIVE = "inconclusive";

    static String groupOf(String metric) {
        switch (metric) {
            case CPU_TEMPERATURE:
            case GPU_TEMPERATURE:
            case SOC_TEMPERATURE:
            case THERMAL_COOLING:
                return GROUP_THERMAL;
            case CPU_USAGE:
            case CPU_FREQUENCY:
                return GROUP_CPU;
            case GPU_FREQUENCY:
            case GPU_LOAD:
                return GROUP_GPU;
            default:
                return GROUP_POWER;
        }
    }

    enum Support { UNKNOWN, SUPPORTED, UNSUPPORTED }

    static final class Entry {
        final String path;
        /** Zone / cooling-device type, empty when not applicable. */
        final String label;
        /** CPU core slot for cpu.frequency, otherwise -1. */
        final int slot;
        final String status;

        Entry(String path, String label, int slot, String status) {
            this.path = path;
            this.label = label == null ? "" : label;
            this.slot = slot;
            this.status = STATUS_INCONCLUSIVE.equals(status) ? STATUS_INCONCLUSIVE : STATUS_PASS;
        }

        boolean isPass() {
            return STATUS_PASS.equals(status);
        }
    }

    static final class Counts {
        final int valid;
        final int pruned;
        final int inconclusive;

        Counts(int valid, int pruned, int inconclusive) {
            this.valid = valid;
            this.pruned = pruned;
            this.inconclusive = inconclusive;
        }
    }

    final int version;
    final String mode;
    final String deviceFingerprint;
    final long scannedAt;
    final boolean scanCompleted;

    private final Map<String, List<Entry>> metrics;
    private final Map<String, Counts> summary;
    private volatile String cachedSpec;

    HardwarePathProfile(int version, String mode, String deviceFingerprint, long scannedAt,
                        boolean scanCompleted, Map<String, List<Entry>> metrics,
                        Map<String, Counts> summary) {
        this.version = version;
        this.mode = mode == null ? "" : mode;
        this.deviceFingerprint = deviceFingerprint == null ? "" : deviceFingerprint;
        this.scannedAt = scannedAt;
        this.scanCompleted = scanCompleted;

        Map<String, List<Entry>> copy = new LinkedHashMap<>();
        for (String metric : ALL_METRICS) {
            List<Entry> source = metrics == null ? null : metrics.get(metric);
            copy.put(metric, source == null
                    ? Collections.<Entry>emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(source)));
        }
        this.metrics = Collections.unmodifiableMap(copy);
        this.summary = summary == null
                ? Collections.<String, Counts>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(summary));
    }

    List<Entry> entries(String metric) {
        List<Entry> list = metrics.get(metric);
        return list == null ? Collections.<Entry>emptyList() : list;
    }

    boolean has(String metric) {
        return !entries(metric).isEmpty();
    }

    /** Counts recorded by the scan for a display group (Thermal, CPU, GPU, Power). */
    Counts summary(String group) {
        Counts counts = summary.get(group);
        return counts != null ? counts : new Counts(0, 0, 0);
    }

    Map<String, Counts> summaryMap() {
        return summary;
    }

    boolean isCurrentSchema() {
        return version == SCHEMA_VERSION;
    }

    /** Compact one-line description for the shell/Binder readers. Cached. */
    String readSpec() {
        String spec = cachedSpec;
        if (spec == null) {
            spec = ProfiledReadSpec.encode(this);
            cachedSpec = spec;
        }
        return spec;
    }
}
