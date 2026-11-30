package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class HardwarePathScannerTest {
    private static final String STAT =
            "cpu  100 0 50 800 0 0 0 0 0 0\ncpu0 50 0 25 400 0 0 0 0 0 0\ncpu1 50 0 25 400 0 0 0 0 0 0\n";

    private final HardwarePathScanner scanner = new HardwarePathScanner(0, 3);

    @Before
    public void pinCoreCount() {
        CpuTopology.setCoreCountForTesting(2);
    }

    @After
    public void restoreCoreCount() {
        CpuTopology.setCoreCountForTesting(0);
    }

    private HardwarePathScanner.Result scan(FakePathReader reader, AtomicBoolean cancel) {
        return scanner.scan("ROOT", "fp", 1234L, reader, null, cancel, 20_000);
    }

    private HardwarePathScanner.Result scan(FakePathReader reader) {
        return scan(reader, new AtomicBoolean(false));
    }

    private static FakePathReader typicalDevice() {
        FakePathReader r = new FakePathReader();
        r.file("/proc/stat", STAT);
        r.file("/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq", "1804800");
        r.status("/sys/devices/system/cpu/cpu0/cpufreq/cpuinfo_cur_freq", PathReader.Status.DENIED);
        r.file("/sys/devices/system/cpu/cpu1/cpufreq/scaling_cur_freq", "1804800");
        r.dir("/sys/class/thermal", "thermal_zone0", "thermal_zone1", "thermal_zone2", "cooling_device0");
        r.file("/sys/class/thermal/thermal_zone0/type", "cpu-1-0-usr");
        r.file("/sys/class/thermal/thermal_zone0/temp", "45000");
        r.file("/sys/class/thermal/thermal_zone1/type", "gpuss-0");
        r.status("/sys/class/thermal/thermal_zone1/temp", PathReader.Status.DENIED);
        r.file("/sys/class/thermal/thermal_zone2/type", "battery");
        r.file("/sys/class/thermal/thermal_zone2/temp", "31000");
        r.file("/sys/class/thermal/cooling_device0/type", "cpufreq-cpu0");
        r.file("/sys/class/thermal/cooling_device0/cur_state", "0");
        r.file("/sys/class/thermal/cooling_device0/max_state", "12");
        r.dir("/sys/class/power_supply", "battery");
        r.file("/sys/class/power_supply/battery/type", "Battery");
        r.file("/sys/class/power_supply/battery/current_now", "-450000");
        r.file("/sys/class/power_supply/battery/voltage_now", "4123000");
        r.file("/sys/class/power_supply/battery/capacity", "87");
        return r;
    }

    // ---- only passing candidates are kept ----

    @Test
    public void keepsOnlyPassingPathsAndDropsDeadOnes() {
        HardwarePathScanner.Result result = scan(typicalDevice());
        assertEquals(HardwarePathScanner.Result.Kind.COMPLETED, result.kind);
        HardwarePathProfile p = result.profile;
        assertNotNull(p);

        assertEquals(1, p.entries(HardwarePathProfile.CPU_USAGE).size());
        // cpu0 keeps scaling_cur_freq only; cpu1 has one too.
        assertEquals(2, p.entries(HardwarePathProfile.CPU_FREQUENCY).size());
        for (HardwarePathProfile.Entry e : p.entries(HardwarePathProfile.CPU_FREQUENCY)) {
            assertTrue(e.path.endsWith("scaling_cur_freq"));
        }
        assertEquals("cpu-1-0-usr", p.entries(HardwarePathProfile.CPU_TEMPERATURE).get(0).label);
        assertFalse("denied GPU zone must be pruned", p.has(HardwarePathProfile.GPU_TEMPERATURE));
        assertEquals(1, p.entries(HardwarePathProfile.THERMAL_COOLING).size());
        assertTrue(p.has(HardwarePathProfile.POWER_CURRENT));
        assertTrue(p.has(HardwarePathProfile.POWER_VOLTAGE));
        assertTrue(p.has(HardwarePathProfile.POWER_CAPACITY));
    }

    @Test
    public void countsValidAndPrunedPerGroup() {
        HardwarePathProfile p = scan(typicalDevice()).profile;
        HardwarePathProfile.Counts thermal = p.summary(HardwarePathProfile.GROUP_THERMAL);
        assertEquals(2, thermal.valid);          // cpu zone + cooling device
        assertEquals(1, thermal.pruned);         // denied gpu zone
        HardwarePathProfile.Counts cpu = p.summary(HardwarePathProfile.GROUP_CPU);
        assertEquals(3, cpu.valid);              // /proc/stat + 2 scaling_cur_freq
        assertTrue(cpu.pruned >= 1);             // cpuinfo_cur_freq + the policy-less leftovers
        assertEquals(3, p.summary(HardwarePathProfile.GROUP_POWER).valid);
    }

    // ---- independent GPU metrics ----

    @Test
    public void deadGpuFrequencyDoesNotInvalidateLoad() {
        FakePathReader r = new FakePathReader();
        r.dir("/sys/class/devfreq", "gpu0");
        r.status("/sys/class/devfreq/gpu0/cur_freq", PathReader.Status.DENIED);
        r.file("/sys/class/devfreq/gpu0/load", "37");
        HardwarePathProfile p = scan(r).profile;
        assertFalse(p.has(HardwarePathProfile.GPU_FREQUENCY));
        assertTrue(p.has(HardwarePathProfile.GPU_LOAD));
        assertEquals("/sys/class/devfreq/gpu0/load", p.entries(HardwarePathProfile.GPU_LOAD).get(0).path);
    }

    @Test
    public void deadGpuLoadDoesNotInvalidateFrequency() {
        FakePathReader r = new FakePathReader();
        r.dir("/sys/class/devfreq", "gpu0");
        r.file("/sys/class/devfreq/gpu0/cur_freq", "585000000");
        r.status("/sys/class/devfreq/gpu0/load", PathReader.Status.ERROR);
        HardwarePathProfile p = scan(r).profile;
        assertTrue(p.has(HardwarePathProfile.GPU_FREQUENCY));
        assertFalse(p.has(HardwarePathProfile.GPU_LOAD));
    }

    // ---- zeros ----

    @Test
    public void zeroGpuLoadPassesImmediately() {
        FakePathReader r = new FakePathReader();
        r.file("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", "0 %");
        HardwarePathProfile p = scan(r).profile;
        HardwarePathProfile.Entry e = p.entries(HardwarePathProfile.GPU_LOAD).get(0);
        assertEquals(HardwarePathProfile.STATUS_PASS, e.status);
        assertEquals(1, r.reads("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage"));
    }

    @Test
    public void undecidableZeroIsRetriedThenKeptAsInconclusiveNotPruned() {
        FakePathReader r = new FakePathReader();
        r.file("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq", "0");
        HardwarePathScanner.Result result = scan(r);
        HardwarePathProfile p = result.profile;
        assertEquals(3, r.reads("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq"));
        HardwarePathProfile.Entry e = p.entries(HardwarePathProfile.GPU_FREQUENCY).get(0);
        assertEquals(HardwarePathProfile.STATUS_INCONCLUSIVE, e.status);
        assertEquals(1, p.summary(HardwarePathProfile.GROUP_GPU).inconclusive);
    }

    @Test
    public void passingEntriesAreOrderedBeforeInconclusiveOnes() {
        FakePathReader r = new FakePathReader();
        r.file("/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq", "0");      // inconclusive, registered first
        r.file("/sys/class/kgsl/kgsl-3d0/gpuclk", "585000000");        // passes, registered second
        HardwarePathProfile p = scan(r).profile;
        assertEquals("/sys/class/kgsl/kgsl-3d0/gpuclk", p.entries(HardwarePathProfile.GPU_FREQUENCY).get(0).path);
        assertEquals(HardwarePathProfile.STATUS_INCONCLUSIVE,
                p.entries(HardwarePathProfile.GPU_FREQUENCY).get(1).status);
    }

    // ---- completed-but-empty vs interrupted ----

    @Test
    public void completedScanWithNothingUsableStillReturnsAProfile() {
        HardwarePathScanner.Result result = scan(new FakePathReader());
        assertEquals(HardwarePathScanner.Result.Kind.COMPLETED, result.kind);
        assertNotNull(result.profile);
        assertTrue(result.profile.scanCompleted);
        for (String metric : HardwarePathProfile.ALL_METRICS) {
            assertFalse(metric, result.profile.has(metric));
        }
    }

    @Test
    public void cancelledScanReturnsNoProfile() {
        final AtomicBoolean cancel = new AtomicBoolean(false);
        FakePathReader r = typicalDevice();
        r.onFirstRead = new Runnable() {
            @Override
            public void run() {
                cancel.set(true);
            }
        };
        HardwarePathScanner.Result result = scan(r, cancel);
        assertEquals(HardwarePathScanner.Result.Kind.CANCELLED, result.kind);
        assertNull(result.profile);
        assertTrue("reader is always released", r.closed);
    }

    @Test
    public void brokenReaderFailsTheScanWithoutAProfile() {
        FakePathReader r = typicalDevice();
        r.broken = true;
        HardwarePathScanner.Result result = scan(r);
        assertEquals(HardwarePathScanner.Result.Kind.FAILED, result.kind);
        assertNull(result.profile);
    }

    @Test
    public void readerThatBreaksMidScanFailsTheScan() {
        final FakePathReader base = typicalDevice();
        FakePathReader flaky = new FakePathReader() {
            @Override
            public Result read(String path) {
                if (readLog.size() > 12) broken = true;   // dies after enumeration
                return super.read(path);
            }
        };
        flaky.files.putAll(base.files);
        flaky.dirs.putAll(base.dirs);
        HardwarePathScanner.Result result = scan(flaky);
        assertEquals(HardwarePathScanner.Result.Kind.FAILED, result.kind);
        assertNull(result.profile);
    }

    @Test
    public void slowScanIsStoppedByTheDeadline() {
        FakePathReader r = typicalDevice();
        r.readDelayMs = 40;
        HardwarePathScanner.Result result = new HardwarePathScanner(0, 3)
                .scan("ROOT", "fp", 1L, r, null, new AtomicBoolean(false), 150);
        assertEquals(HardwarePathScanner.Result.Kind.FAILED, result.kind);
        assertNull(result.profile);
    }

    // ---- read-only guarantee ----

    @Test
    public void scannerOnlyEverAsksToReadSafePaths() {
        FakePathReader r = typicalDevice();
        scan(r);
        assertFalse(r.readLog.isEmpty());
        for (String path : r.readLog) {
            assertTrue(path, ProbePaths.isSafe(path));
        }
        for (String dir : r.listLog) {
            assertTrue(dir, dir.startsWith("/sys/"));
        }
    }

    @Test
    public void progressIsReportedUpToTheTotal() {
        final int[] last = new int[2];
        scanner.scan("ROOT", "fp", 1L, typicalDevice(), new HardwarePathScanner.Progress() {
            @Override
            public void onProgress(int done, int total) {
                if (total > 0) {
                    last[0] = Math.max(last[0], done);
                    last[1] = total;
                }
            }
        }, new AtomicBoolean(false), 20_000);
        assertTrue(last[1] > 0);
        assertEquals(last[1], last[0]);
    }

    @Test
    public void multiThreadedReaderGivesTheSameProfile() {
        FakePathReader serial = typicalDevice();
        FakePathReader parallel = typicalDevice();
        parallel.concurrency = 4;
        HardwarePathProfile a = scan(serial).profile;
        HardwarePathProfile b = scan(parallel).profile;
        for (String metric : HardwarePathProfile.ALL_METRICS) {
            assertEquals(metric, a.entries(metric).size(), b.entries(metric).size());
        }
        assertEquals(HardwareProfileCodec.encode(a).replace("1234", "t"),
                HardwareProfileCodec.encode(b).replace("1234", "t"));
    }

    @Test
    public void expandedVendorLocationsAreCandidates() {
        FakePathReader r = new FakePathReader();
        r.file("/sys/kernel/gpu/gpu_clock", "848");                    // Exynos MHz, read as MHz by the engine
        r.file("/sys/kernel/gpu/gpu_busy", "42");                      // Exynos load
        r.file("/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", "17 %");
        HardwarePathProfile p = scan(r).profile;
        assertTrue(p.has(HardwarePathProfile.GPU_LOAD));
        assertEquals(2, p.entries(HardwarePathProfile.GPU_LOAD).size());
        // The engine reads Exynos gpu_clock as MHz (848 MHz), so it is now kept.
        assertTrue("Exynos gpu_clock is read as MHz and must be kept",
                p.has(HardwarePathProfile.GPU_FREQUENCY));
        assertTrue(hasPath(p, HardwarePathProfile.GPU_FREQUENCY, "/sys/kernel/gpu/gpu_clock"));
    }

    // ---- parity with the built-in discovery (find over /sys/devices) ----

    private static boolean hasPath(HardwarePathProfile p, String metric, String path) {
        for (HardwarePathProfile.Entry e : p.entries(metric)) {
            if (e.path.equals(path)) return true;
        }
        return false;
    }

    @Test
    public void maliDirectoryBelowSocIsOffered() {
        FakePathReader r = new FakePathReader();
        r.dir("/sys/devices", "platform", "system");
        r.dir("/sys/devices/platform", "soc");
        r.dir("/sys/devices/platform/soc", "13000000.mali", "uevent");
        r.dir("/sys/devices/platform/soc/13000000.mali", "devfreq", "uevent");
        r.file("/sys/devices/platform/soc/13000000.mali/devfreq/cur_freq", "700000000");
        r.file("/sys/devices/platform/soc/13000000.mali/devfreq/load", "55");
        HardwarePathProfile p = scan(r).profile;
        assertTrue(hasPath(p, HardwarePathProfile.GPU_FREQUENCY,
                "/sys/devices/platform/soc/13000000.mali/devfreq/cur_freq"));
        assertTrue(hasPath(p, HardwarePathProfile.GPU_LOAD,
                "/sys/devices/platform/soc/13000000.mali/devfreq/load"));
    }

    @Test
    public void deepDevfreqChildNamedForTheGpuIsOffered() {
        FakePathReader r = new FakePathReader();
        r.dir("/sys/devices", "platform");
        r.dir("/sys/devices/platform", "soc");
        r.dir("/sys/devices/platform/soc", "foo1");
        r.dir("/sys/devices/platform/soc/foo1", "devfreq");
        r.dir("/sys/devices/platform/soc/foo1/devfreq", "gpu-core", "bus-core");
        r.file("/sys/devices/platform/soc/foo1/devfreq/gpu-core/cur_freq", "585000000");
        r.file("/sys/devices/platform/soc/foo1/devfreq/bus-core/cur_freq", "400000000");
        HardwarePathProfile p = scan(r).profile;
        assertTrue(hasPath(p, HardwarePathProfile.GPU_FREQUENCY,
                "/sys/devices/platform/soc/foo1/devfreq/gpu-core/cur_freq"));
        assertFalse("a non-GPU devfreq device must not be offered",
                hasPath(p, HardwarePathProfile.GPU_FREQUENCY,
                        "/sys/devices/platform/soc/foo1/devfreq/bus-core/cur_freq"));
    }

    @Test
    public void kgslBelowAnySocChildIsOffered() {
        FakePathReader r = new FakePathReader();
        r.dir("/sys/devices/platform/soc", "abc123", "other9");
        r.dir("/sys/devices/platform/soc/abc123/kgsl", "kgsl-3d0");
        r.file("/sys/devices/platform/soc/abc123/kgsl/kgsl-3d0/gpubusy", "250 1000");
        HardwarePathProfile p = scan(r).profile;
        assertTrue(hasPath(p, HardwarePathProfile.GPU_LOAD,
                "/sys/devices/platform/soc/abc123/kgsl/kgsl-3d0/gpubusy"));
    }

    @Test
    public void deviceWalkIsBoundedAndSkipsSymlinkLoops() {
        FakePathReader r = new FakePathReader();
        r.dir("/sys/devices", "platform");
        r.dir("/sys/devices/platform", "loop1");
        // A directory that lists itself forever: the walk must still end.
        r.dir("/sys/devices/platform/loop1", "loop1", "subsystem");
        for (int depth = 0; depth < 12; depth++) {
            StringBuilder path = new StringBuilder("/sys/devices/platform");
            for (int i = 0; i <= depth; i++) path.append("/loop1");
            r.dir(path.toString(), "loop1", "subsystem");
        }
        assertEquals(HardwarePathScanner.Result.Kind.COMPLETED, scan(r).kind);
        assertTrue(r.listLog.size() < 5000);
        for (String dir : r.listLog) {
            assertFalse(dir, dir.endsWith("/subsystem"));
        }
    }

    @Test
    public void zoneClassificationMatchesStockWhereStockDecides() {
        // Stock checks "cpu" first, then "gpu".
        assertEquals("CPU", SensorCandidateRegistry.classifyZone("gpu-cpu-shared"));
        assertEquals("GPU", SensorCandidateRegistry.classifyZone("gpu-big"));
        assertEquals("GPU", SensorCandidateRegistry.classifyZone("gpuss-little"));
        // Zones stock ignores can still be offered through the wider vocabulary.
        assertEquals("CPU", SensorCandidateRegistry.classifyZone("kryo-gold"));
        assertEquals("GPU", SensorCandidateRegistry.classifyZone("mali-top"));
    }

    @Test
    public void zonesAreClassifiedForCpuAndGpuOnly() {
        assertEquals("CPU", SensorCandidateRegistry.classifyZone("cpuss-0-usr"));
        assertEquals("CPU", SensorCandidateRegistry.classifyZone("BIG"));
        assertEquals("CPU", SensorCandidateRegistry.classifyZone("LITTLE"));
        assertEquals("GPU", SensorCandidateRegistry.classifyZone("gpuss-1"));
        assertEquals("GPU", SensorCandidateRegistry.classifyZone("G3D"));
        assertEquals("", SensorCandidateRegistry.classifyZone("battery"));
        assertEquals("", SensorCandidateRegistry.classifyZone("skin-therm"));
        assertEquals("", SensorCandidateRegistry.classifyZone(null));
    }

    @Test
    public void naturalSortPutsZone2BeforeZone10() {
        java.util.List<String> sorted = SensorCandidateRegistry.sorted(
                java.util.Arrays.asList("thermal_zone10", "thermal_zone2", "thermal_zone1"));
        assertEquals("thermal_zone1", sorted.get(0));
        assertEquals("thermal_zone2", sorted.get(1));
        assertEquals("thermal_zone10", sorted.get(2));
    }
}