package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class BatteryTemperatureTest {
    @Test public void linuxUnitsAreTenthsNotMagnitudeGuesses() {
        assertEquals(46.0, BatteryTemperature.parseTenths("460"), 0);
        assertEquals(35.0, BatteryTemperature.parseTenths("350\n"), 0);
        assertEquals(9.5, BatteryTemperature.parseTenths("95"), 0);
        assertEquals(0.0, BatteryTemperature.parseTenths("0"), 0);
        for (String raw : new String[]{"", "-", "35000", "1001", "NaN", "35.0", "Permission denied", "-1"})
            assertEquals(raw, -1.0, BatteryTemperature.parseTenths(raw), 0);
    }

    @Test public void oldOrMalformedRepliesKeepAndroidFallback() {
        assertEquals(40.0, BatteryTemperature.prefer(BatteryTemperature.parseReply("__BATTERY_BLOCK__\n"), 40), 0);
        assertEquals(40.0, BatteryTemperature.prefer(BatteryTemperature.parseReply("__BATTERY_TEMP__\n-\n"), 40), 0);
        assertEquals(35.0, BatteryTemperature.prefer(BatteryTemperature.parseReply("__BATTERY_TEMP__\n350\n"), 40), 0);
        assertEquals(-1.0, BatteryTemperature.parseReply("__BATTERY_TEMP__\n350"), 0);
    }

    @Test public void ueventFallbackUsesOnlyExactBatteryTemperatureAndIsLazy() {
        final String[] scalar = {"350"};
        final String[] uevent = {"POWER_SUPPLY_TEMP_ALERT_MAX=600\nPOWER_SUPPLY_TEMP=420\n"};
        final int[] wholeReads = {0};
        ProfiledMetricsReader.Files files = new ProfiledMetricsReader.Files() {
            public String firstLine(String path) {
                assertEquals(BatteryTemperature.PATH, path);
                return scalar[0];
            }
            public String whole(String path) {
                assertEquals(BatteryTemperature.UEVENT, path);
                wholeReads[0]++;
                return uevent[0];
            }
        };
        assertEquals("350", BatteryTemperature.read(files));
        assertEquals(0, wholeReads[0]);
        scalar[0] = "1001";
        assertEquals("420", BatteryTemperature.read(files));
        assertEquals(1, wholeReads[0]);
        scalar[0] = "";
        uevent[0] = "POWER_SUPPLY_TEMP_ALERT_MAX=600\nNOT_POWER_SUPPLY_TEMP=440\n";
        assertEquals("-", BatteryTemperature.read(files));
        assertEquals(2, wholeReads[0]);
        assertEquals("460", BatteryTemperature.fromUevent("POWER_SUPPLY_TEMP=460"));
        assertEquals(-1.0, BatteryTemperature.parseReply("prefix__BATTERY_TEMP__\n350\n"), 0);
    }

    @Test public void temperatureOnlyIsThrottledWithoutChangingOtherMetrics() {
        MetricMask demand = new MetricMask(MetricMask.BATTERY_TEMP);
        assertTrue(demand.needsSysfsMetrics());
        assertFalse(demand.needsBatterySysfs());
        assertTrue(SamplingCadence.readMask(demand, true, 6000, -1, -1, 1000).has(MetricMask.BATTERY_TEMP));
        assertFalse(SamplingCadence.readMask(demand, true, 5999, -1, -1, 1000).has(MetricMask.BATTERY_TEMP));
        assertTrue(SamplingCadence.readMask(demand, false, 1001, -1, -1, 1000).has(MetricMask.BATTERY_TEMP));
        assertTrue(ShizukuShellService.buildMetricsShellScript("", "", "", false, demand).contains(BatteryTemperature.PATH));
        assertFalse(ShizukuShellService.buildMetricsShellScript("", "", "", false, MetricMask.NONE).contains(BatteryTemperature.PATH));
    }

    @Test public void profiledReadIsDemandDrivenAndDoesNotAlterBatteryBlock() {
        final int[] reads = {0};
        ProfiledMetricsReader.Files files = new ProfiledMetricsReader.Files() {
            public String firstLine(String path) {
                assertEquals(BatteryTemperature.PATH, path);
                reads[0]++;
                return "350";
            }
            public String whole(String path) { throw new AssertionError(path); }
        };
        String reply = ProfiledMetricsReader.read(ProfiledReadSpec.parse("BT"), files, 0);
        assertEquals(35.0, BatteryTemperature.parseReply(reply), 0);
        assertTrue(reply.contains("__BATTERY_BLOCK__\n__PROC_STAT__\n"));
        assertEquals(1, reads[0]);
        assertEquals(-1.0, BatteryTemperature.parseReply(ProfiledMetricsReader.read(ProfiledReadSpec.parse("-"), files, 0)), 0);
        assertEquals(1, reads[0]);
        assertTrue(ProfiledMetricsScript.build(ProfiledReadSpec.parse("BT"), 0).contains(BatteryTemperature.PATH));
        assertFalse(ProfiledMetricsScript.build(ProfiledReadSpec.parse("-"), 0).contains(BatteryTemperature.PATH));
    }
}
