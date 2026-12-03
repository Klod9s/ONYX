package com.onyx.perfmonitor;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** GPU frequency formats, shared by live readers, validation and diagnostics.
 * Reference interfaces: OpenMonitor GpuDataSource, iperfmon HardwareMonitor,
 * SmartPack GPUFreq, and MediaTek GED kernel current_freqency implementation.
 */
final class GpuFrequency {
    static final String MTK_STATUS = "/proc/gpufreqv2/gpufreq_status";
    static final String MTK_LEGACY = "/proc/gpufreq/gpufreq_var_dump";
    static final String MTK_THERMAL = "/sys/kernel/thermal/gpu_freq";
    static final String GED_PROC = "/proc/ged/hal/current_freq";
    static final String GED_PROC_ALT = "/proc/ged/hal/gpu_cur_freq";
    static final String POWERVR = "/sys/devices/platform/dfrgx/devfreq/dfrgx/cur_freq";
    static final String TEGRA = "/sys/kernel/tegra_gpu/gpu_rate";
    static final String OMAP = "/sys/devices/platform/omap/pvrsrvkm.0/sgxfreq/frequency";
    static final String MALI = "/sys/class/misc/mali0/device/clock";
    static final String XCLIPSE = "/sys/devices/platform/17000000.sgpu/devfreq/17000000.sgpu/cur_freq";
    static final String[] EXTRA_PATHS = {MALI, XCLIPSE, POWERVR, TEGRA, OMAP,
            MTK_STATUS, MTK_THERMAL, MTK_LEGACY, GED_PROC, GED_PROC_ALT};
    private static final Pattern REAL = Pattern.compile("(?m)^\\s*\\[GPU\\s+REALOPP\\].*?\\bOutFreq:\\s*(\\d+)");
    private static final Pattern OPP = Pattern.compile("(?m)^\\s*\\[GPU\\s+OPP\\].*?\\bFreq:\\s*(\\d+)");
    private static final Pattern LEGACY = Pattern.compile("\\bg_cur_opp_freq\\s*=\\s*(\\d+)");
    private static final double[] GED_DIVISORS = {1, 1000, 1000000};
    private static final Pattern NUMBER = Pattern.compile("[0-9]+(?:\\.[0-9]+)?");

    static boolean allowedProc(String path) {
        return MTK_STATUS.equals(path) || MTK_LEGACY.equals(path)
                || GED_PROC.equals(path) || GED_PROC_ALT.equals(path);
    }

    static boolean structured(String path) {
        return MTK_STATUS.equals(path) || MTK_LEGACY.equals(path);
    }

    static boolean ged(String path) {
        return StockSensorExtras.MTK_FREQ.equals(path) || GED_PROC.equals(path) || GED_PROC_ALT.equals(path);
    }

    static boolean needsFormatReader(String path) {
        return structured(path) || MTK_THERMAL.equals(path) || ged(path);
    }

    private static String field(Pattern pattern, String raw) {
        Matcher match = pattern.matcher(raw);
        return match.find() ? match.group(1) : "";
    }

    /** Returns only the current-frequency numeric field, never an OPP index or voltage. */
    static String rawValue(String raw, String path) {
        if (raw == null) return "";
        String value = raw.trim();
        if (MTK_STATUS.equals(path) && !NUMBER.matcher(value).matches()) {
            String actual = field(REAL, value);
            value = actual.isEmpty() || actual.matches("0+") ? field(OPP, value) : actual;
        } else if (MTK_LEGACY.equals(path) && !NUMBER.matcher(value).matches()) {
            value = field(LEGACY, value);
        } else if (MTK_THERMAL.equals(path)) {
            value = value.split(",", 2)[0].trim();
        } else if (ged(path)) {
            String[] fields = value.split("\\s+");
            if (fields.length == 2 && fields[0].matches("[0-9]+")) value = fields[1];
        }
        return NUMBER.matcher(value).matches() ? value : "";
    }

    static double mhz(String raw, String path) {
        String value = rawValue(raw, path);
        if (value.isEmpty()) return -1;
        double v;
        try { v = Double.parseDouble(value); } catch (NumberFormatException e) { return -1; }
        if (!Double.isFinite(v) || v <= 0) return -1;
        double divisor = StockSensorExtras.gpuFreqDivisor(path);
        if (divisor > 0) return plausible(v / divisor) ? v / divisor : -1;
        // GED scalar formats differ across drivers. Resolve only a uniquely plausible scale.
        if (!ged(path)) return -1;
        double result = -1;
        for (double d : GED_DIVISORS) {
            if (plausible(v / d)) {
                if (result >= 0) return -1;
                result = v / d;
            }
        }
        return result;
    }

    private static boolean plausible(double mhz) {
        return mhz >= SensorPathValidators.GPU_FREQ_MIN_MHZ
                && mhz <= SensorPathValidators.GPU_FREQ_MAX_MHZ;
    }

    static String fallbackPaths() {
        return StockSensorExtras.EXYNOS_CLOCK + " " + StockSensorExtras.MTK_FREQ + " "
                + String.join(" ", EXTRA_PATHS);
    }

    /** Shell fallback: awk is used only for structured vendor formats; scalar reads use rd. */
    static String shellReader() {
        return "gf_read() { R=; [ -r \"$1\" ] || return 0; case \"$1\" in "
                + MTK_STATUS + ") R=$(awk '/^[[:space:]]*[[]GPU[[:space:]]+REALOPP[]]/ && /OutFreq:[[:space:]]*[0-9]/ {v=$0; sub(/^.*OutFreq:[[:space:]]*/, \"\", v); if(match(v,/^[0-9]+/) && substr(v,1,RLENGTH)+0>0) a=substr(v,1,RLENGTH)} /^[[:space:]]*[[]GPU[[:space:]]+OPP[]]/ && /Freq:[[:space:]]*[0-9]/ {v=$0; sub(/^.*Freq:[[:space:]]*/, \"\", v); if(match(v,/^[0-9]+/)) b=substr(v,1,RLENGTH)} END {if(a>0) print a; else if(b>0) print b}' \"$1\" 2>/dev/null);; "
                + MTK_LEGACY + ") R=$(awk '/g_cur_opp_freq[[:space:]]*=/ {sub(/^.*g_cur_opp_freq[[:space:]]*=[[:space:]]*/, \"\"); if(match($0,/^[0-9]+/)) print substr($0,1,RLENGTH); exit}' \"$1\" 2>/dev/null);; "
                + MTK_THERMAL + ") rd \"$1\"; R=${R%%,*};; "
                + StockSensorExtras.MTK_FREQ + "|" + GED_PROC + "|" + GED_PROC_ALT
                + ") rd \"$1\"; set -- $R; if [ \"$#\" = 2 ]; then R=$2; elif [ \"$#\" != 1 ]; then R=; fi;; "
                + "*) rd \"$1\";; esac; return 0; }; ";
    }
}
