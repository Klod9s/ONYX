package com.onyx.perfmonitor;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class SensorReadEfficiencyTest {
    private static ByteArrayInputStream stream(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }

    @Test public void scratchReaderPreservesTrimAndWholeFileSemantics() throws Exception {
        SensorTextReader reader = new SensorTextReader();
        assertEquals("123", reader.read(stream(" 123 \r\n456"), true));
        assertEquals(" 123 \r\n456", reader.read(stream(" 123 \r\n456"), false));
        assertEquals("", reader.read(stream(""), true));
        assertEquals("456", reader.read(stream("456"), true));
        assertEquals("", reader.read(stream("\n456"), true));
        StringBuilder large = new StringBuilder();
        for (int i = 0; i < 9000; i++) large.append('a');
        String line = large.toString();
        assertEquals(line, reader.read(stream(line + "\nnext"), true));
        assertEquals(line + "\nnext", reader.read(stream(line + "\nnext"), false));
        assertEquals("x", reader.read(stream("x"), true));
    }

    @Test public void parsedSpecIsReusedUntilExactInputChanges() {
        ProfiledReadSpec.Cache cache = new ProfiledReadSpec.Cache();
        ProfiledReadSpec.Spec first = cache.get("CS;CF0:/sys/cpu/freq");
        assertSame(first, cache.get(new String("CS;CF0:/sys/cpu/freq")));
        ProfiledReadSpec.Spec second = cache.get("GF:/sys/gpu/freq;GF:/data/local/tmp/no");
        assertNotSame(first, second);
        assertFalse(second.cpuStat);
        assertEquals(1, second.gpuFreq.size());
        assertEquals("/sys/gpu/freq", second.gpuFreq.get(0));
        assertTrue(cache.get("-").gpuFreq.isEmpty());
    }

    @Test public void integerChecksMatchPreviousRegexes() {
        for (String value : new String[]{"", "-", "0", "000", "001", "-01",
                "123", "+1", "1.0", " 1", "1\n", "１２", "999999999999999999999999"}) {
            assertEquals(value.matches("[0-9]+"), ProfiledMetricsReader.integer(value, false));
            assertEquals(value.matches("-?[0-9]+"), ProfiledMetricsReader.integer(value, true));
            assertEquals(value.matches("[0-9]+") && !value.matches("0+"),
                    ProfiledMetricsReader.positiveInteger(value));
        }
    }
}
