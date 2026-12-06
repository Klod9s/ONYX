package com.onyx.perfmonitor;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The master list of nodes the scan may test. Built by listing a few known
 * directories (read-only) and adding well-known fixed locations used by
 * Qualcomm Adreno, ARM Mali, Samsung Exynos and MediaTek devices. A candidate
 * is only a name to test; whether it is usable is decided by the validators.
 */
final class SensorCandidateRegistry {

    static final class Candidate {
        final String metric;
        final String path;
        final String label;
        final int slot;

        Candidate(String metric, String path, String label, int slot) {
            this.metric = metric;
            this.path = path;
            this.label = label == null ? "" : label;
            this.slot = slot;
        }
    }

    interface Cancel {
        boolean cancelled();
    }

    private static final int MAX_PER_METRIC = 96;
    private static final String CPU_ROOT = "/sys/devices/system/cpu";
    private static final String THERMAL_ROOT = "/sys/class/thermal";
    private static final String POWER_ROOT = "/sys/class/power_supply";
    private static final String DEVFREQ_ROOT = "/sys/class/devfreq";

    // Extra vocabulary for zones the built-in readers ignore (they only look for "cpu").
    private static final String[] CPU_ZONE_TOKENS = {"kryo", "cortex", "big", "little", "cluster"};

    // Zones carrying these tokens are power/limits/chassis sensors, not CPU/GPU die temps.
    private static final String[] NON_DIE_ZONE_TOKENS = {
            "bcl", "limit", "vdd", "pmic", "batt", "chg", "charger", "skin", "ambient", "quiet"};

    static String nonDieShellCasePatterns() {
        StringBuilder sb = new StringBuilder();
        for (String token : NON_DIE_ZONE_TOKENS) {
            if (sb.length() > 0) sb.append('|');
            sb.append('*').append(token).append('*');
        }
        return sb.toString();
    }

    // The built-in discovery runs find over /sys/devices; the walk below offers the
    // same nodes. Bounded so a huge or odd tree cannot stall the scan.
    private static final String DEVICES_ROOT = "/sys/devices";
    private static final int WALK_MAX_DEPTH = 8;
    private static final int WALK_MAX_LISTINGS = 4000;
    private static final String[] WALK_SKIP_TOP = {
            "system", "virtual", "breakpoint", "tracepoint", "software", "kprobe", "uprobe"};
    private static final String[] WALK_SKIP_NAMES = {
            "devfreq", "power", "subsystem", "driver", "of_node", "firmware_node", "device"};

    private final PathReader reader;
    private final Cancel cancel;
    private final List<Candidate> out = new ArrayList<>();
    private final Set<String> seen = new LinkedHashSet<>();
    private final Map<String, Integer> perMetric = new HashMap<>();

    private SensorCandidateRegistry(PathReader reader, Cancel cancel) {
        this.reader = reader;
        this.cancel = cancel;
    }

    static List<Candidate> enumerate(PathReader reader, Cancel cancel) {
        SensorCandidateRegistry registry = new SensorCandidateRegistry(reader, cancel);
        registry.addCpu();
        registry.addThermal();
        registry.addPower();
        registry.addGpu();
        return registry.out;
    }

    // ---- CPU ----

    private void addCpu() {
        add(HardwarePathProfile.CPU_USAGE, "/proc/stat", "", -1);

        int cores = CpuTopology.coreCount();
        for (int i = 0; i < cores; i++) {
            String base = CPU_ROOT + "/cpu" + i + "/cpufreq/";
            add(HardwarePathProfile.CPU_FREQUENCY, base + "scaling_cur_freq", "cpu" + i, i);
            add(HardwarePathProfile.CPU_FREQUENCY, base + "cpuinfo_cur_freq", "cpu" + i, i);
        }

        // Policy nodes keep working when a core's own cpufreq directory is
        // missing (offline core). related_cpus maps a policy back to its cores.
        for (String name : sorted(reader.list(CPU_ROOT + "/cpufreq"))) {
            if (cancelled() || !name.startsWith("policy")) continue;
            String dir = CPU_ROOT + "/cpufreq/" + name;
            PathReader.Result related = reader.read(dir + "/related_cpus");
            if (!related.ok()) continue;
            for (String token : related.text.trim().split("[\\s,]+")) {
                try {
                    int core = Integer.parseInt(token);
                    if (core < 0 || core >= cores) continue;
                    add(HardwarePathProfile.CPU_FREQUENCY, dir + "/scaling_cur_freq", name, core);
                    add(HardwarePathProfile.CPU_FREQUENCY, dir + "/cpuinfo_cur_freq", name, core);
                } catch (NumberFormatException ignored) {
                    // Skip malformed token.
                }
            }
        }
    }

    // ---- Thermal ----

    private void addThermal() {
        for (String name : sorted(reader.list(THERMAL_ROOT))) {
            if (cancelled()) return;
            String dir = THERMAL_ROOT + "/" + name;
            if (name.startsWith("thermal_zone")) {
                PathReader.Result typeRead = reader.read(dir + "/type");
                if (!typeRead.ok()) continue;
                String type = SensorPathValidators.firstLine(typeRead.text);
                String kind = classifyZone(type);
                if (kind.equals("CPU")) {
                    add(HardwarePathProfile.CPU_TEMPERATURE, dir + "/temp", type, -1);
                } else if (kind.equals("GPU")) {
                    add(HardwarePathProfile.GPU_TEMPERATURE, dir + "/temp", type, -1);
                } else if (kind.equals("SOC")) {
                    add(HardwarePathProfile.SOC_TEMPERATURE, dir + "/temp", type, -1);
                }
            } else if (name.startsWith("cooling_device")) {
                PathReader.Result typeRead = reader.read(dir + "/type");
                if (!typeRead.ok()) continue;
                String type = SensorPathValidators.firstLine(typeRead.text);
                String lower = type.toLowerCase(Locale.ROOT);
                if (lower.contains("cpu") || lower.contains("devfreq")
                        || GpuDevfreqMatcher.matches(lower)) {
                    add(HardwarePathProfile.THERMAL_COOLING, dir, type, -1);
                }
            }
        }
    }

    /**
     * "CPU", "GPU" or "" (zones that feed no metric). Zones the built-in readers
     * classify (type contains "cpu", then "gpu") get exactly their answer; the wider
     * vocabulary only applies to zones the built-in readers would ignore.
     */
    static String classifyZone(String type) {
        if (type == null) return "";
        String lower = type.toLowerCase(Locale.ROOT);
        for (String excluded : NON_DIE_ZONE_TOKENS) {
            if (lower.contains(excluded)) return "";
        }
        if (isSocZone(lower)) return "SOC";
        if (lower.contains("cpu")) return "CPU";
        if (lower.contains("gpu")) return "GPU";
        for (String token : CPU_ZONE_TOKENS) {
            if (lower.contains(token)) return "CPU";
        }
        return GpuDevfreqMatcher.matches(lower) ? "GPU" : "";
    }

    // Never accept bare "soc": on some devices this is battery state of charge.
    private static final String[] SOC_ZONE_NAMES = {"soc_thermal", "soc-thermal", "soc_max", "soc-max",
            "soc_temp", "soc-temp", "mtktsap", "mtkts_soc", "ts_soc", "ap_thermal", "ap-thermal"};
    static boolean isSocZone(String lower) {
        for (String name : SOC_ZONE_NAMES) if (name.equals(lower)) return true;
        return false;
    }
    static String socShellCasePatterns() { return String.join("|", SOC_ZONE_NAMES); }

    // ---- Power ----

    private void addPower() {
        for (String name : sorted(reader.list(POWER_ROOT))) {
            if (cancelled()) return;
            String dir = POWER_ROOT + "/" + name;
            PathReader.Result typeRead = reader.read(dir + "/type");
            if (!typeRead.ok() || !"Battery".equals(SensorPathValidators.firstLine(typeRead.text))) continue;
            addBattery(dir);
        }
        // Common fixed locations, including fuel-gauge nodes that are not typed "Battery".
        addBattery(POWER_ROOT + "/battery");
        addBattery(POWER_ROOT + "/bms");
        for (String path : BatteryReadPolicy.EXTRA_CURRENT)
            add(HardwarePathProfile.POWER_CURRENT, path, "", -1);
        for (String path : BatteryReadPolicy.EXTRA_VOLTAGE)
            add(HardwarePathProfile.POWER_VOLTAGE, path, "", -1);
        for (String path : BatteryReadPolicy.EXTRA_CAPACITY)
            add(HardwarePathProfile.POWER_CAPACITY, path, "", -1);
    }

    private void addBattery(String dir) {
        add(HardwarePathProfile.POWER_CURRENT, dir + "/current_now", "", -1);
        add(HardwarePathProfile.POWER_VOLTAGE, dir + "/voltage_now", "", -1);
        add(HardwarePathProfile.POWER_CAPACITY, dir + "/capacity", "", -1);
    }

    // ---- GPU ----

    private void addGpu() {
        // Qualcomm Adreno (kgsl)
        String kgsl = "/sys/class/kgsl/kgsl-3d0";
        addGpuFreq(kgsl + "/devfreq/cur_freq");
        addGpuFreq(kgsl + "/gpuclk");
        addGpuFreq(kgsl + "/clock_mhz");
        // Fixed vendor paths early enough to survive bounded candidate discovery.
        for (String path : GpuFrequency.EXTRA_PATHS) addGpuFreq(path);
        addGpuLoad(kgsl + "/gpu_busy_percentage");
        addGpuLoad(kgsl + "/gpubusy");
        for (String name : sorted(reader.list("/sys/devices/platform/soc"))) {
            if (cancelled()) return;
            // The built-in reader globs every child of soc. GPU-named children are taken
            // as they are; any other child only if it really has a kgsl directory, so
            // the hundreds of unrelated children do not fill the per-metric cap.
            String socChild = "/sys/devices/platform/soc/" + name;
            if (!GpuDevfreqMatcher.matches(name) && reader.list(socChild + "/kgsl").isEmpty()) {
                continue;
            }
            addGpuLoad(socChild + "/kgsl/kgsl-3d0/gpubusy");
        }

        // devfreq-registered GPUs (Mali, Adreno, PowerVR, Xclipse...).
        for (String name : sorted(reader.list(DEVFREQ_ROOT))) {
            if (cancelled()) return;
            String lower = name.toLowerCase(Locale.ROOT);
            if (lower.contains("busmon")) continue;
            String dir = DEVFREQ_ROOT + "/" + name;
            boolean gpu = GpuDevfreqMatcher.matches(lower);
            if (!gpu) {
                PathReader.Result nameRead = reader.read(dir + "/name");
                gpu = nameRead.ok()
                        && GpuDevfreqMatcher.matches(SensorPathValidators.firstLine(nameRead.text));
            }
            if (!gpu) continue;
            addGpuFreq(dir + "/cur_freq");
            addLoadNodes(dir);
            addLoadNodes(dir + "/device");
        }

        // Platform GPU devices (Mali platform nodes, etc.).
        for (String name : sorted(reader.list("/sys/devices/platform"))) {
            if (cancelled()) return;
            if (!GpuDevfreqMatcher.matches(name)) continue;
            String dir = "/sys/devices/platform/" + name;
            addGpuFreq(dir + "/clock");
            addLoadNodes(dir);
            addMaliDevfreq(dir);
        }

        // Same as the built-in find over /sys/devices: GPU devfreq nodes and *.mali
        // directories at any depth, not just direct children of /sys/devices/platform.
        addDeepGpuNodes();

        // Fixed vendor locations.
        addGpuFreq("/sys/class/misc/mali0/device/clock");
        addLoadNodes("/sys/class/misc/mali0/device");
        addMaliDevfreq("/sys/class/misc/mali0/device");
        addGpuFreq("/sys/kernel/gpu/gpu_clock");              // Samsung Exynos (MHz)
        addGpuLoad("/sys/kernel/gpu/gpu_busy");               // Samsung Exynos (%)
        addGpuFreq("/sys/kernel/ged/hal/current_freqency");   // MediaTek (name is spelled so)
        addGpuLoad("/sys/kernel/ged/hal/gpu_utilization");    // MediaTek
    }

    private void addDeepGpuNodes() {
        List<String> devfreqParents = new ArrayList<>();
        List<String> maliDirs = new ArrayList<>();
        walkDevices(devfreqParents, maliDirs);
        for (String mali : maliDirs) {
            if (cancelled()) return;
            addGpuFreq(mali + "/clock");
            addLoadNodes(mali);
            addMaliDevfreq(mali);
        }
        for (String parent : devfreqParents) {
            if (cancelled()) return;
            addDevfreqDir(parent);
        }
    }

    /** Breadth-first, depth- and listing-limited walk of /sys/devices. */
    private void walkDevices(List<String> devfreqParents, List<String> maliDirs) {
        List<String> fast = reader.findDeepGpuDirs();
        if (fast != null) {
            for (String path : fast) {
                int slash = path.lastIndexOf('/');
                if (slash <= 0) continue;
                String dir = path.substring(0, slash);
                String name = path.substring(slash + 1);
                if (name.equals("devfreq")) {
                    devfreqParents.add(dir);
                } else if (name.endsWith(".mali") && dir.startsWith("/sys/devices/platform")) {
                    maliDirs.add(path);
                }
            }
            return;
        }
        ArrayDeque<String> paths = new ArrayDeque<>();
        ArrayDeque<Integer> depths = new ArrayDeque<>();
        paths.add(DEVICES_ROOT);
        depths.add(0);
        int listings = 0;
        while (!paths.isEmpty() && listings < WALK_MAX_LISTINGS && !cancelled()) {
            String dir = paths.poll();
            int depth = depths.poll();
            List<String> names = reader.list(dir);
            listings++;
            for (String name : names) {
                if (name.equals("devfreq")) {
                    devfreqParents.add(dir);
                    continue;
                }
                String child = ProbePaths.join(dir, name);
                if (name.endsWith(".mali") && dir.startsWith("/sys/devices/platform")) {
                    maliDirs.add(child);
                }
                if (depth + 1 > WALK_MAX_DEPTH || !worthDescending(depth, name)) continue;
                paths.add(child);
                depths.add(depth + 1);
            }
        }
    }

    /**
     * Listing a plain file costs a read for nothing, and /sys/devices holds many
     * attribute files. Device directories carry a digit or one of . : , @ in their
     * name (3d00000.qcom,kgsl-3d0, soc:foo, i2c-3); a few well-known names are
     * added back, and symlink targets (subsystem, driver...) are never followed.
     */
    private static boolean worthDescending(int depth, String name) {
        if (depth == 0) {
            for (String skip : WALK_SKIP_TOP) {
                if (skip.equals(name)) return false;
            }
            return true;
        }
        for (String skip : WALK_SKIP_NAMES) {
            if (skip.equals(name)) return false;
        }
        if (name.equals("soc") || name.equals("platform")) return true;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if ((c >= '0' && c <= '9') || c == '.' || c == ':' || c == ',' || c == '@') return true;
        }
        return false;
    }

    /** A "devfreq" directory found by the walk: same GPU test as the built-in find. */
    private void addDevfreqDir(String parent) {
        String devfreq = parent + "/devfreq";
        if (isGpuDevfreq(devfreq, baseName(parent))) {
            addGpuFreq(devfreq + "/cur_freq");
            addLoadNodes(devfreq);
        }
        for (String child : sorted(reader.list(devfreq))) {
            if (cancelled()) return;
            String dir = devfreq + "/" + child;
            if (!isGpuDevfreq(dir, child)) continue;
            addGpuFreq(dir + "/cur_freq");
            addLoadNodes(dir);
            addLoadNodes(dir + "/device");
        }
    }

    private boolean isGpuDevfreq(String dir, String fallbackName) {
        PathReader.Result nameRead = reader.read(dir + "/name");
        String name = nameRead.ok() ? SensorPathValidators.firstLine(nameRead.text) : "";
        String a = name.toLowerCase(Locale.ROOT);
        String b = fallbackName == null ? "" : fallbackName.toLowerCase(Locale.ROOT);
        if (a.contains("busmon") || b.contains("busmon")) return false;
        return GpuDevfreqMatcher.matches(a) || GpuDevfreqMatcher.matches(b);
    }

    private static String baseName(String path) {
        int slash = path.lastIndexOf('/');
        return slash < 0 ? path : path.substring(slash + 1);
    }

    /**
     * Mali keeps its live clock and load under {@code <device>/devfreq/cur_freq}
     * or one level deeper in {@code <device>/devfreq/<name>/}. The engine's
     * default discovery finds both, so the scan must offer both or a saved
     * profile would lose them.
     */
    private void addMaliDevfreq(String deviceDir) {
        // Older Mali kernels nest the clock and load one level down.
        addGpuFreq(deviceDir + "/device/clock");
        addLoadNodes(deviceDir + "/device");
        String devfreq = deviceDir + "/devfreq";
        addGpuFreq(devfreq + "/cur_freq");
        addLoadNodes(devfreq);
        for (String child : sorted(reader.list(devfreq))) {
            if (cancelled()) return;
            String childDir = devfreq + "/" + child;
            addGpuFreq(childDir + "/cur_freq");
            addLoadNodes(childDir);
        }
    }

    private void addLoadNodes(String dir) {
        addGpuLoad(dir + "/load");
        addGpuLoad(dir + "/utilisation");
        addGpuLoad(dir + "/utilization");
    }

    private void addGpuFreq(String path) {
        if (engineCompatible(path)) add(HardwarePathProfile.GPU_FREQUENCY, path, "", -1);
    }

    private void addGpuLoad(String path) {
        if (engineCompatible(path)) add(HardwarePathProfile.GPU_LOAD, path, "", -1);
    }

    /**
     * The engine only caches and accepts GPU paths made of these characters.
     * A node outside that set could pass the scan but never be used, so it is
     * not offered as a candidate.
     */
    static boolean engineCompatible(String path) {
        return path.matches("[A-Za-z0-9_./,-]+");
    }

    // ---- plumbing ----

    private void add(String metric, String path, String label, int slot) {
        if (!ProbePaths.isSafe(path)) return;
        int count = perMetric.containsKey(metric) ? perMetric.get(metric) : 0;
        if (count >= MAX_PER_METRIC) return;
        if (!seen.add(metric + "|" + slot + "|" + path)) return;
        perMetric.put(metric, count + 1);
        out.add(new Candidate(metric, path, label, slot));
    }

    private boolean cancelled() {
        return (cancel != null && cancel.cancelled()) || reader.isBroken();
    }

    /** Natural order (thermal_zone2 before thermal_zone10). */
    static List<String> sorted(List<String> names) {
        List<String> copy = new ArrayList<>(names);
        Collections.sort(copy, new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return naturalCompare(a, b);
            }
        });
        return copy;
    }

    static int naturalCompare(String a, String b) {
        int i = 0, j = 0;
        while (i < a.length() && j < b.length()) {
            char ca = a.charAt(i), cb = b.charAt(j);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int si = i, sj = j;
                while (i < a.length() && Character.isDigit(a.charAt(i))) i++;
                while (j < b.length() && Character.isDigit(b.charAt(j))) j++;
                String na = a.substring(si, i).replaceFirst("^0+(?=.)", "");
                String nb = b.substring(sj, j).replaceFirst("^0+(?=.)", "");
                if (na.length() != nb.length()) return na.length() - nb.length();
                int cmp = na.compareTo(nb);
                if (cmp != 0) return cmp;
            } else {
                if (ca != cb) return ca - cb;
                i++;
                j++;
            }
        }
        return (a.length() - i) - (b.length() - j);
    }
}