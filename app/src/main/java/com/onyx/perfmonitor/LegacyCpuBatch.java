package com.onyx.perfmonitor;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

/** Default-reader CPU batching. Plans contain paths only, never sampled values. */
final class LegacyCpuBatch {
    private static final String STAT = "__PROC_STAT__\n";
    private static final String FREQ = "__CPU_FREQ__\n";
    private static final String[][] PLANS = plans();
    private static final AtomicBoolean USED = new AtomicBoolean();
    private static volatile boolean disabled;

    private LegacyCpuBatch() {}

    private static String[][] plans() {
        String[][] out = new String[2][CpuTopology.MAX_CORES + 1];
        for (int cores = 1; cores <= CpuTopology.MAX_CORES; cores++) {
            StringBuilder plan = new StringBuilder();
            for (int i = 0; i < cores; i++) {
                plan.append("F\t").append(LegacyCpuFrequencyPaths.scaling(i))
                        .append('\t').append(LegacyCpuFrequencyPaths.cpuinfo(i)).append('\n');
            }
            out[0][cores] = plan.toString();
            out[1][cores] = "S\n" + out[0][cores];
        }
        return out;
    }

    static String plan(boolean usage, int cores) {
        return cores > 0 && cores <= CpuTopology.MAX_CORES ? PLANS[usage ? 1 : 0][cores] : null;
    }

    static boolean append(StringBuilder out, boolean usage, boolean frequency, int cores,
                          Supplier<CpuPolicyRead> policy) {
        // Usage-only already needs only one native call. Do not batch it.
        if (!frequency || disabled || !OnyxNative.isAvailable()) return false;
        String plan = plan(usage, cores);
        if (plan == null) return false;
        String block;
        try {
            block = OnyxNative.readMetricBlock(plan, true);
        } catch (LinkageError | RuntimeException failure) {
            disabled = true;
            android.util.Log.w("OnyxNative", "metrics-legacy-cpu backend=java: "
                    + failure.getClass().getSimpleName());
            return false;
        }
        if (!appendBlock(out, block, usage, cores, policy)) return false;
        if (USED.compareAndSet(false, true))
            android.util.Log.i("OnyxNative", "metrics-legacy-cpu backend=rust");
        return true;
    }

    /** Validate before modifying the reply. Failed native blocks use the original reader. */
    static boolean appendBlock(StringBuilder out, String block, boolean usage, int cores,
                               Supplier<CpuPolicyRead> policy) {
        if (block == null || !block.startsWith(STAT) || plan(usage, cores) == null) return false;
        int marker = block.indexOf(FREQ, STAT.length());
        if (marker < 0 || (marker > STAT.length() && block.charAt(marker - 1) != '\n')) return false;
        if (usage ? !block.startsWith("cpu ", STAT.length()) : marker != STAT.length()) return false;
        int first = marker + FREQ.length();
        int pos = first;
        for (int i = 0; i < cores; i++) {
            int end = block.indexOf('\n', pos);
            if (end < 0 || (!missing(block, pos, end) && !positive(block, pos, end))) return false;
            pos = end + 1;
        }
        if (pos != block.length()) return false;
        out.append(block, 0, first);
        CpuPolicyRead fallback = null;
        pos = first;
        for (int i = 0; i < cores; i++) {
            int end = block.indexOf('\n', pos);
            if (missing(block, pos, end)) {
                if (fallback == null) fallback = policy.get();
                String value = fallback.frequency(i);
                out.append(ProfiledMetricsReader.positiveInteger(value) ? value : "-1").append('\n');
            } else {
                out.append(block, pos, end + 1);
            }
            pos = end + 1;
        }
        return true;
    }

    private static boolean missing(String value, int start, int end) {
        return end - start == 2 && value.charAt(start) == '-' && value.charAt(start + 1) == '1';
    }

    private static boolean positive(String value, int start, int end) {
        boolean nonzero = false;
        for (int i = start; i < end; i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') return false;
            if (c != '0') nonzero = true;
        }
        return nonzero;
    }
}
