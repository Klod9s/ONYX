package com.onyx.perfmonitor;

import java.util.*;
import java.util.function.BooleanSupplier;

/** On-demand, bounded, read-only hardware report. No profile writes or monitoring state changes. */
final class HardwareDiagnostics {
    private static final String CPU = "/sys/devices/system/cpu";
    private static final String[] GPU_ROOTS = {"/sys/class/devfreq", "/sys/class/kgsl",
            "/sys/class/misc", "/sys/class/gpu", "/sys/class/mali", "/sys/kernel/gpu",
            "/sys/kernel/ged/hal", "/sys/devices/platform", "/sys/devices/platform/soc", "/sys/devices/soc"};
    private static final String[] GPU_ATTRIBUTES = {"name", "cur_freq", "current_freq", "current_freqency",
            "gpuclk", "clock", "clock_mhz", "gpu_clock", "gpu_freq", "gpu_frequency",
            "available_frequencies", "gpu_available_frequencies", "freq_table", "opp_table",
            "min_freq", "max_freq", "load", "utilisation", "utilization", "gpu_utilization",
            "gpu_busy_percentage", "gpubusy", "gpu_busy", "busy_time", "total_time",
            "gpu_load", "utilization_rate"};
    private static final Set<String> ATTRIBUTES = new HashSet<>(Arrays.asList(GPU_ATTRIBUTES));
    private static final Set<String> FREQUENCY = new HashSet<>(Arrays.asList("cur_freq", "current_freq",
            "current_freqency", "gpuclk", "clock", "clock_mhz", "gpu_clock", "gpu_freq", "gpu_frequency"));
    private static final Set<String> LOAD = new HashSet<>(Arrays.asList("load", "utilisation", "utilization",
            "gpu_utilization", "gpu_busy_percentage", "gpubusy", "gpu_busy", "gpu_load", "utilization_rate"));
    private static final int MAX_READS = 650, MAX_LISTS = 260, MAX_TEXT = 180_000;
    static final long TIME_LIMIT_MS = 60_000;
    private static final long TIME_LIMIT_NS = TIME_LIMIT_MS * 1_000_000L;
    private final PathReader reader;
    private final BooleanSupplier cancelled;
    private final long start = System.nanoTime();
    private final StringBuilder report = new StringBuilder();
    private final Set<String> readPaths = new HashSet<>(), listed = new HashSet<>();
    private int reads, lists;
    private boolean limited;

    private HardwareDiagnostics(PathReader reader, BooleanSupplier cancelled) {
        this.reader = reader; this.cancelled = cancelled;
    }

    static String collect(PathReader reader, BooleanSupplier cancel, String metadata) {
        HardwareDiagnostics d = new HardwareDiagnostics(reader, cancel);
        d.line("ONYX HARDWARE DIAGNOSTICS v2");
        d.line(metadata);
        d.line("Read-only snapshot; idle readings may be zero. Unclassified devfreq nodes may be non-GPU devices.");
        d.line("Parser output below is per-node, not a claim that the live engine selected that node.");
        d.battery();
        d.cpu();
        d.gpu();
        d.thermal();
        d.line("\n--- REPORT STATUS ---");
        d.line("Reads: " + d.reads + " | Directory listings: " + d.lists);
        d.line(cancel.getAsBoolean() ? "PARTIAL: cancelled by user"
                : d.limited || reader.isBroken() ? "PARTIAL: scan limit or reader unavailable"
                : "Completed bounded discovery (not an exhaustive kernel scan).");
        return d.report.toString();
    }

    private boolean stop() {
        if (cancelled.getAsBoolean()) return true;
        if (reader.isBroken() || System.nanoTime() - start >= TIME_LIMIT_NS
                || reads >= MAX_READS || lists >= MAX_LISTS || report.length() >= MAX_TEXT - 1024) {
            limited = true; return true;
        }
        return false;
    }

    private void line(String text) {
        if (report.length() + text.length() + 1 > MAX_TEXT) { limited = true; return; }
        report.append(text).append('\n');
    }

    static String clean(String raw) {
        if (raw == null) return "";
        String value = raw.replaceAll("[\\p{Cntrl}&&[^\\n\\t]]", " ").trim();
        return value.length() > 2048 ? value.substring(0, 2048) + " [truncated]" : value;
    }

    private List<String> list(String path) {
        if (stop() || !ProbePaths.isSafe(path) || !listed.add(path)) return Collections.emptyList();
        lists++;
        List<String> names = new ArrayList<>();
        for (String n : reader.list(path)) {
            if (n != null && !n.contains("/") && ProbePaths.isSafe(path + "/" + n)) names.add(n);
            if (names.size() >= 512) { limited = true; break; }
        }
        Collections.sort(names);
        return names;
    }

    private PathReader.Result read(String path) {
        if (stop() || !ProbePaths.isSafe(path) || !readPaths.add(path)) return null;
        reads++;
        return reader.read(path);
    }

    private void node(String path, String metric) {
        PathReader.Result result = read(path);
        if (result == null) return;
        line(path + " [" + result.status + "]");
        if (result.ok()) line("  raw: " + clean(result.text).replace("\n", "\n       "));
        if (metric == null) return;
        SensorPathValidators.Outcome verdict = SensorPathValidators.validate(metric, path, result);
        String detail = verdict.verdict + (verdict.reason.isEmpty() ? "" : " — " + verdict.reason);
        if (result.ok()) {
            String first = SensorPathValidators.firstLine(result.text);
            double interpreted = -1;
            String unit = "";
            if (HardwarePathProfile.CPU_FREQUENCY.equals(metric)) {
                double[] mhz = new double[1];
                MonitoringEngine.parseCpuFrequencies(first, mhz);
                interpreted = mhz[0]; unit = " MHz (kHz / 1000)";
            } else if (HardwarePathProfile.GPU_FREQUENCY.equals(metric)) {
                interpreted = GpuFrequency.mhz(result.text, path);
                double divisor = StockSensorExtras.gpuFreqDivisor(path);
                unit = " MHz (" + (divisor > 0 ? "divisor " + divisor : "format/range resolution or unknown unit") + ")";
            } else if (HardwarePathProfile.GPU_LOAD.equals(metric)) {
                interpreted = MonitoringEngine.parseGpuLoadPercent(first + " " + path); unit = " %";
            }
            if (!unit.isEmpty()) detail += "; parsed: " + (interpreted < 0 ? "unavailable" : interpreted + unit);
        }
        line("  parser: " + detail);
    }

    private void battery() {
        line("\n--- BATTERY / POWER SUPPLY ---");
        line("Raw readings; standard power_supply units are uA/uV and tenths of °C for temp. Vendor units may differ.");
        String root = "/sys/class/power_supply";
        LinkedHashSet<String> dirs = new LinkedHashSet<>();
        dirs.add(root + "/battery");
        dirs.add(root + "/bms");
        for (String name : list(root)) {
            if (dirs.size() >= 12) break;
            dirs.add(root + "/" + name);
        }
        dirs.add("/sys/class/oplus_chg/battery");
        dirs.add("/sys/devices/platform/soc/soc:oplus,mms_gauge/oplus_mms/gauge/battery");
        for (String dir : dirs) {
            if (stop()) break;
            line("directory: " + dir);
            node(dir + "/type", null);
            for (String attr : new String[]{"current_now", "current_avg", "batt_current_ua_now",
                    "batt_current_now", "batt_current", "batt_chg_current", "voltage_now",
                    "capacity", "status", "charge_counter", "temp"}) {
                node(dir + "/" + attr, null);
            }
            if (dir.equals("/sys/class/oplus_chg/battery")) node(dir + "/bcc_parms", null);
            PathReader.Result raw = read(dir + "/uevent");
            if (raw != null) {
                line(dir + "/uevent [" + raw.status + "] (selected fields only)");
                if (raw.ok()) {
                    for (String field : raw.text.split("\\r?\\n")) {
                        if (field.matches("POWER_SUPPLY_(TYPE|STATUS|CURRENT_NOW|CURRENT_AVG|VOLTAGE_NOW|CAPACITY|CHARGE_COUNTER|TEMP)=.*"))
                            line("  " + clean(field));
                    }
                }
            }
        }
    }

    private void cpu() {
        line("\n--- CPU ---");
        node(CPU + "/possible", null); node(CPU + "/present", null); node(CPU + "/online", null);
        line("ONYX core slot limit: " + CpuTopology.MAX_CORES);
        PathReader.Result stat = read("/proc/stat");
        if (stat != null) {
            line("/proc/stat CPU rows [" + stat.status + "]");
            for (String row : stat.text.split("\\r?\\n")) if (row.matches("cpu[0-9]*\\s+.*"))
                line("  " + clean(row));
            line("  CPU load needs two snapshots; these are raw cumulative counters.");
        }
        for (String name : list(CPU + "/cpufreq")) {
            if (stop()) break;
            if (!name.matches("policy[0-9]+")) continue;
            String dir = CPU + "/cpufreq/" + name;
            for (String attr : new String[]{"related_cpus", "affected_cpus", "scaling_available_frequencies",
                    "cpuinfo_min_freq", "cpuinfo_max_freq", "scaling_driver"})
                node(dir + "/" + attr, null);
            node(dir + "/scaling_cur_freq", HardwarePathProfile.CPU_FREQUENCY);
            node(dir + "/cpuinfo_cur_freq", HardwarePathProfile.CPU_FREQUENCY);
        }
        for (String name : list(CPU)) {
            if (stop()) break;
            if (!name.matches("cpu[0-9]+")) continue;
            node(CPU + "/" + name + "/cpufreq/scaling_cur_freq", HardwarePathProfile.CPU_FREQUENCY);
            node(CPU + "/" + name + "/cpufreq/cpuinfo_cur_freq", HardwarePathProfile.CPU_FREQUENCY);
        }
    }

    private void gpu() {
        line("\n--- GPU / DEVFREQ ---");
        node(StockSensorExtras.KGSL_GPUCLK, HardwarePathProfile.GPU_FREQUENCY);
        node(StockSensorExtras.KGSL_CLOCKMHZ, HardwarePathProfile.GPU_FREQUENCY);
        node("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq", HardwarePathProfile.GPU_FREQUENCY);
        node(StockSensorExtras.KGSL_BUSYPCT, HardwarePathProfile.GPU_LOAD);
        node("/sys/class/kgsl/kgsl-3d0/gpubusy", HardwarePathProfile.GPU_LOAD);
        node(StockSensorExtras.EXYNOS_CLOCK, HardwarePathProfile.GPU_FREQUENCY);
        node(StockSensorExtras.EXYNOS_BUSY, HardwarePathProfile.GPU_LOAD);
        node(StockSensorExtras.MTK_FREQ, HardwarePathProfile.GPU_FREQUENCY);
        node(StockSensorExtras.MTK_UTIL, HardwarePathProfile.GPU_LOAD);
        for (String path : GpuFrequency.EXTRA_PATHS) node(path, HardwarePathProfile.GPU_FREQUENCY);
        for (String root : GPU_ROOTS) {
            if (stop()) break;
            boolean all = root.equals("/sys/class/devfreq") || root.equals("/sys/class/kgsl")
                    || root.equals("/sys/class/gpu") || root.equals("/sys/class/mali");
            inspect(root, all, 0);
        }
        // Deep vendor trees are also exposed by the existing root reader's bounded-time find.
        if (!stop()) {
            List<String> deep = reader.findDeepGpuDirs();
            if (deep != null) {
                for (String path : deep) {
                    if (stop()) break;
                    if (path.startsWith("/sys/devices/") && ProbePaths.isSafe(path)) inspect(path, true, 1);
                }
            }
        }
    }

    private void inspect(String dir, boolean allChildren, int depth) {
        if (stop() || depth > 3) return;
        List<String> names = list(dir);
        if (names.isEmpty()) return;
        line("directory: " + dir);
        for (String name : names) {
            if (stop()) break;
            String path = dir + "/" + name;
            if (ATTRIBUTES.contains(name)) {
                String metric = FREQUENCY.contains(name) ? HardwarePathProfile.GPU_FREQUENCY
                        : LOAD.contains(name) ? HardwarePathProfile.GPU_LOAD : null;
                node(path, metric);
            } else if (depth < 3 && (GpuDevfreqMatcher.matches(name) || "devfreq".equals(name)
                    || "device".equals(name) && depth > 0 || allChildren && depth == 0
                    || dir.endsWith("/devfreq") && !name.equals("subsystem"))) {
                // Only traverse candidate directories, never arbitrary attributes or symlink loops.
                if (!Arrays.asList("power","subsystem","driver","of_node","firmware_node","uevent").contains(name))
                    inspect(path, false, depth + 1);
            }
        }
    }

    private void thermal() {
        line("\n--- THERMAL ZONES ---");
        for (String name : list("/sys/class/thermal")) {
            if (stop()) break;
            if (!name.matches("thermal_zone[0-9]+")) continue;
            String dir = "/sys/class/thermal/" + name;
            PathReader.Result type = read(dir + "/type");
            if (type == null) continue;
            String raw = type.ok() ? clean(type.text) : "";
            line(dir + "/type [" + type.status + "] " + raw);
            String kind = SensorCandidateRegistry.classifyZone(raw);
            line("  classification: " + (kind.isEmpty() ? "unclassified" : kind));
            node(dir + "/temp", "CPU".equals(kind) ? HardwarePathProfile.CPU_TEMPERATURE
                    : "GPU".equals(kind) ? HardwarePathProfile.GPU_TEMPERATURE
                    : "SOC".equals(kind) ? HardwarePathProfile.SOC_TEMPERATURE : null);
        }
    }
}
