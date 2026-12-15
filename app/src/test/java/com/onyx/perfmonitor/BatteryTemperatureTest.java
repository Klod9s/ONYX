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

    @Test public void restrictedModeCachesOnlyAnExactBatteryZoneAndRetriesPrimary() {
        class Fake implements ProfiledMetricsReader.Files {
            final java.util.Map<String, String> nodes = new java.util.HashMap<>();
            final java.util.List<String> reads = new java.util.ArrayList<>();
            int lists;
            public String firstLine(String p) { reads.add(p); return nodes.get(p); }
            public String whole(String p) { return firstLine(p); }
            public String[] thermalZoneNames() {
                lists++;
                return new String[]{"thermal_zone64", "thermal_zone62", "thermal_zone61", "thermal_zone1", "../bad"};
            }
        }
        Fake f = new Fake();
        String root = BatteryTemperature.THERMAL_ROOT;
        String path = root + "thermal_zone61/temp";
        f.nodes.put(root + "thermal_zone1/type", "batt_therm");
        f.nodes.put(root + "thermal_zone1/temp", "44975");
        f.nodes.put(root + "thermal_zone61/type", "battery");
        f.nodes.put(path, "39700");
        f.nodes.put(root + "thermal_zone62/type", "BATTERY");
        f.nodes.put(root + "thermal_zone62/temp", "39800");
        BatteryTemperature.Reader cache = new BatteryTemperature.Reader();
        assertEquals(39.7, BatteryTemperature.parseValue(cache.read(f, 1000)), 0);
        assertEquals(1, f.lists);
        assertFalse(f.reads.contains(root + "thermal_zone1/temp"));
        f.reads.clear();
        f.nodes.put(path, "39600");
        assertEquals(39.6, BatteryTemperature.parseValue(cache.read(f, 6000)), 0);
        assertEquals(java.util.Collections.singletonList(path), f.reads);
        assertEquals(1, f.lists);
        f.nodes.remove(path);
        assertEquals(39.8, BatteryTemperature.parseValue(cache.read(f, 11000)), 0);
        assertEquals(2, f.lists);
        f.nodes.put(BatteryTemperature.PATH, "390");
        assertEquals(39.0, BatteryTemperature.parseValue(cache.read(f, 61000)), 0);
        f.reads.clear();
        assertEquals("390", cache.read(f, 66000));
        assertEquals(java.util.Collections.singletonList(BatteryTemperature.PATH), f.reads);
    }

    @Test public void invalidThermalReadAndNoZonesAreBackedOff() {
        assertEquals("-", BatteryTemperature.fromThermal("100001", BatteryTemperature.THERMAL_ROOT + "thermal_zone0/temp"));
        assertEquals("-", BatteryTemperature.fromThermal("39700", "/sys/other/temp"));
        assertEquals(39.8, BatteryTemperature.parseValue(BatteryTemperature.fromThermal("39750", BatteryTemperature.THERMAL_ROOT + "thermal_zone0/temp")), 0);
        assertEquals(-1.0, BatteryTemperature.parseValue("397 /sys/other/temp"), 0);
        assertEquals(-1.0, BatteryTemperature.parseValue("397 /sys/class/thermal/temp"), 0);
        assertFalse(BatteryTemperature.zonePath("/sys/class/thermal//temp"));
        final int[] reads = {0};
        final int[] lists = {0};
        ProfiledMetricsReader.Files f = new ProfiledMetricsReader.Files() {
            public String firstLine(String p) { reads[0]++; return ""; }
            public String whole(String p) { return firstLine(p); }
            public String[] thermalZoneNames() { lists[0]++; return new String[0]; }
        };
        BatteryTemperature.Reader cache = new BatteryTemperature.Reader();
        assertEquals("-", cache.read(f, 0));
        assertEquals("-", cache.read(f, 5000));
        assertEquals(2, reads[0]);
        assertEquals(1, lists[0]);
        assertEquals("-", cache.read(f, 60000));
        assertEquals(4, reads[0]);
        assertEquals(2, lists[0]);
    }

    @Test public void zoneTypeIsRevalidatedBeforeContinuingToUseIt() {
        String path = BatteryTemperature.THERMAL_ROOT + "thermal_zone2/temp";
        final String[] type = {"battery"};
        final int[] lists = {0};
        ProfiledMetricsReader.Files f = new ProfiledMetricsReader.Files() {
            public String firstLine(String p) {
                if (p.equals(path)) return "39700";
                if (p.endsWith("/type")) return type[0];
                return "";
            }
            public String whole(String p) { return ""; }
            public String[] thermalZoneNames() { lists[0]++; return new String[]{null, "thermal_zone2"}; }
        };
        BatteryTemperature.Reader cache = new BatteryTemperature.Reader();
        assertEquals(39.7, BatteryTemperature.parseValue(cache.read(f, 0)), 0);
        type[0] = "batt_therm";
        assertEquals("-", cache.read(f, 60000));
        assertEquals(2, lists[0]);
        assertEquals("-", cache.read(f, 65000));
        assertEquals(2, lists[0]);
    }

    @Test public void shellPlanCachesPathAndRejectsUnsafeHints() {
        String path = BatteryTemperature.THERMAL_ROOT + "thermal_zone61/temp";
        BatteryTemperature.ShellCache cache = new BatteryTemperature.ShellCache();
        assertEquals("*", cache.plan(0));
        cache.accept("-");
        assertEquals("", cache.plan(5000));
        assertEquals("*", cache.plan(60000));
        cache.accept("397 " + path);
        assertEquals(path, cache.plan(65000));
        String script = ProfiledMetricsScript.build(ProfiledReadSpec.parse("BT"), 0, path);
        assertTrue(script.contains("bt_zone '/sys/class/thermal/thermal_zone61'"));
        assertFalse(script.contains("for BT_DIR"));
        assertFalse(ProfiledMetricsScript.build(ProfiledReadSpec.parse("BT"), 0, "/sys/x'; bad").contains("bad"));
        cache.accept("-");
        assertEquals("*", cache.plan(70000));
        cache.accept("400");
        assertEquals("*", cache.plan(75000));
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
