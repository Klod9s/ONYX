package com.onyx.perfmonitor;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import java.util.function.Function;

/** Lazy per-acquisition fallback for cores without usable per-core cpufreq files. */
final class CpuPolicyRead {
    private final Supplier<String[]> list;
    private final Function<String, String> read;
    private final Map<String, String> snapshot = new HashMap<>();
    private String[] policies;

    CpuPolicyRead(Supplier<String[]> list, Function<String, String> read) {
        this.list = list;
        this.read = read;
    }

    private String value(String path) {
        String value = snapshot.get(path);
        if (value == null) {
            value = read.apply(path);
            if (value == null) value = "";
            snapshot.put(path, value);
        }
        return value;
    }

    String frequency(int core) {
        if (policies == null) {
            String[] found = list.get();
            policies = found == null ? new String[0] : found.clone();
            Arrays.sort(policies);
        }
        for (String policy : policies) {
            boolean covers = false;
            // Keep the original comma/whitespace format and first-policy order.
            for (String token : value(policy + "/related_cpus").trim().split("[\\s,]+")) {
                try {
                    if (Integer.parseInt(token) == core) { covers = true; break; }
                } catch (NumberFormatException ignored) { }
            }
            if (!covers) continue;
            String freq = value(policy + "/scaling_cur_freq");
            if (ProfiledMetricsReader.positiveInteger(freq)) return freq;
            freq = value(policy + "/cpuinfo_cur_freq");
            if (ProfiledMetricsReader.positiveInteger(freq)) return freq;
        }
        return "";
    }
}
