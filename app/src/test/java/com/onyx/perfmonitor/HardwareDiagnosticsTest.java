package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class HardwareDiagnosticsTest {
    private static final class Fake implements PathReader {
        final Map<String,String> values = new HashMap<>();
        final Map<String,List<String>> dirs = new HashMap<>();
        final List<String> reads = new ArrayList<>();
        @Override public Result read(String path) {
            reads.add(path);
            return values.containsKey(path) ? Result.ok(values.get(path)) : Result.of(Status.MISSING);
        }
        @Override public List<String> list(String dir) { return dirs.getOrDefault(dir, Collections.emptyList()); }
        @Override public int maxConcurrency() { return 1; }
        @Override public boolean isBroken() { return false; }
        @Override public void close() {}
    }

    @Test public void reportsUnknownDevfreqNodesAndRawFrequencyTables() {
        Fake f = new Fake();
        String dir = "/sys/class/devfreq/123.vendor";
        f.dirs.put("/sys/class/devfreq", Arrays.asList("123.vendor", "../private"));
        f.dirs.put(dir, Arrays.asList("name", "cur_freq", "available_frequencies", "serial_number", "load"));
        f.values.put(dir + "/name", "unknown graphics device");
        f.values.put(dir + "/cur_freq", "800000");
        f.values.put(dir + "/available_frequencies", "400000 800000");
        f.values.put(dir + "/load", "0");
        f.values.put("/proc/stat", "cpu 100 0 20 80\ncpu0 100 0 20 80\nbtime 1234567\n");
        String out = HardwareDiagnostics.collect(f, () -> false, "Test device");
        assertTrue(out.contains(dir + "/cur_freq [OK]"));
        assertTrue(out.contains("raw: 800000"));
        assertTrue(out.contains("parsed: unavailable"));
        assertTrue(out.contains("raw: 400000 800000"));
        assertTrue(out.contains("cpu0 100 0 20 80"));
        assertFalse(out.contains("btime"));
        assertFalse(f.reads.contains(dir + "/serial_number"));
        assertFalse(f.reads.stream().anyMatch(path -> path.contains("..")));
        assertEquals(new HashSet<>(f.reads).size(), f.reads.size());
    }

    @Test public void batteryReportIncludesRawReadingsButNotSerials() {
        Fake f = new Fake();
        String dir = "/sys/class/power_supply/battery";
        f.values.put(dir + "/current_now", "0");
        f.values.put(dir + "/voltage_now", "4235000");
        f.values.put(dir + "/temp", "410");
        f.values.put(dir + "/uevent", "POWER_SUPPLY_CURRENT_NOW=-450000\nPOWER_SUPPLY_TEMP=410\nPOWER_SUPPLY_SERIAL_NUMBER=private");
        String out = HardwareDiagnostics.collect(f, () -> false, "Test");
        assertTrue(out.contains("BATTERY / POWER SUPPLY"));
        assertTrue(out.contains(dir + "/current_now [OK]"));
        assertTrue(out.contains("raw: 4235000"));
        assertTrue(out.contains("POWER_SUPPLY_CURRENT_NOW=-450000"));
        assertTrue(out.contains(dir + "/temp [OK]"));
        assertTrue(out.contains("POWER_SUPPLY_TEMP=410"));
        assertFalse(out.contains("SERIAL_NUMBER"));
        assertFalse(out.contains("=private"));
    }

    @Test public void cancellationReturnsClearlyMarkedPartialReport() {
        Fake f = new Fake();
        String out = HardwareDiagnostics.collect(f, () -> true, "Test");
        assertTrue(out.contains("PARTIAL: cancelled"));
        assertTrue(f.reads.isEmpty());
    }
}
