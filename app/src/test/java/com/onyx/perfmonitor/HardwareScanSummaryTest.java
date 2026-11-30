package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.Test;

public class HardwareScanSummaryTest {

    private static HardwarePathProfile profile() {
        Map<String, HardwarePathProfile.Counts> summary = new LinkedHashMap<>();
        summary.put("Thermal", new HardwarePathProfile.Counts(6, 11, 0));
        summary.put("CPU", new HardwarePathProfile.Counts(9, 4, 0));
        summary.put("GPU", new HardwarePathProfile.Counts(2, 5, 1));
        summary.put("Power", new HardwarePathProfile.Counts(3, 2, 0));
        return new HardwarePathProfile(1, "ROOT", "fp", 1700000000000L, true, null, summary);
    }

    @Test
    public void dialogListsThermalCpuGpuAndPowerCounts() {
        String text = HardwareScanSummary.format(profile());
        assertTrue(text.contains("Thermal: 6 valid, 11 pruned"));
        assertTrue(text.contains("CPU: 9 valid, 4 pruned"));
        assertTrue(text.contains("GPU: 2 valid, 5 pruned, 1 kept (could not be judged)"));
        assertTrue(text.contains("Power: 3 valid, 2 pruned"));
        assertFalse("groups without undecided nodes do not mention them",
                text.substring(0, text.indexOf("GPU")).contains("kept"));
    }

    @Test
    public void totalsAddUpAcrossGroups() {
        int[] totals = HardwareScanSummary.totals(profile());
        assertEquals(20, totals[0]);
        assertEquals(22, totals[1]);
        assertEquals(1, totals[2]);
    }

    @Test
    public void statusSaysDefaultsWhenThereIsNoProfile() {
        assertTrue(HardwareScanSummary.status("ROOT", null).contains("built-in default paths (ROOT mode)"));
        assertTrue(HardwareScanSummary.status("ANDROID", null).contains("(NONE mode)"));
    }

    @Test
    public void statusShowsActiveProfileAndNoneModeIsInformationOnly() {
        String root = HardwareScanSummary.status("ROOT", profile());
        assertTrue(root.startsWith("ROOT profile active: 20 valid, 22 pruned."));
        String none = HardwareScanSummary.status("ANDROID", new HardwarePathProfile(
                1, "NONE", "fp", 1L, true, null, null));
        assertTrue(none.contains("Information only in NONE mode."));
    }

    @Test
    public void noteExplainsThatNoneModeChangesNothing() {
        assertTrue(HardwareScanSummary.note("ANDROID").contains("nothing changes"));
        assertTrue(HardwareScanSummary.note("ROOT").contains("only the valid paths"));
        assertEquals("NONE", HardwareScanSummary.modeLabel("ANDROID"));
        assertEquals("NONE", HardwareScanSummary.modeLabel(null));
        assertEquals("SHIZUKU", HardwareScanSummary.modeLabel("SHIZUKU"));
    }
}
