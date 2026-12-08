package com.onyx.perfmonitor;

import static org.junit.Assert.*;
import org.junit.Test;

public class SamplingCadenceTest {
    @Test public void firstReadAndExactDeadlineAreFresh() {
        assertTrue(SamplingCadence.due(0, -1, 2000));
        assertFalse(SamplingCadence.due(1999, 0, 2000));
        assertTrue(SamplingCadence.due(2000, 0, 2000));
        assertTrue(SamplingCadence.due(10, 20, 2000));
    }

    @Test public void slowMaskLeavesPerformanceAndPowerMetricsUntouched() {
        MetricMask demand = MetricMask.ALL;
        MetricMask read = SamplingCadence.readMask(demand, true, 1500, 1000, 1000, 1000);
        assertFalse(read.needsThermalSysfs());
        assertFalse(read.needsBatteryLevel());
        assertFalse(read.has(MetricMask.BATTERY_TEMP));
        assertTrue(read.needsCoolingSysfs());
        assertTrue(read.needsBatteryCurrent());
        assertTrue(read.needsBatteryVoltage());
        assertTrue(read.needsCpuUsage());
        assertTrue(read.needsCpuFrequency());
        assertTrue(read.needsGpuUsage());
        assertTrue(read.needsGpuFrequency());
        assertTrue(read.needsFrameData());
        assertEquals(MetricMask.ALL_BITS, demand.bits);
    }

    @Test public void recordingAndOneOffDiagnosticsKeepOriginalDemand() {
        assertSame(MetricMask.ALL, SamplingCadence.readMask(MetricMask.ALL, false, 1500, 1000, 1000, 1000));
        assertSame(MetricMask.NONE, SamplingCadence.readMask(MetricMask.NONE, true, 1500, 1000, 1000, 1000));
    }

    @Test public void deadlinesAreIndependentAndDemandIsNeverExpanded() {
        MetricMask demand = new MetricMask(MetricMask.SOC_TEMP | MetricMask.BATTERY_LEVEL | MetricMask.BATTERY_TEMP);
        MetricMask read = SamplingCadence.readMask(demand, true, 3000, 1000, 1000, 1000);
        assertEquals(MetricMask.SOC_TEMP, read.bits);
        read = SamplingCadence.readMask(demand, true, 6000, 5000, 1000, 1000);
        assertEquals(MetricMask.BATTERY_TEMP, read.bits);
        read = SamplingCadence.readMask(demand, true, 11000, 10500, 1000, 10500);
        assertEquals(MetricMask.BATTERY_LEVEL, read.bits);
    }

    @Test public void alternatingProfileSpecsReuseParsedVariants() {
        ProfiledReadSpec.Cache cache = new ProfiledReadSpec.Cache();
        ProfiledReadSpec.Spec first = cache.get("CS");
        ProfiledReadSpec.Spec second = cache.get(ProfiledReadSpec.EMPTY);
        assertNotSame(first, second);
        assertSame(first, cache.get("CS"));
        assertSame(second, cache.get(ProfiledReadSpec.EMPTY));
    }

    @Test public void batteryUeventReadIsSharedOnlyWithinOneSample() {
        final int[] reads = {0};
        ProfiledMetricsReader.Files files = new ProfiledMetricsReader.Files() {
            @Override public String firstLine(String path) { return ""; }
            @Override public String whole(String path) {
                reads[0]++;
                return "POWER_SUPPLY_CURRENT_NOW=-450000\nPOWER_SUPPLY_VOLTAGE_NOW=4100000\nPOWER_SUPPLY_CAPACITY=87\n";
            }
        };
        String path = "/sys/class/power_supply/battery/uevent";
        BatteryReadPolicy.CandidateReader first = new BatteryReadPolicy.CandidateReader(files);
        assertEquals("-450000", first.read(path, 0));
        assertEquals("4100000", first.read(path, 1));
        assertEquals("87", first.read(path, 2));
        assertEquals(1, reads[0]);
        assertEquals("-450000", new BatteryReadPolicy.CandidateReader(files).read(path, 0));
        assertEquals(2, reads[0]);
    }
}
