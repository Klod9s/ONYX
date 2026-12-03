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
    }

    private ProfiledMetricsReader() {
    }

    static String read(String rawSpec, Files files) {
        return read(ProfiledReadSpec.parse(rawSpec), files, CpuTopology.coreCount());
    }

    static String read(ProfiledReadSpec.Spec spec, Files files, int coreCount) {
        StringBuilder out = new StringBuilder(2048);

        out.append("__BATTERY_BLOCK__\n");
        if (!spec.batteryCurrent.isEmpty() || !spec.batteryVoltage.isEmpty()
                || !spec.batteryCapacity.isEmpty()) {
            out.append(firstMatching(files, spec.batteryCurrent, "-?[0-9]+")).append(' ')
                    .append(firstMatching(files, spec.batteryVoltage, "[0-9]+")).append(' ')
                    .append(firstMatching(files, spec.batteryCapacity, "[0-9]+")).append('\n');
        }

        out.append("__PROC_STAT__\n");
        if (spec.cpuStat) {
            String stat = files.whole("/proc/stat");
            out.append(stat);
            if (!stat.endsWith("\n")) out.append('\n');
        }

        out.append("__CPU_FREQ__\n");
        for (int i = 0; i < coreCount && i < spec.cpuFreq.size(); i++) {
            String value = "-1";
            for (String path : spec.cpuFreq.get(i)) {
                String v = files.firstLine(path);
                if (v.matches("[0-9]+") && !v.matches("0+")) {
                    value = v;
                    break;
                }
            }
            out.append(value).append('\n');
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

        out.append("__GPU_LOAD_BLOCK__\n");
        for (String path : spec.gpuLoad) {
            String v = files.firstLine(path);
            if (!v.isEmpty()) out.append(v).append(' ').append(path).append('\n');
        }

        out.append("__THERMAL_BLOCK__\n");
        appendTemps(out, "CPU", spec.cpuTemp, files);
        appendTemps(out, "GPU", spec.gpuTemp, files);

        out.append("__COOLING_BLOCK__\n");
        for (ProfiledReadSpec.Cooling cooling : spec.cooling) {
            String cur = files.firstLine(cooling.dir + "/cur_state");
            String max = files.firstLine(cooling.dir + "/max_state");
            if (!cur.isEmpty() && !max.isEmpty()) {
                out.append(cooling.type).append(' ').append(cur).append(' ').append(max).append('\n');
            }
        }

        out.append("__MALI_BLOCK__\nnone\n__END__\n");
        return out.toString();
    }

    private static String firstMatching(Files files, List<String> paths, String regex) {
        for (String path : paths) {
            String v = files.firstLine(path);
            if (v.matches(regex)) return v;
        }
        return "-";
    }

    private static void appendTemps(StringBuilder out, String kind, List<String> paths, Files files) {
        for (String path : paths) {
            String v = files.firstLine(path);
            if (v.matches("-?[0-9]+")) {
                out.append(kind).append(' ').append(v).append(' ').append(path).append('\n');
            }
        }
    }
}
