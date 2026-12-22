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

public class MetricMaskTest {
    @Before
    public void pinCores() {
        CpuTopology.setCoreCountForTesting(2);
    }

    @After
    public void unpinCores() {
        CpuTopology.setCoreCountForTesting(0);
    }

    private static HardwarePathProfile.Entry e(String path, int slot, String label) {
        return new HardwarePathProfile.Entry(path, label, slot, "pass");
    }

    /** A profile where every metric has one usable path. */
    private static HardwarePathProfile fullProfile() {
        Map<String, List<HardwarePathProfile.Entry>> m = new LinkedHashMap<>();
        m.put(HardwarePathProfile.CPU_USAGE, Collections.singletonList(e("/proc/stat", -1, "")));
        m.put(HardwarePathProfile.CPU_FREQUENCY,
                Collections.singletonList(e("/sys/cpu0/freq", 0, "")));
        m.put(HardwarePathProfile.CPU_TEMPERATURE,
                Collections.singletonList(e("/sys/thermal/cpu", -1, "cpu")));
        m.put(HardwarePathProfile.GPU_FREQUENCY,
                Collections.singletonList(e("/sys/gpu/freq", -1, "")));
        m.put(HardwarePathProfile.GPU_LOAD,
                Collections.singletonList(e("/sys/gpu/load", -1, "")));
        m.put(HardwarePathProfile.GPU_TEMPERATURE,
                Collections.singletonList(e("/sys/thermal/gpu", -1, "gpu")));
        m.put(HardwarePathProfile.SOC_TEMPERATURE,
                Collections.singletonList(e("/sys/thermal/soc", -1, "soc_thermal")));
        m.put(HardwarePathProfile.POWER_CURRENT,
                Collections.singletonList(e("/sys/bat/current_now", -1, "")));
        m.put(HardwarePathProfile.POWER_VOLTAGE,
                Collections.singletonList(e("/sys/bat/voltage_now", -1, "")));
        m.put(HardwarePathProfile.POWER_CAPACITY,
                Collections.singletonList(e("/sys/bat/capacity", -1, "")));
        m.put(HardwarePathProfile.THERMAL_COOLING,
                Collections.singletonList(e("/sys/cooling/cdev0", -1, "cpu-cluster0")));
        return new HardwarePathProfile(1, "ROOT", "fp", 1L, true, m, null);
    }

    @Test
    public void fullMaskEncodesTheWholeProfile() {
        HardwarePathProfile p = fullProfile();
        assertEquals("BT;" + p.readSpec(), ProfiledReadSpec.encode(p, MetricMask.ALL));
    }

    @Test
    public void monitorDoesNotRequestSocUnlessAnotherConsumerNeedsIt() {
        assertEquals(MetricMask.ALL_BITS & ~MetricMask.SOC_TEMP, MetricMask.MONITOR.bits);
        ProfiledReadSpec.Spec monitor = ProfiledReadSpec.parse(
                ProfiledReadSpec.encode(fullProfile(), MetricMask.MONITOR));
        assertTrue(monitor.socTemp.isEmpty());
        assertEquals(1, monitor.cpuTemp.size());
        assertEquals(1, monitor.gpuTemp.size());
        assertFalse(MetricMask.MONITOR.or(MetricMask.NONE).has(MetricMask.SOC_TEMP));
        MetricMask recording = new MetricMask(MetricMask.SOC_TEMP);
        MetricMask overlay = MetricMask.forOverlayLayout(MetricMask.SOC_TEMP);
        for (MetricMask consumer : new MetricMask[]{recording, overlay}) {
            MetricMask union = MetricMask.MONITOR.or(consumer);
            assertTrue(union.has(MetricMask.SOC_TEMP));
            assertEquals(Collections.singletonList("/sys/thermal/soc"),
                    ProfiledReadSpec.parse(ProfiledReadSpec.encode(fullProfile(), union)).socTemp);
        }
        assertTrue(MetricMask.ALL.has(MetricMask.SOC_TEMP));
    }

    @Test
    public void emptyMaskEncodesNothingToRead() {
        assertEquals(ProfiledReadSpec.EMPTY,
                ProfiledReadSpec.encode(fullProfile(), MetricMask.NONE));
    }

    @Test
    public void metricsThatAreNotInTheProfileAnywayStillMeanNothingToRead() {
        // FPS, frame pacing and RAM are not sysfs nodes.
        MetricMask m = new MetricMask(
                MetricMask.FPS | MetricMask.FRAME_PACING | MetricMask.RAM);
        assertEquals(ProfiledReadSpec.EMPTY, ProfiledReadSpec.encode(fullProfile(), m));
    }

    @Test
    public void onlyEnabledMetricsAreEncoded() {
        MetricMask m = new MetricMask(MetricMask.GPU_USAGE | MetricMask.CPU_TEMP);
        ProfiledReadSpec.Spec spec =
                ProfiledReadSpec.parse(ProfiledReadSpec.encode(fullProfile(), m));
        assertEquals(Collections.singletonList("/sys/gpu/load"), spec.gpuLoad);
        assertEquals(Collections.singletonList("/sys/thermal/cpu"), spec.cpuTemp);
        assertFalse(spec.cpuStat);
        assertTrue(spec.gpuFreq.isEmpty());
        assertTrue(spec.gpuTemp.isEmpty());
        assertTrue(spec.batteryCurrent.isEmpty());
        assertTrue(spec.cooling.isEmpty());
        assertTrue(spec.cpuFreq.get(0).isEmpty());
    }

    @Test
    public void socMaskEncodesDedicatedAndFallbackSensors() {
        ProfiledReadSpec.Spec spec = ProfiledReadSpec.parse(ProfiledReadSpec.encode(
                fullProfile(), new MetricMask(MetricMask.SOC_TEMP)));
        assertEquals(Collections.singletonList("/sys/thermal/soc"), spec.socTemp);
        assertEquals(1, spec.cpuTemp.size());
        assertEquals(1, spec.gpuTemp.size());
        assertTrue(spec.batteryCurrent.isEmpty());
    }

    @Test
    public void powerNeedsCurrentAndVoltageButNotLevel() {
        ProfiledReadSpec.Spec spec = ProfiledReadSpec.parse(ProfiledReadSpec.encode(
                fullProfile(), new MetricMask(MetricMask.BATTERY_POWER)));
        assertEquals(1, spec.batteryCurrent.size());
        assertEquals(1, spec.batteryVoltage.size());
        assertTrue(spec.batteryCapacity.isEmpty());
    }

    @Test
    public void drainRateNeedsLevelOnly() {
        ProfiledReadSpec.Spec spec = ProfiledReadSpec.parse(ProfiledReadSpec.encode(
                fullProfile(), new MetricMask(MetricMask.BATTERY_DRAIN)));
        assertEquals(1, spec.batteryCapacity.size());
        assertTrue(spec.batteryCurrent.isEmpty());
        assertTrue(spec.batteryVoltage.isEmpty());
    }

    @Test
    public void encodingForAMaskDoesNotChangeTheProfile() {
        HardwarePathProfile p = fullProfile();
        String before = p.readSpec();
        ProfiledReadSpec.encode(p, MetricMask.NONE);
        assertEquals(before, p.readSpec());
        for (String metric : HardwarePathProfile.ALL_METRICS) assertTrue(p.has(metric));
    }

    @Test
    public void readerTouchesOnlyFilesOfEnabledMetrics() {
        final List<String> reads = Collections.synchronizedList(new ArrayList<String>());
        final Map<String, String> content = new HashMap<>();
        content.put("/sys/gpu/load", "42");
        ProfiledMetricsReader.Files files = new ProfiledMetricsReader.Files() {
            @Override
            public String firstLine(String path) {
                reads.add(path);
                String v = content.get(path);
                return v == null ? "" : v;
            }

            @Override
            public String whole(String path) {
                reads.add(path);
                return "";
            }
        };
        String spec = ProfiledReadSpec.encode(
                fullProfile(), new MetricMask(MetricMask.GPU_USAGE));
        String out = ProfiledMetricsReader.read(spec, files);
        assertEquals(Collections.singletonList("/sys/gpu/load"), reads);
        assertTrue(out.contains("42 /sys/gpu/load"));
    }

    @Test
    public void nothingToReadTouchesNoFile() {
        final List<String> reads = Collections.synchronizedList(new ArrayList<String>());
        ProfiledMetricsReader.Files files = new ProfiledMetricsReader.Files() {
            @Override
            public String firstLine(String path) {
                reads.add(path);
                return "";
            }

            @Override
            public String whole(String path) {
                reads.add(path);
                return "";
            }
        };
        String out = ProfiledMetricsReader.read(ProfiledReadSpec.EMPTY, files);
        assertTrue(reads.isEmpty());
        assertTrue(out.contains("__END__"));
    }

    @Test
    public void graphOnlyMaskKeepsAverageWithoutFullPacing() {
        MetricMask graph = MetricMask.forOverlayLayout(MetricMask.FRAME_PACING | MetricMask.FPS);
        assertTrue(graph.needsFrameData());
        assertTrue(graph.has(MetricMask.FRAME_TIME_AVERAGE));
        assertFalse(graph.has(MetricMask.FRAME_PACING));
        assertEquals(ProfiledReadSpec.EMPTY, ProfiledReadSpec.encode(fullProfile(), graph));
        Sample sample = new Sample();
        sample.averageFrameTimeMs = 8.3;
        sample.frameTimeStdDevMs = 2;
        sample.stutterCount = 1;
        sample.frameIntervalsMs.add(8.3);
        MonitoringEngine.applyMask(sample, graph);
        assertEquals(8.3, sample.averageFrameTimeMs, 0);
        assertEquals(-1, sample.frameTimeStdDevMs, 0);
        assertEquals(-1, sample.stutterCount);
        assertTrue(sample.frameIntervalsMs.isEmpty());
        assertTrue(graph.or(new MetricMask(MetricMask.FRAME_PACING)).has(MetricMask.FRAME_PACING));
    }

    @Test
    public void applyMaskReportsDisabledMetricsAsUnavailable() {
        Sample s = new Sample();
        s.fps = 60;
        s.fpsSource = "SF";
        s.averageFrameTimeMs = 16;
        s.currentMa = 500;
        s.voltage = 4.0;
        s.power = 2.0;
        s.battery = 80;
        s.temperatureC = 33;
        java.util.Arrays.fill(s.cpu, 50);
        s.gpuLoadPercent = 70;
        s.cpuTemperatureC = 45;
        s.ramUsagePercent = 60;

        MonitoringEngine.applyMask(s, new MetricMask(MetricMask.GPU_USAGE));

        assertEquals(-1, s.fps, 0);
        assertEquals(-1, s.averageFrameTimeMs, 0);
        assertEquals(-1, s.currentMa, 0);
        assertEquals(-1, s.voltage, 0);
        assertEquals(-1, s.power, 0);
        assertEquals(-1, s.battery);
        assertEquals(-1, s.temperatureC, 0);
        assertEquals(-1, s.cpu[0], 0);
        assertEquals(-1, s.cpuTemperatureC, 0);
        assertEquals(70, s.gpuLoadPercent, 0);
    }

    @Test
    public void powerKeepsCurrentAndVoltageEvenWhenTheirOwnFlagsAreOff() {
        Sample s = new Sample();
        s.currentMa = 500;
        s.voltage = 4.0;
        s.power = 2.0;
        MonitoringEngine.applyMask(s, new MetricMask(MetricMask.BATTERY_POWER));
        assertEquals(500, s.currentMa, 0);
        assertEquals(4.0, s.voltage, 0);
        assertEquals(2.0, s.power, 0);
    }

    @Test
    public void unionKeepsEverythingEitherConsumerNeeds() {
        MetricMask a = new MetricMask(MetricMask.RAM);
        MetricMask b = new MetricMask(MetricMask.FPS);
        MetricMask u = a.or(b);
        assertTrue(u.has(MetricMask.RAM));
        assertTrue(u.has(MetricMask.FPS));
        assertFalse(u.has(MetricMask.CPU_USAGE));
        assertTrue(u.needsFrameData());
    }

    @Test
    public void sectionNeedsMatchIndividualFlags() {
        MetricMask fpsRam = new MetricMask(MetricMask.FPS | MetricMask.RAM);
        assertFalse(fpsRam.needsSysfsMetrics());
        assertFalse(fpsRam.needsRootShellMetrics());

        MetricMask batTempOnly = new MetricMask(MetricMask.BATTERY_TEMP);
        assertTrue(batTempOnly.needsSysfsMetrics());
        assertTrue(batTempOnly.needsRootShellMetrics());

        MetricMask powerOnly = new MetricMask(MetricMask.BATTERY_POWER);
        assertTrue(powerOnly.needsBatterySysfs());
        assertTrue(powerOnly.needsBatteryCurrent());
        assertTrue(powerOnly.needsBatteryVoltage());
        assertFalse(powerOnly.needsBatteryLevel());

        MetricMask cpuOnly = new MetricMask(MetricMask.CPU_USAGE);
        assertTrue(cpuOnly.needsSysfsMetrics());
        assertTrue(cpuOnly.needsCpuUsage());
        assertFalse(cpuOnly.needsCpuFrequency());
        assertFalse(cpuOnly.needsGpuSysfs());
        assertFalse(cpuOnly.needsThermalSysfs());
        assertFalse(cpuOnly.needsCoolingSysfs());
    }

    @Test
    public void shizukuLegacyScriptOmitsUnmaskedSections() {
        String script = ShizukuShellService.buildMetricsShellScript(
                "", "", "", true, new MetricMask(MetricMask.CPU_USAGE));
        assertTrue(script.contains("cat /proc/stat;"));
        assertFalse(script.contains("/sys/class/power_supply"));
        assertFalse(script.contains("scaling_cur_freq"));
        assertFalse(script.contains("kgsl-3d0"));
        assertFalse(script.contains("thermal_zone"));
        assertFalse(script.contains("cooling_device"));
        assertTrue(script.contains("echo __END__;"));
    }

    @Test
    public void rootLegacyScriptOmitsUnmaskedSections() {
        String script = MonitoringEngine.buildRootLegacyScript(
                new MetricMask(MetricMask.GPU_TEMP), "", "", "", true, true);
        assertFalse(script.contains("/sys/class/power_supply/battery/temp"));
        assertFalse(script.contains("cat /proc/stat;"));
        assertFalse(script.contains("scaling_cur_freq"));
        assertFalse(script.contains("kgsl-3d0"));
        assertTrue(script.contains("thermal_zone"));
        assertTrue(script.contains("[ \"$K\" = \"CPU\" ]"));
        assertFalse(script.contains("cooling_device"));
        assertTrue(script.contains("echo __END__;"));
    }

}
