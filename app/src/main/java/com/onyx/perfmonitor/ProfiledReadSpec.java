package com.onyx.perfmonitor;

import java.util.ArrayList;
import java.util.List;

/**
 * The saved profile reduced to what a reader needs, as one short line that can
 * cross the Binder or a root-helper pipe (the helper processes cannot read the
 * app's private storage). Every path is re-checked on both ends.
 *
 * <pre>
 *   CS                      read /proc/stat
 *   CF3:/sys/.../cpu3/...   cpu frequency candidate for core slot 3
 *   GF: GL: CT: GT:         gpu freq / gpu load / cpu temp / gpu temp
 *   BC: BV: BP:             battery current / voltage / percent
 *   CD:type:/sys/dir        cooling device
 * </pre>
 */
final class ProfiledReadSpec {
    static final String EMPTY = "-";

    static final class Cooling {
        final String type;
        final String dir;

        Cooling(String type, String dir) {
            this.type = type;
            this.dir = dir;
        }
    }

    static final class Spec {
        boolean cpuStat;
        boolean batteryTemperature;
        volatile NativeMetricBatch.Plan nativeBatchPlan;
        final List<List<String>> cpuFreq = new ArrayList<>();
        final java.util.Set<String> repeatedCpuFrequencyPaths = new java.util.HashSet<>();
        final List<String> gpuFreq = new ArrayList<>();
        final List<String> gpuLoad = new ArrayList<>();
        final List<String> cpuTemp = new ArrayList<>();
        final List<String> gpuTemp = new ArrayList<>();
        final List<String> socTemp = new ArrayList<>();
        final java.util.Set<String> repeatedThermalPaths = new java.util.HashSet<>();
        final List<String> batteryCurrent = new ArrayList<>();
        final List<String> batteryVoltage = new ArrayList<>();
        final List<String> batteryCapacity = new ArrayList<>();
        final List<Cooling> cooling = new ArrayList<>();

        Spec() {
            for (int i = 0; i < CpuTopology.MAX_CORES; i++) {
                cpuFreq.add(new ArrayList<String>());
            }
        }
    }

    private ProfiledReadSpec() {
    }

    /** One validated, read-only spec per service instance; no sensor values cached. */
    static final class Cache {
        private final java.util.LinkedHashMap<String, Spec> variants =
                new java.util.LinkedHashMap<>(16, 0.75f, true);

        synchronized Spec get(String raw) {
            Spec spec = variants.get(raw);
            if (spec == null) {
                spec = parse(raw);
                if (variants.size() >= 16) variants.remove(variants.keySet().iterator().next());
                variants.put(raw, spec);
            }
            return spec;
        }
    }

    static String encode(HardwarePathProfile profile) {
        // The stored path-only description still represents an empty pruned profile as "-".
        // Live demand can request the fixed battery-temperature node independently.
        return encode(profile, new MetricMask(MetricMask.ALL_BITS & ~MetricMask.BATTERY_TEMP));
    }

    /**
     * Same as {@link #encode(HardwarePathProfile)} but leaves out the nodes of
     * metrics nobody needs right now. The profile itself is untouched: a
     * disabled metric keeps its probed paths and is simply not read.
     */
    static String encode(HardwarePathProfile profile, MetricMask mask) {
        List<String> tokens = new ArrayList<>();
        if (mask.has(MetricMask.BATTERY_TEMP)) tokens.add("BT");
        if (mask.has(MetricMask.CPU_USAGE) && profile.has(HardwarePathProfile.CPU_USAGE)) {
            tokens.add("CS");
        }
        if (mask.has(MetricMask.CPU_FREQUENCY)) {
            for (HardwarePathProfile.Entry e : profile.entries(HardwarePathProfile.CPU_FREQUENCY)) {
                if (e.slot >= 0 && e.slot < CpuTopology.MAX_CORES && ProbePaths.isSafe(e.path)) {
                    tokens.add("CF" + e.slot + ":" + e.path);
                }
            }
        }
        if (mask.has(MetricMask.GPU_FREQUENCY)) {
            addAll(tokens, "GF", profile.entries(HardwarePathProfile.GPU_FREQUENCY));
        }
        if (mask.has(MetricMask.GPU_USAGE)) {
            addAll(tokens, "GL", profile.entries(HardwarePathProfile.GPU_LOAD));
        }
        if (mask.needsCpuTemp()) {
            addAll(tokens, "CT", profile.entries(HardwarePathProfile.CPU_TEMPERATURE));
        }
        if (mask.needsGpuTemp()) {
            addAll(tokens, "GT", profile.entries(HardwarePathProfile.GPU_TEMPERATURE));
        }
        if (mask.has(MetricMask.SOC_TEMP)) addAll(tokens, "ST", profile.entries(HardwarePathProfile.SOC_TEMPERATURE));
        if (mask.needsBatteryCurrent()) {
            addAll(tokens, "BC", profile.entries(HardwarePathProfile.POWER_CURRENT));
        }
        if (mask.needsBatteryVoltage()) {
            addAll(tokens, "BV", profile.entries(HardwarePathProfile.POWER_VOLTAGE));
        }
        if (mask.needsBatteryLevel()) {
            addAll(tokens, "BP", profile.entries(HardwarePathProfile.POWER_CAPACITY));
        }
        if (mask.has(MetricMask.THERMAL)) {
            for (HardwarePathProfile.Entry e : profile.entries(HardwarePathProfile.THERMAL_COOLING)) {
                if (ProbePaths.isSafe(e.path)) {
                    tokens.add("CD:" + sanitizeType(e.label) + ":" + e.path);
                }
            }
        }
        if (tokens.isEmpty()) return EMPTY;
        StringBuilder spec = new StringBuilder();
        for (String token : tokens) {
            if (spec.length() > 0) spec.append(';');
            spec.append(token);
        }
        return spec.toString();
    }

    private static void addAll(List<String> tokens, String tag,
                               List<HardwarePathProfile.Entry> entries) {
        for (HardwarePathProfile.Entry e : entries) {
            if (ProbePaths.isSafe(e.path)) tokens.add(tag + ":" + e.path);
        }
    }

    /** Cooling types keep their cpu/gpu/devfreq words but lose anything unusual. */
    static String sanitizeType(String type) {
        if (type == null || type.isEmpty()) return "unknown";
        return type.replaceAll("[^A-Za-z0-9_.-]", "_");
    }

    static Spec parse(String raw) {
        Spec spec = new Spec();
        if (raw == null) return spec;
        for (String token : raw.split(";")) {
            token = token.trim();
            if (token.equals("BT")) {
                spec.batteryTemperature = true;
                continue;
            }
            if (token.equals("CS")) {
                spec.cpuStat = true;
                continue;
            }
            int colon = token.indexOf(':');
            if (colon <= 0) continue;
            String tag = token.substring(0, colon);
            String rest = token.substring(colon + 1);

            if (tag.equals("CD")) {
                int second = rest.indexOf(':');
                if (second <= 0) continue;
                String dir = rest.substring(second + 1);
                if (ProbePaths.isSafe(dir)) {
                    spec.cooling.add(new Cooling(rest.substring(0, second), dir));
                }
                continue;
            }
            if (!ProbePaths.isSafe(rest)) continue;

            if (tag.startsWith("CF") && tag.length() > 2) {
                try {
                    int slot = Integer.parseInt(tag.substring(2));
                    if (slot >= 0 && slot < CpuTopology.MAX_CORES) spec.cpuFreq.get(slot).add(rest);
                } catch (NumberFormatException ignored) {
                    // Skip malformed token.
                }
                continue;
            }
            switch (tag) {
                case "GF": spec.gpuFreq.add(rest); break;
                case "GL": spec.gpuLoad.add(rest); break;
                case "CT": spec.cpuTemp.add(rest); break;
                case "GT": spec.gpuTemp.add(rest); break;
                case "ST": spec.socTemp.add(rest); break;
                case "BC": spec.batteryCurrent.add(rest); break;
                case "BV": spec.batteryVoltage.add(rest); break;
                case "BP": spec.batteryCapacity.add(rest); break;
                default: break;
            }
        }
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (List<String> paths : spec.cpuFreq) {
            for (String path : paths) {
                if (!seen.add(path)) spec.repeatedCpuFrequencyPaths.add(path);
            }
        }
        seen.clear();
        for (List<String> paths : java.util.Arrays.asList(spec.cpuTemp, spec.gpuTemp, spec.socTemp)) {
            for (String path : paths) {
                if (!seen.add(path)) spec.repeatedThermalPaths.add(path);
            }
        }
        return spec;
    }
}
