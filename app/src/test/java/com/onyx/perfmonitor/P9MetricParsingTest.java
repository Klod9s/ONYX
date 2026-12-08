package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class P9MetricParsingTest {
    @Test public void cursorMatchesLegacyWhitespaceAndNumericSemantics() {
        String[] tokens = {"0", "001234", "999999999", "1000000000", "-1", "+42",
                "-0.0", "1.25e6", "0x1.0p2", "NaN", "Infinity", "-", "123456x",
                "1.0f", "9223372036854775808", "4,5", "/sys/core/cur_freq"};
        java.util.Random random = new java.util.Random(923);
        String[] separators = {" ", "\t", "\r\n", "\f", "\u000b", "  \t"};
        for (int run = 0; run < 1000; run++) {
            StringBuilder raw = new StringBuilder(" \t");
            int count = random.nextInt(24);
            for (int i = 0; i < count; i++)
                raw.append(tokens[random.nextInt(tokens.length)])
                        .append(separators[random.nextInt(separators.length)]);
            String input = raw.toString();
            MetricTokens cursor = new MetricTokens(input);
            String[] expected = input.trim().isEmpty() ? new String[0] : input.trim().split("\\s+");
            for (String value : expected) {
                assertTrue(cursor.advance());
                assertEquals(value, cursor.value());
                assertTrue(cursor.is(value));
                double number;
                try { number = Double.parseDouble(value); }
                catch (NumberFormatException invalid) { number = Double.NaN; }
                assertEquals(Double.doubleToLongBits(number), Double.doubleToLongBits(cursor.number()));
            }
            assertFalse(cursor.advance());
        }
    }

    @Test public void cpuFrequencyKeepsCoreIndicesAndLegacyFallbacks() {
        double[] freq = new double[8];
        MonitoringEngine.parseCpuFrequencies(" 1804800\n-1\tNaN 0x1.0p10 2.4e6 invalid 999999999 0 123", freq);
        assertArrayEquals(new double[]{1804.8, -1, -1, 1.024, 2400, -1, 999999.999, -1}, freq, 0.00001);
        MonitoringEngine.parseCpuFrequencies(null, freq);
        for (double value : freq) assertEquals(-1, value, 0);
    }

    @Test public void batteryFieldsAreStillIndependentAndIgnoreTrailingTokens() {
        MonitoringEngine.SysfsBatteryValues values =
                MonitoringEngine.parseSysfsBatteryValues(" -1250000\tbad\n87 ignored ");
        assertEquals(-1250000L, values.currentMicroamps);
        assertFalse(values.hasVoltage());
        assertEquals(87, values.batteryPercent);
        values = MonitoringEngine.parseSysfsBatteryValues("- 4200000 malformed");
        assertFalse(values.hasCurrent());
        assertEquals(4200000L, values.voltageMicrovolts);
        assertEquals(-1, values.batteryPercent);
    }

    @Test public void gpuSelectionReusesSameFirstValidReadingAndPath() {
        String[] valid = {"55 % /sys/gpu/load", "40 100 /sys/gpu/load",
                "72% /sys/gpu/load", "45 -1 /sys/gpu/load", "0 /sys/gpu/load"};
        for (String line : valid) {
            String raw = "garbage\r\n999 /sys/gpu/load\n42 /proc/invalid\n"
                    + line + "\n99 /sys/gpu/other";
            MonitoringEngine.GpuLoadReading reading = MonitoringEngine.selectGpuLoad(raw);
            assertNotNull(reading);
            assertEquals(line, reading.raw);
            assertEquals("/sys/gpu/load", reading.path);
            assertEquals(MonitoringEngine.parseGpuLoadPercent(line), reading.percent, 0);
            assertEquals(line, MonitoringEngine.firstValidGpuLoadCandidate(raw));
        }
        assertNull(MonitoringEngine.selectGpuLoad("1000 /sys/gpu/load\nNaN /sys/gpu/load"));
    }
}
