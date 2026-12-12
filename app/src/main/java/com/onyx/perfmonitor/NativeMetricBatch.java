package com.onyx.perfmonitor;

import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/** Immutable, mask-filtered read plans; never cache live readings across samples. */
final class NativeMetricBatch {
    private static final int MAX_PLAN = 64 * 1024;
    private static final AtomicBoolean CPU_USED = new AtomicBoolean();
    private static final AtomicBoolean TAIL_USED = new AtomicBoolean();
    private static volatile boolean disabled;

    private NativeMetricBatch() {}

    static final class Plan {
        final int cores;
        final String cpu, tail;
        Plan(int cores, String cpu, String tail) {
            this.cores = cores;
            this.cpu = cpu;
            this.tail = tail;
        }
    }

    static Plan plan(ProfiledReadSpec.Spec spec, int coreCount) {
        Plan plan = spec.nativeBatchPlan;
        if (plan != null && plan.cores == coreCount) return plan;
        synchronized (spec) {
            plan = spec.nativeBatchPlan;
            if (plan != null && plan.cores == coreCount) return plan;
            StringBuilder cpu = new StringBuilder();
            if (spec.cpuStat) cpu.append("S\n");
            boolean cpuWork = spec.cpuStat;
            for (int i = 0; i < coreCount && i < spec.cpuFreq.size(); i++) {
                List<String> paths = spec.cpuFreq.get(i);
                cpu.append('F');
                for (String path : paths) {
                    cpuWork = true;
                    cpu.append('\t');
                    appendPath(cpu, path, spec.repeatedCpuFrequencyPaths);
                }
                cpu.append('\n');
            }
            StringBuilder tail = new StringBuilder();
            for (String path : spec.gpuLoad) tail.append("G\t").append(path).append('\n');
            appendTemps(tail, "CPU", spec.cpuTemp, spec.repeatedThermalPaths);
            appendTemps(tail, "GPU", spec.gpuTemp, spec.repeatedThermalPaths);
            appendTemps(tail, "SOC", spec.socTemp, spec.repeatedThermalPaths);
            boolean tailSafe = true;
            for (ProfiledReadSpec.Cooling c : spec.cooling) {
                if (c.type == null || !c.type.matches("[A-Za-z0-9_.-]{1,256}")) {
                    tailSafe = false;
                    break;
                }
                tail.append("D\t").append(c.type).append('\t').append(c.dir).append('\n');
            }
            plan = new Plan(coreCount, cpuWork && cpu.length() <= MAX_PLAN ? cpu.toString() : null,
                    tailSafe && tail.length() > 0 && tail.length() <= MAX_PLAN ? tail.toString() : null);
            spec.nativeBatchPlan = plan;
            return plan;
        }
    }

    private static void appendPath(StringBuilder out, String path, Set<String> repeated) {
        if (repeated.contains(path)) out.append('*');
        out.append(path);
    }

    private static void appendTemps(StringBuilder out, String kind, List<String> paths, Set<String> repeated) {
        for (String path : paths) {
            out.append("T\t").append(kind).append('\t');
            appendPath(out, path, repeated);
            out.append('\n');
        }
    }

    static String readCpu(ProfiledReadSpec.Spec spec, int cores) {
        if (disabled || !OnyxNative.isAvailable()) return null;
        return read(plan(spec, cores).cpu, true);
    }

    static String readTail(ProfiledReadSpec.Spec spec, int cores) {
        if (disabled || !OnyxNative.isAvailable()) return null;
        return read(plan(spec, cores).tail, false);
    }

    private static String read(String plan, boolean cpu) {
        if (plan == null) return null;
        try {
            String block = OnyxNative.readMetricBlock(plan, cpu);
            if (block == null) return null; // unsupported plan; Java path remains authoritative
            if (cpu ? !block.startsWith("__PROC_STAT__\n") || !block.contains("\n__CPU_FREQ__\n")
                    : !block.startsWith("__GPU_LOAD_BLOCK__\n") || !block.contains("\n__THERMAL_BLOCK__\n")
                        || !block.contains("\n__COOLING_BLOCK__\n")) return null;
            if ((cpu ? CPU_USED : TAIL_USED).compareAndSet(false, true))
                android.util.Log.i("OnyxNative", (cpu ? "metrics-cpu" : "metrics-tail") + " backend=rust");
            return block;
        } catch (LinkageError | RuntimeException failure) {
            disabled = true;
            android.util.Log.w("OnyxNative", "metrics-batch backend=java: " + failure.getClass().getSimpleName());
            return null;
        }
    }
}
