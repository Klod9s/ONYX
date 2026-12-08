package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.HashMap;
import java.util.Map;

public class P9AcquisitionTest {
    @Test public void policyFallbackSharesOnlyThisAcquisitionAndPreservesOrder() {
        Map<String, Integer> reads = new HashMap<>();
        Map<String, String> data = new HashMap<>();
        data.put("/policy0/related_cpus", "0, 1");
        data.put("/policy0/scaling_cur_freq", "1800000");
        data.put("/policy2/related_cpus", "2 3");
        data.put("/policy2/scaling_cur_freq", "0");
        data.put("/policy2/cpuinfo_cur_freq", "2200000");
        int[] lists = {0};
        java.util.function.Supplier<String[]> list = () -> {
            lists[0]++;
            return new String[]{"/policy2", "/policy0"};
        };
        java.util.function.Function<String,String> read = path -> {
            reads.put(path, reads.getOrDefault(path, 0) + 1);
            return data.get(path);
        };
        CpuPolicyRead first = new CpuPolicyRead(list, read);
        assertEquals("1800000", first.frequency(0));
        assertEquals("1800000", first.frequency(1));
        assertEquals("2200000", first.frequency(2));
        assertEquals("2200000", first.frequency(3));
        assertEquals("", first.frequency(4));
        assertEquals(1, lists[0]);
        for (int n : reads.values()) assertEquals(1, n);
        data.put("/policy0/scaling_cur_freq", "1500000");
        assertEquals("1500000", new CpuPolicyRead(list, read).frequency(0));
        assertEquals(2, lists[0]);
    }

    @Test public void incompleteBatteryCandidatesAreNotRereadAndDistinctFallbackWins() {
        Map<String, Integer> reads = new HashMap<>();
        Map<String, String> data = new HashMap<>();
        String primary = "/sys/class/power_supply/battery/current_now";
        String secondary = "/sys/class/power_supply/bms/current_now";
        data.put(primary, "0");
        data.put(secondary, "-450000");
        ProfiledMetricsReader.Files files = new ProfiledMetricsReader.Files() {
            @Override public String firstLine(String path) {
                reads.put(path, reads.getOrDefault(path, 0) + 1);
                return data.get(path);
            }
            @Override public String whole(String path) { return ""; }
        };
        BatteryReadPolicy.CandidateReader first = new BatteryReadPolicy.CandidateReader(files);
        String value = first.select("-", primary, 0);
        assertEquals("0", value);
        assertEquals("0", first.select(value, primary, 0));
        assertEquals(1, reads.get(primary).intValue());
        assertEquals("-450000", first.select(value, secondary, 0));
        data.put(primary, "-600000");
        assertEquals("-600000", new BatteryReadPolicy.CandidateReader(files).select("-", primary, 0));
        assertEquals(2, reads.get(primary).intValue());
    }

    @Test public void missingBatteryNodeDoesNotBlockOtherCandidates() {
        int[] reads = {0};
        ProfiledMetricsReader.Files files = new ProfiledMetricsReader.Files() {
            @Override public String firstLine(String path) {
                reads[0]++;
                return path.endsWith("/missing") ? null : "4200000";
            }
            @Override public String whole(String path) { return ""; }
        };
        BatteryReadPolicy.CandidateReader reader = new BatteryReadPolicy.CandidateReader(files);
        assertEquals("-", reader.select("-", "/sys/missing", 1));
        assertEquals("-", reader.select("-", "/sys/missing", 1));
        assertEquals(1, reads[0]);
        assertEquals("4200000", reader.select("-", "/sys/voltage_now", 1));
        assertEquals(2, reads[0]);
    }
}
