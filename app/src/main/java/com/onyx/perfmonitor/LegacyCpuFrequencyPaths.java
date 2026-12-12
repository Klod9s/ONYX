package com.onyx.perfmonitor;

/** Immutable path strings only; all frequency values are still read live. */
final class LegacyCpuFrequencyPaths {
    private static final String[] SCALING = paths("scaling_cur_freq");
    private static final String[] CPUINFO = paths("cpuinfo_cur_freq");
    private LegacyCpuFrequencyPaths() {}

    private static String[] paths(String node) {
        String[] out = new String[CpuTopology.MAX_CORES];
        for (int i = 0; i < out.length; i++) {
            out[i] = "/sys/devices/system/cpu/cpu" + i + "/cpufreq/" + node;
        }
        return out;
    }

    static String scaling(int core) { return SCALING[core]; }
    static String cpuinfo(int core) { return CPUINFO[core]; }
}
