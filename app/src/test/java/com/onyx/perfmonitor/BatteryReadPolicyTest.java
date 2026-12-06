package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class BatteryReadPolicyTest {
    @Test public void zeroDoesNotReplaceValidApiCurrent() {
        assertFalse(MonitoringEngine.preferSysfsCurrent(true, 0));
        assertTrue(MonitoringEngine.preferSysfsCurrent(false, 0));
        assertTrue(MonitoringEngine.preferSysfsCurrent(true, -500000));
        assertFalse(MonitoringEngine.preferSysfsCurrent(false, Long.MIN_VALUE));
    }

    @Test public void invalidCandidatesDoNotBlockFallback() {
        assertEquals("-", BatteryReadPolicy.select("-", "permission denied", 0));
        assertEquals("-", BatteryReadPolicy.select("-", "-2147483648", 0));
        assertEquals("-", BatteryReadPolicy.select("-", "0", 1));
        assertEquals("-", BatteryReadPolicy.select("-", "101", 2));
        assertEquals("0", BatteryReadPolicy.select("-", "0", 0));
        assertEquals("-450000", BatteryReadPolicy.select("0", "-450000", 0));
        assertEquals("-450000", BatteryReadPolicy.select("-450000", "0", 0));
        assertEquals("0", BatteryReadPolicy.select("-", "0", 2));
    }

    @Test public void voltageNormalizesBothUnitsAndRejectsAmbiguousValues() {
        assertEquals(4123000, BatteryReadPolicy.normalizeVoltage(4123));
        assertEquals(4123000, BatteryReadPolicy.normalizeVoltage(4123000));
        assertEquals(-1, BatteryReadPolicy.normalizeVoltage(100000));
        assertEquals("4123000", BatteryReadPolicy.select("-", "4123", 1));
        assertEquals(4123000, MonitoringEngine.parseSysfsBatteryValues("-400000 4123 70").voltageMicrovolts);
    }

    @Test public void ueventReadsOnlyRequestedExactField() {
        String raw = "POWER_SUPPLY_TYPE=Battery\nPOWER_SUPPLY_CURRENT_AVG=99\nPOWER_SUPPLY_CURRENT_NOW=-450000\nPOWER_SUPPLY_VOLTAGE_NOW=4123\n";
        assertEquals("-450000", BatteryReadPolicy.ueventValue(raw, 0));
        assertEquals("4123", BatteryReadPolicy.ueventValue(raw, 1));
        assertEquals("", BatteryReadPolicy.ueventValue(raw, 2));
        assertEquals("", BatteryReadPolicy.ueventValue("NOT_POWER_SUPPLY_CURRENT_NOW=7", 0));
    }

    @Test public void signedCurrentAndVoltageParseIndependently() {
        MonitoringEngine.SysfsBatteryValues b = MonitoringEngine.parseSysfsBatteryValues("-1000 4200000 0");
        assertTrue(b.hasCurrent());
        assertTrue(b.hasVoltage());
        assertEquals(-1.0, MonitoringEngine.calculatePowerWatts(-250.0, 4.0, true), 0.0);
        assertFalse(MonitoringEngine.parseSysfsBatteryValues("2147483647 4200000 80").hasCurrent());
        assertFalse(MonitoringEngine.parseSysfsBatteryValues("-450000 1 80").hasVoltage());
    }
}
