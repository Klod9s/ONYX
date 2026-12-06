package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SensorPathValidatorsTest {
    private static final String DEVFREQ = "/sys/class/devfreq/3d00000.qcom,kgsl-3d0/cur_freq";
    private static final String KGSL_BUSY = "/sys/class/kgsl/kgsl-3d0/gpubusy";
    private static final String KGSL_PERCENT = "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage";

    private static SensorPathValidators.Verdict verdict(String metric, String path, String text) {
        return SensorPathValidators.validate(metric, path, PathReader.Result.ok(text)).verdict;
    }

    private static SensorPathValidators.Verdict verdict(String metric, PathReader.Status status) {
        return SensorPathValidators.validate(metric, "/sys/x", PathReader.Result.of(status)).verdict;
    }

    // ---- readable valid paths ----

    @Test
    public void validReadingsPass() {
        assertEquals(SensorPathValidators.Verdict.PASS,
                verdict(HardwarePathProfile.CPU_FREQUENCY, "/sys/x", "1804800\n"));
        assertEquals(SensorPathValidators.Verdict.PASS,
                verdict(HardwarePathProfile.GPU_FREQUENCY, DEVFREQ, "585000000\n"));
        assertEquals(SensorPathValidators.Verdict.PASS,
                verdict(HardwarePathProfile.CPU_TEMPERATURE, "/sys/x", "45000\n"));
        assertEquals(SensorPathValidators.Verdict.PASS,
                verdict(HardwarePathProfile.GPU_TEMPERATURE, "/sys/x", "52500"));
        assertEquals(SensorPathValidators.Verdict.PASS,
                verdict(HardwarePathProfile.POWER_CURRENT, "/sys/x", "-450000"));
        assertEquals(SensorPathValidators.Verdict.PASS,
                verdict(HardwarePathProfile.POWER_VOLTAGE, "/sys/x", "4123000"));
        assertEquals(SensorPathValidators.Verdict.PASS,
                verdict(HardwarePathProfile.POWER_CAPACITY, "/sys/x", "87"));
    }

    // ---- unreadable / permission / empty / malformed ----

    @Test
    public void unreadableStatusesFailForEveryMetric() {
        for (String metric : HardwarePathProfile.ALL_METRICS) {
            if (metric.equals(HardwarePathProfile.THERMAL_COOLING)) continue;
            assertEquals(metric, SensorPathValidators.Verdict.FAIL,
                    verdict(metric, PathReader.Status.DENIED));
            assertEquals(metric, SensorPathValidators.Verdict.FAIL,
                    verdict(metric, PathReader.Status.MISSING));
            assertEquals(metric, SensorPathValidators.Verdict.FAIL,
                    verdict(metric, PathReader.Status.ERROR));
            assertEquals(metric, SensorPathValidators.Verdict.FAIL,
                    verdict(metric, PathReader.Status.TIMEOUT));
            assertEquals(metric, SensorPathValidators.Verdict.FAIL,
                    verdict(metric, PathReader.Status.EMPTY));
        }
    }

    @Test
    public void permissionErrorTextIsRejectedEvenWhenReadSucceeded() {
        SensorPathValidators.Outcome outcome = SensorPathValidators.validate(
                HardwarePathProfile.CPU_FREQUENCY, "/sys/x",
                PathReader.Result.ok("cat: /sys/x: Permission denied"));
        assertEquals(SensorPathValidators.Verdict.FAIL, outcome.verdict);
        assertEquals("error text", outcome.reason);
    }

    @Test
    public void emptyAndWhitespaceOutputFails() {
        assertEquals(SensorPathValidators.Verdict.FAIL,
                verdict(HardwarePathProfile.CPU_FREQUENCY, "/sys/x", ""));
        assertEquals(SensorPathValidators.Verdict.FAIL,
                verdict(HardwarePathProfile.GPU_LOAD, KGSL_PERCENT, "   \n"));
    }

    @Test
    public void malformedAndNonNumericValuesFail() {
        String[] bad = {"abc", "12abc", "1.5e9", "1800000 1800000", "--5", "0x1F", "N/A", "-"};
        for (String value : bad) {
            assertEquals(value, SensorPathValidators.Verdict.FAIL,
                    verdict(HardwarePathProfile.CPU_FREQUENCY, "/sys/x", value));
            assertEquals(value, SensorPathValidators.Verdict.FAIL,
                    verdict(HardwarePathProfile.POWER_CURRENT, "/sys/x", value));
        }
        assertEquals(SensorPathValidators.Verdict.FAIL,
                verdict(HardwarePathProfile.GPU_LOAD, KGSL_PERCENT, "busy"));
    }

    // ---- sentinels ----

    @Test
    public void errorSentinelValuesFail() {
        String[] sentinels = {"-2147483648", "2147483647", "4294967295", "-274000", "-273150"};
        for (String value : sentinels) {
            assertEquals(value, SensorPathValidators.Verdict.FAIL,
                    verdict(HardwarePathProfile.CPU_TEMPERATURE, "/sys/x", value));
            assertEquals(value, SensorPathValidators.Verdict.FAIL,
                    verdict(HardwarePathProfile.POWER_CURRENT, "/sys/x", value));
        }
    }

    // ---- legitimate zeros ----

    @Test
    public void zeroGpuLoadIsAValidReading() {
        assertEquals(SensorPathValidators.Verdict.PASS, verdict(HardwarePathProfile.GPU_LOAD, KGSL_PERCENT, "0 %"));
        assertEquals(SensorPathValidators.Verdict.PASS, verdict(HardwarePathProfile.GPU_LOAD, KGSL_PERCENT, "0"));
        assertEquals(SensorPathValidators.Verdict.PASS, verdict(HardwarePathProfile.GPU_LOAD, KGSL_BUSY, "0 1000"));
    }

    @Test
    public void zeroCapacityIsValid() {
        assertEquals(SensorPathValidators.Verdict.PASS, verdict(HardwarePathProfile.POWER_CAPACITY, "/sys/x", "0"));
    }

    @Test
    public void zeroFrequencyTemperatureAndCurrentAreKeptNotPruned() {
        assertEquals(SensorPathValidators.Verdict.INCONCLUSIVE, verdict(HardwarePathProfile.CPU_FREQUENCY, "/sys/x", "0"));
        assertEquals(SensorPathValidators.Verdict.INCONCLUSIVE, verdict(HardwarePathProfile.GPU_FREQUENCY, DEVFREQ, "0"));
        assertEquals(SensorPathValidators.Verdict.INCONCLUSIVE, verdict(HardwarePathProfile.CPU_TEMPERATURE, "/sys/x", "0"));
        assertEquals(SensorPathValidators.Verdict.INCONCLUSIVE, verdict(HardwarePathProfile.POWER_CURRENT, "/sys/x", "0"));
    }

    @Test
    public void emptyGpuBusyWindowIsUndecidedNotFailed() {
        assertEquals(SensorPathValidators.Verdict.INCONCLUSIVE, verdict(HardwarePathProfile.GPU_LOAD, KGSL_BUSY, "0 0"));
    }

    // ---- metric-specific bounds ----

    @Test
    public void boundsAreMetricSpecific() {
        // 12 kHz is not a CPU frequency; 100 GHz is not either.
        assertEquals(SensorPathValidators.Verdict.FAIL, verdict(HardwarePathProfile.CPU_FREQUENCY, "/sys/x", "12"));
        assertEquals(SensorPathValidators.Verdict.FAIL, verdict(HardwarePathProfile.CPU_FREQUENCY, "/sys/x", "100000000"));
        // GPU frequency that the engine would show as 0.8 MHz is rejected.
        assertEquals(SensorPathValidators.Verdict.FAIL, verdict(HardwarePathProfile.GPU_FREQUENCY, "/sys/clock", "800"));
        // Temperatures: raw degrees (45), and above 150 C.
        assertEquals(SensorPathValidators.Verdict.FAIL, verdict(HardwarePathProfile.CPU_TEMPERATURE, "/sys/x", "45"));
        assertEquals(SensorPathValidators.Verdict.FAIL, verdict(HardwarePathProfile.CPU_TEMPERATURE, "/sys/x", "200000"));
        assertEquals(SensorPathValidators.Verdict.FAIL, verdict(HardwarePathProfile.CPU_TEMPERATURE, "/sys/x", "-5000"));
        // Load above 100 %.
        assertEquals(SensorPathValidators.Verdict.FAIL, verdict(HardwarePathProfile.GPU_LOAD, KGSL_PERCENT, "150"));
        // Plausible millivolt readings are normalized before power calculation.
        assertEquals(SensorPathValidators.Verdict.PASS, verdict(HardwarePathProfile.POWER_VOLTAGE, "/sys/x", "4123"));
        assertEquals(SensorPathValidators.Verdict.FAIL, verdict(HardwarePathProfile.POWER_VOLTAGE, "/sys/x", "0"));
        // Capacity above 100.
        assertEquals(SensorPathValidators.Verdict.FAIL, verdict(HardwarePathProfile.POWER_CAPACITY, "/sys/x", "101"));
        // Absurd current.
        assertEquals(SensorPathValidators.Verdict.FAIL, verdict(HardwarePathProfile.POWER_CURRENT, "/sys/x", "900000000"));
    }

    // ---- cpu usage ----

    @Test
    public void cpuUsageNeedsPerCoreCounters() {
        String stat = "cpu  100 0 50 800 0 0 0 0 0 0\ncpu0 50 0 25 400 0 0 0 0 0 0\ncpu1 50 0 25 400 0 0 0 0 0 0\n";
        assertEquals(SensorPathValidators.Verdict.PASS, verdict(HardwarePathProfile.CPU_USAGE, "/proc/stat", stat));
        assertEquals(SensorPathValidators.Verdict.FAIL, verdict(HardwarePathProfile.CPU_USAGE, "/proc/stat",
                "cpu  100 0 50 800 0 0 0 0 0 0\n"));
        assertEquals(SensorPathValidators.Verdict.FAIL, verdict(HardwarePathProfile.CPU_USAGE, "/proc/stat", "garbage"));
    }

    // ---- cooling devices ----

    @Test
    public void coolingDeviceNeedsNumericStatesInRange() {
        assertEquals(SensorPathValidators.Verdict.PASS, SensorPathValidators.validateCooling("cpu-cluster0",
                PathReader.Result.ok("0\n"), PathReader.Result.ok("10\n")).verdict);
        assertEquals(SensorPathValidators.Verdict.FAIL, SensorPathValidators.validateCooling("cpu-cluster0",
                PathReader.Result.ok("x"), PathReader.Result.ok("10")).verdict);
        assertEquals(SensorPathValidators.Verdict.FAIL, SensorPathValidators.validateCooling("cpu-cluster0",
                PathReader.Result.of(PathReader.Status.DENIED), PathReader.Result.ok("10")).verdict);
        assertEquals(SensorPathValidators.Verdict.FAIL, SensorPathValidators.validateCooling("cpu-cluster0",
                PathReader.Result.ok("11"), PathReader.Result.ok("10")).verdict);
    }

    // ---- path safety (read-only guarantee) ----

    @Test
    public void onlyPlainSysPathsAndProcStatAreAccepted() {
        assertTrue(ProbePaths.isSafe("/proc/stat"));
        assertTrue(ProbePaths.isSafe("/sys/devices/platform/soc:gpu/devfreq/cur_freq"));
        assertFalse(ProbePaths.isSafe("/proc/meminfo"));
        assertFalse(ProbePaths.isSafe("/data/local/tmp/x"));
        assertFalse(ProbePaths.isSafe("/sys/../etc/passwd"));
        assertFalse(ProbePaths.isSafe("/sys/class/thermal/x; rm -rf /"));
        assertFalse(ProbePaths.isSafe("/sys/class/thermal/x'y"));
        assertFalse(ProbePaths.isSafe("/sys/class/thermal/$(id)"));
        assertFalse(ProbePaths.isSafe("/sys/a b"));
        assertFalse(ProbePaths.isSafe(null));
    }
}
