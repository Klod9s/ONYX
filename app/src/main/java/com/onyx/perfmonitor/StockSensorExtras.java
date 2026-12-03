package com.onyx.perfmonitor;

/**
 * The extra stock discovery paths, shared by the root script, the Shizuku
 * script and the Java fast path so they read exactly what the probe tests.
 * Shell fragments use the rd() helper (defined in both scripts). Read-only.
 */
final class StockSensorExtras {
    static final String KGSL_GPUCLK   = "/sys/class/kgsl/kgsl-3d0/gpuclk";
    static final String KGSL_CLOCKMHZ = "/sys/class/kgsl/kgsl-3d0/clock_mhz";
    static final String KGSL_BUSYPCT  = "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage";
    static final String EXYNOS_CLOCK  = "/sys/kernel/gpu/gpu_clock";
    static final String EXYNOS_BUSY   = "/sys/kernel/gpu/gpu_busy";
    static final String MTK_FREQ      = "/sys/kernel/ged/hal/current_freqency";
    static final String MTK_UTIL      = "/sys/kernel/ged/hal/gpu_utilization";
    static final String BMS           = "/sys/class/power_supply/bms";
    static final String BATT_UA       = "/sys/class/power_supply/battery/batt_current_ua_now";
    static final String BATT_AVG      = "/sys/class/power_supply/battery/current_avg";

    private StockSensorExtras() {}

    /** Divisor to turn a node's raw value into MHz; 0 = format-specific resolution or unknown. */
    static double gpuFreqDivisor(String path) {
        if (path == null) return 0;
        if (path.endsWith("/clock_mhz") || path.equals(EXYNOS_CLOCK)) return 1.0;
        // Legacy dfrgx is an exception to standard devfreq Hz units (SmartPack GPUFreq).
        if (path.endsWith("/dfrgx/cur_freq") || path.equals(GpuFrequency.MTK_STATUS)
                || path.equals(GpuFrequency.MTK_LEGACY) || path.equals(GpuFrequency.MTK_THERMAL)) return 1000.0;
        if (path.endsWith("/gpuclk") || path.equals(GpuFrequency.TEGRA)
                || path.equals(GpuFrequency.OMAP)
                || (path.endsWith("/clock") && path.toLowerCase(java.util.Locale.ROOT).contains("mali"))
                || (path.contains("/devfreq/") && path.endsWith("/cur_freq"))) return 1_000_000.0;
        return 0; // GED requires format/range resolution; unknown paths remain unavailable.
    }

    /** Two elifs after the kgsl devfreq check in the GPU-freq chain. */
    static String kgslFreqElifs() {
        return "elif [ -r " + KGSL_GPUCLK + " ]; then rd " + KGSL_GPUCLK + "; GPU_FREQ=$R; FOUND_FREQ='" + KGSL_GPUCLK + "'; "
                + "elif [ -r " + KGSL_CLOCKMHZ + " ]; then rd " + KGSL_CLOCKMHZ + "; GPU_FREQ=$R; FOUND_FREQ='" + KGSL_CLOCKMHZ + "'; ";
    }

    /** Vendor freq fallback, inserted just before the GPU_FREQ block is echoed. */
    static String vendorFreqFallback() {
        return "if [ \"$FOUND_FREQ\" = 'none' ]; then for F in " + EXYNOS_CLOCK + " " + MTK_FREQ + "; do "
                + "if [ -r \"$F\" ]; then rd \"$F\"; [ -n \"$R\" ] && { GPU_FREQ=$R; FOUND_FREQ=\"$F\"; break; }; fi; done; fi; ";
    }

    /** gpu_busy_percentage candidate, tried before gpubusy (matches probe order). */
    static String loadPrefix() {
        return "add_gpu_load_candidate " + KGSL_BUSYPCT + "; ";
    }

    /** Vendor load candidates, appended before the GPU_LOAD block is echoed. */
    static String vendorLoad() {
        return "add_gpu_load_candidate " + EXYNOS_BUSY + "; add_gpu_load_candidate " + MTK_UTIL + "; ";
    }

    /** Per-core policy fallback, inserted after the cpuinfo fallback in the CPU loop. */
    static String cpuPolicyFallback() {
        return "if [ -z \"$V\" ] || [ \"$V\" -le 0 ] 2>/dev/null; then "
                + "for P in /sys/devices/system/cpu/cpufreq/policy*; do [ -d \"$P\" ] || continue; "
                + "RC=; IFS= read -r RC < \"$P/related_cpus\" 2>/dev/null; "
                + "case \" $RC \" in *\" $i \"*) ;; *) continue;; esac; "
                + "for N in scaling_cur_freq cpuinfo_cur_freq; do V=; rd \"$P/$N\"; V=$R; "
                + "case \"$V\" in \"\"|*[!0-9]*) V=;; esac; "
                + "if [ -n \"$V\" ] && [ \"$V\" -gt 0 ] 2>/dev/null; then break; fi; done; "
                + "if [ -n \"$V\" ] && [ \"$V\" -gt 0 ] 2>/dev/null; then break; fi; done; fi; ";
    }

    /** Battery current/voltage/capacity with bms + alt-current fallbacks; echoes one line. */
    static String batteryRead() {
        return "CURRENT=-; VOLTAGE=-; CAPACITY=-; "
                + "for P in /sys/class/power_supply/*; do [ -d \"$P\" ] || continue; "
                + "TYPE=; IFS= read -r TYPE < \"$P/type\" 2>/dev/null; [ \"$TYPE\" = \"Battery\" ] || continue; "
                + "rd \"$P/current_now\"; [ -n \"$R\" ] && CURRENT=$R; "
                + "rd \"$P/voltage_now\"; [ -n \"$R\" ] && VOLTAGE=$R; "
                + "rd \"$P/capacity\"; [ -n \"$R\" ] && CAPACITY=$R; break; done; "
                + "[ \"$CURRENT\" = \"-\" ] && { rd " + BMS + "/current_now; [ -n \"$R\" ] && CURRENT=$R; }; "
                + "[ \"$VOLTAGE\" = \"-\" ] && { rd " + BMS + "/voltage_now; [ -n \"$R\" ] && VOLTAGE=$R; }; "
                + "[ \"$CAPACITY\" = \"-\" ] && { rd " + BMS + "/capacity; [ -n \"$R\" ] && CAPACITY=$R; }; "
                + "[ \"$CURRENT\" = \"-\" ] && { rd " + BATT_UA + "; [ -n \"$R\" ] && CURRENT=$R; }; "
                + "[ \"$CURRENT\" = \"-\" ] && { rd " + BATT_AVG + "; [ -n \"$R\" ] && CURRENT=$R; }; "
                + "echo \"$CURRENT $VOLTAGE $CAPACITY\"; ";
    }

    /** Zone case mirroring SensorCandidateRegistry.classifyZone order. Sets K from T. */
    static String shellZoneCase() {
        return "K=; case \"$(printf '%s' \"$T\" | tr '[:upper:]' '[:lower:]')\" in "
                + "*cpu*) K=CPU;; *gpu*) K=GPU;; "
                + "*kryo*|*cortex*|*big*|*little*|*cluster*) K=CPU;; "
                + GpuDevfreqMatcher.shellCasePatterns() + ") K=GPU;; *) K=;; esac; ";
    }
}