package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class ProfiledMetricsReaderTest {
    private static final String STAT =
            "cpu  100 0 50 800 0 0 0 0 0 0\ncpu0 50 0 25 400 0 0 0 0 0 0\ncpu1 50 0 25 400 0 0 0 0 0 0\n";

    @Before
    public void pinCores() {
        CpuTopology.setCoreCountForTesting(3);
    }

    @After
    public void unpinCores() {
        CpuTopology.setCoreCountForTesting(0);
    }

    /** Fake file system that records every path read. */
    private static final class FakeFiles implements ProfiledMetricsReader.Files {
        final Map<String, String> content = new HashMap<>();
        final List<String> reads = Collections.synchronizedList(new ArrayList<String>());

        @Override
        public String firstLine(String path) {
            reads.add(path);
            String v = content.get(path);
            if (v == null) return "";
            int nl = v.indexOf('\n');
            return (nl < 0 ? v : v.substring(0, nl)).trim();
        }

        @Override
        public String whole(String path) {
            reads.add(path);
            String v = content.get(path);
            return v == null ? "" : v;
        }
    }

    private static HardwarePathProfile.Entry e(String path, int slot, String label) {
        return new HardwarePathProfile.Entry(path, label, slot, "pass");
    }

    private static HardwarePathProfile profile(Map<String, List<HardwarePathProfile.Entry>> metrics) {
        return new HardwarePathProfile(1, "ROOT", "fp", 1L, true, metrics, null);
    }

    private static List<HardwarePathProfile.Entry> list(HardwarePathProfile.Entry... entries) {
        return new ArrayList<>(java.util.Arrays.asList(entries));
    }

    private static Map<String, List<HardwarePathProfile.Entry>> fullMetrics() {
        Map<String, List<HardwarePathProfile.Entry>> m = new LinkedHashMap<>();
        m.put(HardwarePathProfile.CPU_USAGE, list(e("/proc/stat", -1, "")));
        m.put(HardwarePathProfile.CPU_FREQUENCY, list(
                e("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq", 0, ""),
                e("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_cur_freq", 0, ""),
                e("/sys/devices/system/cpu/cpu1/cpufreq/scaling_cur_freq", 1, "")));
        m.put(HardwarePathProfile.CPU_TEMPERATURE, list(e("/sys/class/thermal/thermal_zone0/temp", -1, "cpu")));
        m.put(HardwarePathProfile.GPU_TEMPERATURE, list(e("/sys/class/thermal/thermal_zone1/temp", -1, "gpuss")));
        m.put(HardwarePathProfile.GPU_FREQUENCY, list(e("/sys/class/devfreq/gpu0/cur_freq", -1, "")));
        m.put(HardwarePathProfile.GPU_LOAD, list(e("/sys/class/kgsl/kgsl-3d0/gpubusy", -1, "")));
        m.put(HardwarePathProfile.POWER_CURRENT, list(e("/sys/class/power_supply/battery/current_now", -1, "")));
        m.put(HardwarePathProfile.POWER_VOLTAGE, list(e("/sys/class/power_supply/battery/voltage_now", -1, "")));
        m.put(HardwarePathProfile.POWER_CAPACITY, list(e("/sys/class/power_supply/battery/capacity", -1, "")));
        m.put(HardwarePathProfile.THERMAL_COOLING, list(e("/sys/class/thermal/cooling_device0", -1, "cpufreq-cpu0")));
        return m;
    }

    private static FakeFiles device() {
        FakeFiles f = new FakeFiles();
        f.content.put("/proc/stat", STAT);
        f.content.put("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq", "1804800\n");
        f.content.put("/sys/devices/system/cpu/cpu1/cpufreq/scaling_cur_freq", "1100000\n");
        f.content.put("/sys/class/thermal/thermal_zone0/temp", "45000\n");
        f.content.put("/sys/class/thermal/thermal_zone1/temp", "52000\n");
        f.content.put("/sys/class/devfreq/gpu0/cur_freq", "585000000\n");
        f.content.put("/sys/class/kgsl/kgsl-3d0/gpubusy", "250 1000\n");
        f.content.put("/sys/class/power_supply/battery/current_now", "-450000\n");
        f.content.put("/sys/class/power_supply/battery/voltage_now", "4123000\n");
        f.content.put("/sys/class/power_supply/battery/capacity", "87\n");
        f.content.put("/sys/class/thermal/cooling_device0/cur_state", "3\n");
        f.content.put("/sys/class/thermal/cooling_device0/max_state", "12\n");
        return f;
    }

    @Test public void batteryCandidatesSkipInvalidAndPreferNonzeroCurrent() {
        FakeFiles f = new FakeFiles();
        ProfiledReadSpec.Spec s = new ProfiledReadSpec.Spec();
        String first = "/sys/class/power_supply/battery/";
        String second = "/sys/class/power_supply/bms/";
        s.batteryCurrent.add(first + "current_now");
        s.batteryCurrent.add(second + "current_now");
        s.batteryVoltage.add(first + "voltage_now");
        s.batteryVoltage.add(second + "voltage_now");
        f.content.put(first + "current_now", "0");
        f.content.put(second + "current_now", "-450000");
        f.content.put(first + "voltage_now", "0");
        f.content.put(second + "voltage_now", "4200000");
        assertTrue(ProfiledMetricsReader.read(s, f, 0).contains("__BATTERY_BLOCK__\n-450000 4200000 -\n"));
        f.content.remove(second + "current_now");
        assertTrue(ProfiledMetricsReader.read(s, f, 0).contains("__BATTERY_BLOCK__\n0 4200000 -\n"));
    }

    @Test public void profiledBatteryUeventFallbackUsesWholeFile() {
        FakeFiles f = new FakeFiles();
        ProfiledReadSpec.Spec s = new ProfiledReadSpec.Spec();
        String path = "/sys/class/power_supply/battery/uevent";
        s.batteryCurrent.add("/sys/class/power_supply/battery/current_now");
        s.batteryCurrent.add(path);
        s.batteryVoltage.add(path);
        f.content.put(path, "POWER_SUPPLY_TYPE=Battery\nPOWER_SUPPLY_CURRENT_NOW=-450000\nPOWER_SUPPLY_VOLTAGE_NOW=4123\n");
        assertTrue(ProfiledMetricsReader.read(s, f, 0).contains("__BATTERY_BLOCK__\n-450000 4123000 -\n"));
        String script = ProfiledMetricsScript.build(s, 0);
        assertTrue(script.contains("bat_uevent \"" + path + "\" POWER_SUPPLY_CURRENT_NOW"));
    }

    // ---- spec ----

    @Test
    public void specRoundTripsEveryMetric() {
        HardwarePathProfile p = profile(fullMetrics());
        ProfiledReadSpec.Spec s = ProfiledReadSpec.parse(p.readSpec());
        assertTrue(s.cpuStat);
        assertEquals(2, s.cpuFreq.get(0).size());
        assertEquals(1, s.cpuFreq.get(1).size());
        assertEquals(0, s.cpuFreq.get(2).size());
        assertEquals(1, s.gpuFreq.size());
        assertEquals(1, s.gpuLoad.size());
        assertEquals(1, s.cpuTemp.size());
        assertEquals(1, s.gpuTemp.size());
        assertEquals(1, s.batteryCurrent.size());
        assertEquals(1, s.batteryVoltage.size());
        assertEquals(1, s.batteryCapacity.size());
        assertEquals("cpufreq-cpu0", s.cooling.get(0).type);
        assertEquals("/sys/class/thermal/cooling_device0", s.cooling.get(0).dir);
    }

    @Test
    public void unsafeAndMalformedSpecEntriesAreDropped() {
        String raw = "GF:/etc/passwd;GF:/sys/../etc/shadow;GL:/sys/x'y;CT:/sys/ok/temp;CF99:/sys/cpu;CFx:/sys/a;"
                + "CD:bad:/data/local/tmp;BC:;ZZ:/sys/q;;nonsense;CS";
        ProfiledReadSpec.Spec s = ProfiledReadSpec.parse(raw);
        assertTrue(s.cpuStat);
        assertEquals(0, s.gpuFreq.size());
        assertEquals(0, s.gpuLoad.size());
        assertEquals(1, s.cpuTemp.size());
        assertEquals(0, s.cooling.size());
        assertEquals(0, s.batteryCurrent.size());
        for (List<String> perCore : s.cpuFreq) assertEquals(0, perCore.size());
    }

    @Test
    public void emptyProfileEncodesToAPlaceholderThatParsesToNothing() {
        HardwarePathProfile p = profile(new LinkedHashMap<String, List<HardwarePathProfile.Entry>>());
        assertEquals(ProfiledReadSpec.EMPTY, p.readSpec());
        assertEquals("BT", ProfiledReadSpec.encode(p, new MetricMask(MetricMask.BATTERY_TEMP)));
        assertEquals(ProfiledReadSpec.EMPTY, ProfiledReadSpec.encode(p, MetricMask.NONE));
        ProfiledReadSpec.Spec s = ProfiledReadSpec.parse(p.readSpec());
        assertFalse(s.cpuStat);
        assertEquals(0, s.gpuLoad.size());
    }

    @Test
    public void specNeverContainsSeparatorsInsidePaths() {
        String spec = profile(fullMetrics()).readSpec();
        assertFalse(spec.contains("\n"));
        assertFalse(spec.contains("\t"));
    }

    // ---- Java reader ----

    @Test
    public void readerProducesTheMarkersTheEngineParses() {
        FakeFiles files = device();
        String out = ProfiledMetricsReader.read(profile(fullMetrics()).readSpec(), files);

        String[] markers = {"__BATTERY_BLOCK__", "__PROC_STAT__", "__CPU_FREQ__", "__GPU_FREQ_BLOCK__",
                "__GPU_LOAD_BLOCK__", "__THERMAL_BLOCK__", "__COOLING_BLOCK__", "__MALI_BLOCK__", "__END__"};
        int last = -1;
        for (String marker : markers) {
            int at = out.indexOf(marker);
            assertTrue(marker, at > last);
            last = at;
        }

        // CPU frequencies: one line per core slot, in order, parsed by the engine's own parser.
        String cpuFreq = between(out, "__CPU_FREQ__\n", "__GPU_FREQ_BLOCK__").trim();
        assertEquals(3, cpuFreq.split("\n").length);
        double[] mhz = new double[CpuTopology.MAX_CORES];
        MonitoringEngine.parseCpuFrequencies(cpuFreq, mhz);
        assertEquals(1804.8, mhz[0], 0.01);
        assertEquals(1100.0, mhz[1], 0.01);
        assertEquals(-1.0, mhz[2], 0.0);

        // Battery: "current voltage capacity".
        MonitoringEngine.SysfsBatteryValues battery = MonitoringEngine.parseSysfsBatteryValues(
                between(out, "__BATTERY_BLOCK__\n", "__PROC_STAT__").trim());
        assertEquals(-450000, battery.currentMicroamps);
        assertEquals(4123000, battery.voltageMicrovolts);
        assertEquals(87, battery.batteryPercent);

        // GPU: frequency block and a load candidate the engine accepts.
        String gpuFreq = between(out, "__GPU_FREQ_BLOCK__\n", "__GPU_LOAD_BLOCK__").trim();
        String[] gpuParts = gpuFreq.split("\\s+");
        assertEquals(585.0, MonitoringEngine.parseGpuFrequencyMHz(gpuFreq, gpuParts[1]), 0.001);
        String load = MonitoringEngine.firstValidGpuLoadCandidate(
                between(out, "__GPU_LOAD_BLOCK__\n", "__THERMAL_BLOCK__"));
        assertEquals(25.0, MonitoringEngine.parseGpuLoadPercent(load), 0.001);

        Sample sample = new Sample();
        MonitoringEngine.parseThermalTemperatures(between(out, "__THERMAL_BLOCK__\n", "__COOLING_BLOCK__"), sample);
        assertEquals(45.0, sample.cpuTemperatureC, 0.001);
        assertEquals(52.0, sample.gpuTemperatureC, 0.001);

        MonitoringEngine.applyCoolingReading(between(out, "__COOLING_BLOCK__\n", "__MALI_BLOCK__"), sample);
        assertEquals(3, sample.cpuCoolingState);
        assertEquals(12, sample.cpuCoolingMaxState);

        // The CPU usage baseline sees the same /proc/stat text as before.
        double[] loads = new CpuUsageTracker().parse(between(out, "__PROC_STAT__\n", "__CPU_FREQ__").trim());
        assertEquals(-1.0, loads[0], 0.0);   // first sample only sets the baseline
    }

    @Test
    public void readerOnlyTouchesPathsTheProfileListsAndSkipsPrunedOnes() {
        FakeFiles files = device();
        // These exist on the device but are not in the profile (they were pruned).
        files.content.put("/sys/devices/system/cpu/cpu2/cpufreq/scaling_cur_freq", "1500000");
        files.content.put("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", "40 %");
        files.content.put("/sys/class/thermal/thermal_zone9/temp", "99000");

        ProfiledMetricsReader.read(profile(fullMetrics()).readSpec(), files);
        for (String path : files.reads) {
            assertFalse(path, path.contains("cpu2"));
            assertFalse(path, path.contains("gpu_busy_percentage"));
            assertFalse(path, path.contains("thermal_zone9"));
            assertTrue(path, ProbePaths.isSafe(path) || path.startsWith("/sys/"));
        }
        // No discovery: every read is one of the profile's own nodes (cooling devices read two files).
        java.util.Set<String> allowed = new java.util.HashSet<>();
        for (List<HardwarePathProfile.Entry> entries : fullMetrics().values()) {
            for (HardwarePathProfile.Entry entry : entries) {
                allowed.add(entry.path);
                allowed.add(entry.path + "/cur_state");
                allowed.add(entry.path + "/max_state");
            }
        }
        for (String path : files.reads) assertTrue(path, allowed.contains(path));
    }

    @Test
    public void firstUsableFrequencyWinsAndZeroFallsThrough() {
        FakeFiles files = device();
        files.content.put("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq", "0\n");
        files.content.put("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_cur_freq", "1700000\n");
        String out = ProfiledMetricsReader.read(profile(fullMetrics()).readSpec(), files);
        assertEquals("1700000", between(out, "__CPU_FREQ__\n", "__GPU_FREQ_BLOCK__").split("\n")[0]);
    }

    @Test
    public void unsupportedMetricsProduceEmptyBlocksSoTheEngineKeepsThemUnavailable() {
        Map<String, List<HardwarePathProfile.Entry>> m = new LinkedHashMap<>();
        m.put(HardwarePathProfile.CPU_USAGE, list(e("/proc/stat", -1, "")));   // only cpu usage survives
        String out = ProfiledMetricsReader.read(profile(m).readSpec(), device());

        assertEquals("", between(out, "__BATTERY_BLOCK__\n", "__PROC_STAT__").trim());
        assertEquals("", between(out, "__GPU_LOAD_BLOCK__\n", "__THERMAL_BLOCK__").trim());
        assertEquals("", between(out, "__THERMAL_BLOCK__\n", "__COOLING_BLOCK__").trim());

        double[] mhz = new double[CpuTopology.MAX_CORES];
        MonitoringEngine.parseCpuFrequencies(between(out, "__CPU_FREQ__\n", "__GPU_FREQ_BLOCK__").trim(), mhz);
        for (double v : mhz) assertEquals(-1.0, v, 0.0);

        String gpuFreq = between(out, "__GPU_FREQ_BLOCK__\n", "__GPU_LOAD_BLOCK__").trim();
        assertEquals(-1.0, MonitoringEngine.parseGpuFrequencyMHz(gpuFreq, "none"), 0.0);
        assertEquals("", MonitoringEngine.firstValidGpuLoadCandidate(
                between(out, "__GPU_LOAD_BLOCK__\n", "__THERMAL_BLOCK__")));
    }

    @Test
    public void aPathThatDiesAfterTheScanIsHandledSafely() {
        FakeFiles files = device();
        files.content.remove("/sys/class/kgsl/kgsl-3d0/gpubusy");           // vanished
        files.content.put("/sys/class/power_supply/battery/current_now", "Permission denied");
        String out = ProfiledMetricsReader.read(profile(fullMetrics()).readSpec(), files);
        assertEquals("", MonitoringEngine.firstValidGpuLoadCandidate(
                between(out, "__GPU_LOAD_BLOCK__\n", "__THERMAL_BLOCK__")));
        MonitoringEngine.SysfsBatteryValues battery = MonitoringEngine.parseSysfsBatteryValues(
                between(out, "__BATTERY_BLOCK__\n", "__PROC_STAT__").trim());
        assertFalse(battery.hasCurrent());
        assertTrue(battery.hasVoltage());   // voltage is independent of current
    }

    @Test
    public void temperatureLinesCarryTheZonePathTheyWereReadFrom() {
        String out = ProfiledMetricsReader.read(profile(fullMetrics()).readSpec(), device());
        String thermal = between(out, "__THERMAL_BLOCK__\n", "__COOLING_BLOCK__");
        assertTrue(thermal.contains("CPU 45000 /sys/class/thermal/thermal_zone0/temp\n"));
        assertTrue(thermal.contains("GPU 52000 /sys/class/thermal/thermal_zone1/temp\n"));
    }

    @Test
    public void scriptEmitsTheZonePathNextToEachTemperature() {
        String script = ProfiledMetricsScript.build(profile(fullMetrics()));
        assertTrue(script.contains("echo \"CPU $R\" '/sys/class/thermal/thermal_zone0/temp'"));
        assertTrue(script.contains("echo \"GPU $R\" '/sys/class/thermal/thermal_zone1/temp'"));
    }

    // ---- shell script ----

    @Test
    public void scriptOnlyReadsAndNeverWritesOrExecutesAnythingElse() {
        String script = ProfiledMetricsScript.build(profile(fullMetrics()));
        String withoutDevNull = script.replace("2>/dev/null", "");
        assertFalse("no output redirection to files", withoutDevNull.contains(">"));
        String[] forbidden = {"rm ", "mv ", "cp ", "dd ", "tee ", "chmod", "chown", "setprop", "settings ",
                "echo 0", "mount", "sysctl", "kill", "reboot", "su ", " | ", "`", "$("};
        for (String word : forbidden) assertFalse(word, script.contains(word));
        // The only command that reads a file by name is cat of /proc/stat.
        int cats = script.split("cat ", -1).length - 1;
        assertEquals(1, cats);
        assertTrue(script.contains("cat /proc/stat"));
    }

    @Test
    public void vendorFormatReaderIsOnlyIncludedWhenProfileRequiresIt() {
        ProfiledReadSpec.Spec scalar = new ProfiledReadSpec.Spec();
        scalar.gpuFreq.add(StockSensorExtras.KGSL_GPUCLK);
        String scalarScript = ProfiledMetricsScript.build(scalar, 0);
        assertFalse(scalarScript.contains("awk "));
        assertFalse(scalarScript.contains("gf_read"));
        assertFalse(scalarScript.contains(GpuFrequency.MTK_STATUS));

        ProfiledReadSpec.Spec structured = new ProfiledReadSpec.Spec();
        structured.gpuFreq.add(GpuFrequency.MTK_STATUS);
        String vendorScript = ProfiledMetricsScript.build(structured, 0);
        assertTrue(vendorScript.contains("gf_read '" + GpuFrequency.MTK_STATUS + "'"));
        assertTrue(vendorScript.contains("OutFreq:"));
        assertTrue(vendorScript.contains("awk "));
        assertFalse(vendorScript.contains("find "));
        assertFalse(vendorScript.contains("cat "));
        for (String forbidden : new String[]{"rm ", "mv ", "cp ", "dd ", "tee ", "chmod",
                "chown", "setprop", "settings ", "mount", "sysctl", "reboot", "su ", "`"}) {
            assertFalse(forbidden, vendorScript.contains(forbidden));
        }
    }

    @Test
    public void scriptReadsExactlyTheProfilesPaths() {
        String script = ProfiledMetricsScript.build(profile(fullMetrics()));
        assertTrue(script.contains("'/sys/class/kgsl/kgsl-3d0/gpubusy'"));
        assertTrue(script.contains("'/sys/class/devfreq/gpu0/cur_freq'"));
        assertTrue(script.contains("'/sys/class/thermal/cooling_device0/cur_state'"));
        assertFalse(script.contains("find "));
        assertFalse(script.contains("for z in"));
        assertFalse("no thermal zone cache", script.contains("onyx_thermal_cache"));
        assertTrue(script.contains("__END__"));
    }

    @Test
    public void scriptForAnEmptyProfileStillEmitsEveryMarker() {
        String script = ProfiledMetricsScript.build(
                profile(new LinkedHashMap<String, List<HardwarePathProfile.Entry>>()));
        for (String marker : new String[]{"__BATTERY_BLOCK__", "__PROC_STAT__", "__CPU_FREQ__",
                "__GPU_FREQ_BLOCK__", "__GPU_LOAD_BLOCK__", "__THERMAL_BLOCK__", "__COOLING_BLOCK__",
                "__MALI_BLOCK__", "__END__"}) {
            assertTrue(marker, script.contains(marker));
        }
        assertFalse(script.contains("cat "));
    }

    private static String between(String value, String start, String end) {
        int x = value.indexOf(start);
        if (x < 0) return "";
        x += start.length();
        int y = value.indexOf(end, x);
        return y < 0 ? value.substring(x) : value.substring(x, y);
    }
}
