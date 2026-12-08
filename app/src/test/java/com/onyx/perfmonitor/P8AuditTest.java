package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class P8AuditTest {
    @Test public void alternatingRootShellMasksReuseCommandsWithoutCachingValues() {
        ProfiledMetricsScript.Cache cache = new ProfiledMetricsScript.Cache();
        String cpu = "CS";
        String temp = "CT:/sys/class/thermal/thermal_zone0/temp";
        String first = cache.get(cpu, 8);
        String second = cache.get(temp, 8);
        assertSame(first, cache.get(cpu, 8));
        assertSame(second, cache.get(temp, 8));
        assertEquals(ProfiledMetricsScript.build(ProfiledReadSpec.parse(cpu), 8), first);
        assertEquals(ProfiledMetricsScript.build(ProfiledReadSpec.parse(temp), 8), second);
        assertNotSame(first, cache.get(cpu, 10));
        cache.clear();
        assertNotSame(second, cache.get(temp, 8));
    }

    @Test public void ueventParsingPreservesLineBoundariesAndFirstMatch() {
        String raw = "OTHER_POWER_SUPPLY_CURRENT_NOW=9\nPOWER_SUPPLY_CURRENT_NOW=-123000\r\n"
                + "POWER_SUPPLY_CURRENT_NOW=1\nPOWER_SUPPLY_VOLTAGE_NOW= 4000000 \n"
                + "POWER_SUPPLY_CAPACITY=75";
        assertEquals("-123000", BatteryReadPolicy.ueventValue(raw, 0));
        assertEquals("4000000", BatteryReadPolicy.ueventValue(raw, 1));
        assertEquals("75", BatteryReadPolicy.ueventValue(raw, 2));
        assertEquals("", BatteryReadPolicy.ueventValue("XPOWER_SUPPLY_CURRENT_NOW=2", 0));
        assertEquals("", BatteryReadPolicy.ueventValue(null, 0));
    }

    @Test public void overflowingCpuSumDoesNotBecomeAValidBaseline() {
        CpuUsageTracker tracker = new CpuUsageTracker();
        tracker.parse("cpu0 100 0 50 100");
        assertEquals(-1, tracker.parse("cpu0 9223372036854775807 1 0 0")[0], 0);
        assertEquals(-1, tracker.parse("cpu0 150 0 70 130")[0], 0);
        assertEquals(70, tracker.parse("cpu0 200 0 90 160")[0], 0);
    }
}
