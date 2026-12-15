package com.onyx.perfmonitor;

import java.util.List;

/**
 * Reads exactly the nodes a profile lists and answers in the same marker
 * format as the existing readers, so the engine's parsing, CPU baseline and
 * GPU selection stay untouched. Nothing is listed, discovered or searched.
 * Used inside the Shizuku service and the root helper process.
 */
final class ProfiledMetricsReader {

    /** File access, injectable so the logic is testable on a plain JVM. */
    interface Files {
        /** First line, trimmed; empty when missing or unreadable. */
        String firstLine(String path);

        /** Whole file; empty when missing or unreadable. */
        String whole(String path);

        /** Directory enumeration occurs only in the cached battery-temperature reader. */
        default String[] thermalZoneNames() { return new String[0]; }

        default String batteryTemperature() { return BatteryTemperature.read(this); }

        /** Optional native blocks; null preserves the existing reader. */
        default String cpuBlock(ProfiledReadSpec.Spec spec, int coreCount) { return null; }
        default String tailBlock(ProfiledReadSpec.Spec spec, int coreCount) { return null; }
    }

    private ProfiledMetricsReader() {
    }

    static String read(String rawSpec, Files files) {
        return read(ProfiledReadSpec.parse(rawSpec), files, CpuTopology.coreCount());
    }

    static String read(ProfiledReadSpec.Spec spec, Files files, int coreCount) {
        StringBuilder out = new StringBuilder(2048);

        if (spec.batteryTemperature) BatteryTemperature.append(out, files.batteryTemperature());
        out.append("__BATTERY_BLOCK__\n");
        if (!spec.batteryCurrent.isEmpty() || !spec.batteryVoltage.isEmpty()
                || !spec.batteryCapacity.isEmpty()) {
            BatteryReadPolicy.CandidateReader battery = new BatteryReadPolicy.CandidateReader(files);
            out.append(firstMatching(battery, spec.batteryCurrent, 0)).append(' ')
                    .append(firstMatching(battery, spec.batteryVoltage, 1)).append(' ')
                    .append(firstMatching(battery, spec.batteryCapacity, 2)).append('\n');
        }

        String cpuBlock = files.cpuBlock(spec, coreCount);
        if (cpuBlock != null) {
            out.append(cpuBlock);
        } else {
            out.append("__PROC_STAT__\n");
            if (spec.cpuStat) {
                String stat = files.whole("/proc/stat");
                out.append(stat);
                if (!stat.endsWith("\n")) out.append('\n');
            }

            out.append("__CPU_FREQ__\n");
            java.util.Map<String, String> repeatedReads = null;
            for (int i = 0; i < coreCount && i < spec.cpuFreq.size(); i++) {
                String value = "-1";
                for (String path : spec.cpuFreq.get(i)) {
                    String v;
                    if (spec.repeatedCpuFrequencyPaths.contains(path)) {
                        if (repeatedReads == null) repeatedReads = new java.util.HashMap<>();
                        v = repeatedReads.get(path);
                        if (v == null) {
                            v = files.firstLine(path);
                            repeatedReads.put(path, v);
                        }
                    } else v = files.firstLine(path);
                    if (positiveInteger(v)) {
                        value = v;
                        break;
                    }
                }
                out.append(value).append('\n');
            }
        }

        String gpuFreq = "-1";
        String gpuFreqPath = "none";
        for (String path : spec.gpuFreq) {
            String v = GpuFrequency.rawValue(GpuFrequency.structured(path) ? files.whole(path)
                    : files.firstLine(path), path);
            if (v.isEmpty()) continue;
            gpuFreq = v;
            gpuFreqPath = path;
            if (GpuFrequency.mhz(v, path) > 0) break;
        }
        out.append("__GPU_FREQ_BLOCK__\n").append(gpuFreq).append('\n')
                .append(gpuFreqPath).append('\n');

        String tailBlock = files.tailBlock(spec, coreCount);
        if (tailBlock != null) {
            out.append(tailBlock);
        } else {
            out.append("__GPU_LOAD_BLOCK__\n");
            for (String path : spec.gpuLoad) {
                String v = files.firstLine(path);
                if (!v.isEmpty()) out.append(v).append(' ').append(path).append('\n');
            }

            out.append("__THERMAL_BLOCK__\n");
            java.util.Map<String, String> sharedTemps = spec.repeatedThermalPaths.isEmpty()
                    ? null : new java.util.HashMap<>();
            appendTemps(out, "CPU", spec.cpuTemp, files, spec.repeatedThermalPaths, sharedTemps);
            appendTemps(out, "GPU", spec.gpuTemp, files, spec.repeatedThermalPaths, sharedTemps);
            appendTemps(out, "SOC", spec.socTemp, files, spec.repeatedThermalPaths, sharedTemps);

            out.append("__COOLING_BLOCK__\n");
            for (ProfiledReadSpec.Cooling cooling : spec.cooling) {
                String cur = files.firstLine(cooling.dir + "/cur_state");
                String max = files.firstLine(cooling.dir + "/max_state");
                if (!cur.isEmpty() && !max.isEmpty()) {
                    out.append(cooling.type).append(' ').append(cur).append(' ').append(max).append('\n');
                }
            }
        }

        out.append("__MALI_BLOCK__\nnone\n__END__\n");
        return out.toString();
    }

    static boolean integer(String value, boolean signed) {
        if (value == null || value.isEmpty()) return false;
        int start = signed && value.charAt(0) == '-' ? 1 : 0;
        if (start == value.length()) return false;
        for (int i = start; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    static boolean positiveInteger(String value) {
        if (!integer(value, false)) return false;
        for (int i = 0; i < value.length(); i++) if (value.charAt(i) != '0') return true;
        return false;
    }

    private static String firstMatching(BatteryReadPolicy.CandidateReader battery, List<String> paths, int kind) {
        String selected = "-";
        for (String path : paths) {
            selected = battery.select(selected, path, kind);
            if (BatteryReadPolicy.complete(selected, kind)) break;
        }
        return selected;
    }

    private static void appendTemps(StringBuilder out, String kind, List<String> paths, Files files,
                                    java.util.Set<String> repeated, java.util.Map<String, String> shared) {
        for (String path : paths) {
            String v;
            if (shared != null && repeated.contains(path)) {
                v = shared.get(path);
                if (v == null) {
                    v = files.firstLine(path);
                    if (v == null) v = "";
                    shared.put(path, v);
                }
            } else v = files.firstLine(path);
            if (integer(v, true)) {
                out.append(kind).append(' ').append(v).append(' ').append(path).append('\n');
            }
        }
    }
}
