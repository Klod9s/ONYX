package com.onyx.perfmonitor;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import static org.junit.Assert.*;

public class SensorCpuRowsTest {
    private static final String CPU = "cpu  100 0 50 100\ncpu0 100 0 50 100\ncpu1 90 0 40 100\n";

    @Test public void removesNonCpuCountersWithoutChangingRows() throws Exception {
        byte[] bytes = (CPU + "intr 123 456 789\nctxt 123\n").getBytes(StandardCharsets.UTF_8);
        assertEquals(CPU, new SensorTextReader().readCpuRows(new ByteArrayInputStream(bytes)));
    }

    @Test public void handlesShortReadsAcrossCpuPrefixAndLineBoundaries() throws Exception {
        byte[] bytes = (CPU + "intr 123\n").getBytes(StandardCharsets.UTF_8);
        ByteArrayInputStream input = new ByteArrayInputStream(bytes) {
            @Override public synchronized int read(byte[] b, int off, int len) {
                return super.read(b, off, Math.min(2, len));
            }
        };
        assertEquals(CPU, new SensorTextReader().readCpuRows(input));
    }

    @Test public void handlesMissingTrailingNewlineAndEmptyInput() throws Exception {
        SensorTextReader reader = new SensorTextReader();
        assertEquals("", reader.readCpuRows(new ByteArrayInputStream(new byte[0])));
        String last = CPU.trim();
        assertEquals(last, reader.readCpuRows(new ByteArrayInputStream(last.getBytes(StandardCharsets.UTF_8))));
    }

    @Test public void unusualOversizedCpuBlockFallsBackWithoutDroppingData() throws Exception {
        StringBuilder raw = new StringBuilder();
        for (int i = 0; i < 300; i++) raw.append("cpu").append(i).append(" 100 0 50 100 0 0 0 0\n");
        raw.append("intr 123\n");
        String input = raw.toString();
        assertEquals(input, new SensorTextReader().readCpuRows(
                new ByteArrayInputStream(input.getBytes(StandardCharsets.UTF_8))));
    }
}
