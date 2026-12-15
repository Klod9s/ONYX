package com.onyx.perfmonitor;

import java.util.List;

/**
 * Root-shell equivalent of {@link ProfiledMetricsReader}: a script that only
 * reads the saved nodes (variable assignment from read, and one cat of
 * /proc/stat) and prints the same markers. Used when the root helper is not
 * running. Paths are validated, so they are safe inside single quotes.
 */
final class ProfiledMetricsScript {

    private ProfiledMetricsScript() {
    }

    /** Cache generated commands, not sensor values. Bounded by recurring read masks. */
    static final class Cache {
        private final java.util.LinkedHashMap<String, String> variants =
                new java.util.LinkedHashMap<>(16, 0.75f, true);
        private int coreCount = -1;

        String get(String spec, int cores) {
            return get(spec, cores, "*");
        }

        String get(String spec, int cores, String batteryZonePlan) {
            if (coreCount != cores) {
                variants.clear();
                coreCount = cores;
            }
            String key = batteryZonePlan.isEmpty() ? spec : spec + "|" + batteryZonePlan;
            String script = variants.get(key);
            if (script == null) {
                script = build(ProfiledReadSpec.parse(spec), cores, batteryZonePlan);
                if (variants.size() >= 16) variants.remove(variants.keySet().iterator().next());
                variants.put(key, script);
            }
            return script;
        }

        void clear() { variants.clear(); }
    }

    static String build(HardwarePathProfile profile) {
        return build(ProfiledReadSpec.parse(profile.readSpec()), CpuTopology.coreCount());
    }

    static String build(ProfiledReadSpec.Spec spec, int coreCount) {
        return build(spec, coreCount, "*");
    }

    static String build(ProfiledReadSpec.Spec spec, int coreCount, String batteryZonePlan) {
        StringBuilder s = new StringBuilder(2048);
        s.append("rd() { R=; [ -r \"$1\" ] && { IFS= read -r R < \"$1\"; } 2>/dev/null; return 0; }; ");

        if (spec.batteryTemperature) BatteryTemperature.appendShell(s, batteryZonePlan);
        s.append("echo __BATTERY_BLOCK__; ");
        if (!spec.batteryCurrent.isEmpty() || !spec.batteryVoltage.isEmpty()
                || !spec.batteryCapacity.isEmpty()) {
            BatteryReadPolicy.appendShellFunctions(s);
            appendFirstMatching(s, "BC", spec.batteryCurrent, 0);
            appendFirstMatching(s, "BV", spec.batteryVoltage, 1);
            appendFirstMatching(s, "BP", spec.batteryCapacity, 2);
            s.append("echo \"$BC $BV $BP\"; ");
        }

        s.append("echo __PROC_STAT__; ");
        if (spec.cpuStat) s.append("cat /proc/stat 2>/dev/null; ");

        s.append("echo __CPU_FREQ__; ");
        for (int i = 0; i < coreCount && i < spec.cpuFreq.size(); i++) {
            s.append("V=-1; ");
            for (String path : spec.cpuFreq.get(i)) {
                s.append("if [ \"$V\" = -1 ]; then rd '").append(path).append("'; ")
                        .append("case \"$R\" in ''|*[!0-9]*|0*) ;; *) V=$R;; esac; fi; ");
            }
            s.append("echo \"$V\"; ");
        }

        // Keep scalar-only profiles on the original builtin-only read path.
        for (String path : spec.gpuFreq) {
            if (GpuFrequency.needsFormatReader(path)) {
                s.append(GpuFrequency.shellReader());
                break;
            }
        }
        s.append("GV=-1; GP=none; ");
        for (String path : spec.gpuFreq) {
            s.append("if [ \"$GV\" = -1 ] || [ \"$GV\" = 0 ]; then ")
                    .append(GpuFrequency.needsFormatReader(path) ? "gf_read '" : "rd '")
                    .append(path).append("'; ")
                    .append("case \"$R\" in ''|*[!0-9.]*) ;; *) GV=$R; GP='")
                    .append(path).append("';; esac; fi; ");
        }
        s.append("echo __GPU_FREQ_BLOCK__; echo \"$GV\"; echo \"$GP\"; ");

        s.append("echo __GPU_LOAD_BLOCK__; ");
        for (String path : spec.gpuLoad) {
            s.append("rd '").append(path).append("'; [ -n \"$R\" ] && echo \"$R ").append(path).append("\"; ");
        }

        s.append("echo __THERMAL_BLOCK__; ");
        appendTemps(s, "CPU", spec.cpuTemp);
        appendTemps(s, "GPU", spec.gpuTemp);
        appendTemps(s, "SOC", spec.socTemp);

        s.append("echo __COOLING_BLOCK__; ");
        for (ProfiledReadSpec.Cooling cooling : spec.cooling) {
            s.append("rd '").append(cooling.dir).append("/cur_state'; C=$R; ")
                    .append("rd '").append(cooling.dir).append("/max_state'; M=$R; ")
                    .append("[ -n \"$C\" ] && [ -n \"$M\" ] && echo \"").append(cooling.type)
                    .append(" $C $M\"; ");
        }

        s.append("echo __MALI_BLOCK__; echo none; echo __END__");
        return s.toString();
    }

    private static void appendFirstMatching(StringBuilder s, String var, List<String> paths, int kind) {
        s.append(var).append("=-; ");
        for (String path : paths) {
            s.append("if ").append(BatteryReadPolicy.shellNeeds(var, kind)).append("; then ")
                    .append(path.endsWith("/uevent") ? BatteryReadPolicy.shellRead(path, kind, true)
                            : "rd '" + path + "'; ")
                    .append(BatteryReadPolicy.shellSelect(var, kind)).append("fi; ");
        }
    }

    private static void appendTemps(StringBuilder s, String kind, List<String> paths) {
        for (String path : paths) {
            s.append("rd '").append(path).append("'; case \"$R\" in ''|*[!0-9-]*) ;; *) echo \"")
                    .append(kind).append(" $R\" '").append(path).append("';; esac; ");
        }
    }
}
