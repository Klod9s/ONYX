package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.Test;

/**
 * Mirrors a real SHIZUKU scan (Power 0/8 all "Permission denied", CPU 17/16,
 * GPU 1/12, Thermal 58/0) and pins the reason breakdown in the result dialog.
 */
public class HardwareScanPruneReasonsTest {

    private final List<SensorCandidateRegistry.Candidate> candidates = new ArrayList<>();
    private final List<SensorPathValidators.Outcome> outcomes = new ArrayList<>();

    private void add(String metric, SensorPathValidators.Verdict verdict, String reason, int n) {
        for (int i = 0; i < n; i++) {
            candidates.add(new SensorCandidateRegistry.Candidate(
                    metric, "/sys/test/node" + candidates.size(), "", -1));
            outcomes.add(new SensorPathValidators.Outcome(verdict, reason));
        }
    }

    private SensorPathValidators.Outcome[] outcomesArray() {
        return outcomes.toArray(new SensorPathValidators.Outcome[0]);
    }

    private HardwarePathProfile profile() {
        return HardwarePathScanner.buildProfile("SHIZUKU", "fp", 0L, candidates, outcomesArray());
    }

    @Test
    public void shizukuDeviceScenarioSaysWhyPowerWasPruned() {
        add(HardwarePathProfile.POWER_CURRENT, SensorPathValidators.Verdict.FAIL, "permission denied", 4);
        add(HardwarePathProfile.POWER_VOLTAGE, SensorPathValidators.Verdict.FAIL, "permission denied", 2);
        add(HardwarePathProfile.POWER_CAPACITY, SensorPathValidators.Verdict.FAIL, "permission denied", 2);
        add(HardwarePathProfile.CPU_USAGE, SensorPathValidators.Verdict.PASS, "", 1);
        add(HardwarePathProfile.CPU_FREQUENCY, SensorPathValidators.Verdict.PASS, "", 16);
        add(HardwarePathProfile.CPU_FREQUENCY, SensorPathValidators.Verdict.FAIL, "missing", 16);
        add(HardwarePathProfile.GPU_FREQUENCY, SensorPathValidators.Verdict.PASS, "", 1);
        add(HardwarePathProfile.GPU_FREQUENCY, SensorPathValidators.Verdict.FAIL, "missing", 8);
        add(HardwarePathProfile.GPU_LOAD, SensorPathValidators.Verdict.FAIL, "missing", 4);
        add(HardwarePathProfile.CPU_TEMPERATURE, SensorPathValidators.Verdict.PASS, "", 30);
        add(HardwarePathProfile.GPU_TEMPERATURE, SensorPathValidators.Verdict.PASS, "", 8);
        add(HardwarePathProfile.THERMAL_COOLING, SensorPathValidators.Verdict.PASS, "", 20);

        HardwarePathProfile p = profile();
        assertEquals(0, p.summary(HardwarePathProfile.GROUP_POWER).valid);
        assertEquals(8, p.summary(HardwarePathProfile.GROUP_POWER).pruned);
        assertEquals(58, p.summary(HardwarePathProfile.GROUP_THERMAL).valid);

        String text = HardwareScanSummary.format(p,
                HardwarePathScanner.pruneReasons(candidates, outcomesArray()));
        assertTrue(text.contains("Thermal: 58 valid, 0 pruned"));
        assertTrue(text.contains("CPU: 17 valid, 16 pruned (16 missing)"));
        assertTrue(text.contains("GPU: 1 valid, 12 pruned (12 missing)"));
        assertTrue(text.contains("Power: 0 valid, 8 pruned (8 permission denied)"));
        assertFalse("groups without pruning get no parentheses",
                text.substring(text.indexOf("Thermal"), text.indexOf("CPU")).contains("("));
    }

    @Test
    public void mixedReasonsAreListedBiggestFirst() {
        add(HardwarePathProfile.POWER_CURRENT, SensorPathValidators.Verdict.FAIL, "permission denied", 6);
        add(HardwarePathProfile.POWER_VOLTAGE, SensorPathValidators.Verdict.FAIL, "missing", 2);
        String text = HardwareScanSummary.format(profile(),
                HardwarePathScanner.pruneReasons(candidates, outcomesArray()));
        assertTrue(text.contains("Power: 0 valid, 8 pruned (6 permission denied, 2 missing)"));
    }

    @Test
    public void measuredOutOfRangeReasonsCollapseIntoOneBucket() {
        add(HardwarePathProfile.GPU_FREQUENCY, SensorPathValidators.Verdict.FAIL, "out of range 999.0 MHz", 1);
        add(HardwarePathProfile.GPU_FREQUENCY, SensorPathValidators.Verdict.FAIL, "out of range 12.0 MHz", 1);
        Map<String, Map<String, Integer>> reasons =
                HardwarePathScanner.pruneReasons(candidates, outcomesArray());
        assertEquals(Integer.valueOf(2), reasons.get(HardwarePathProfile.GROUP_GPU).get("out of range"));
    }

    @Test
    public void undecidedNodesStillShowAfterTheReasons() {
        add(HardwarePathProfile.GPU_FREQUENCY, SensorPathValidators.Verdict.FAIL, "missing", 5);
        add(HardwarePathProfile.GPU_FREQUENCY, SensorPathValidators.Verdict.INCONCLUSIVE, "zero reading", 1);
        String text = HardwareScanSummary.format(profile(),
                HardwarePathScanner.pruneReasons(candidates, outcomesArray()));
        assertTrue(text.contains("GPU: 0 valid, 5 pruned (5 missing), 1 kept (could not be judged)"));
    }

    @Test
    public void withoutReasonsTheTextIsUnchanged() {
        add(HardwarePathProfile.POWER_CURRENT, SensorPathValidators.Verdict.FAIL, "permission denied", 8);
        HardwarePathProfile p = profile();
        assertEquals(HardwareScanSummary.format(p), HardwareScanSummary.format(p, null));
    }
}