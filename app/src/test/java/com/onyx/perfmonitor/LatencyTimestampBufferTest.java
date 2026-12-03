package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import static org.junit.Assert.*;

public class LatencyTimestampBufferTest {
    @Test public void parserMatchesPreviousRulesAndReusesStorage() {
        LatencyTimestampBuffer buffer = new LatencyTimestampBuffer();
        String dump = "8333333\r\n0 300 0\n0 200 0\n0 200 0\n0 100 0\n"
                + "0 300 0\n0 +400 0\n0 0 0\n0 -1 0\n0 9223372036854775807 0\n"
                + "0 99999999999999999999 0\n0 bad 0\n0 700\n\t0\t500\t0\r\n";
        long[] storage = buffer.values;
        buffer.parse(dump);
        assertArrayEquals(new long[]{100, 200, 300, 300, 400, 500},
                Arrays.copyOf(buffer.values, buffer.size));
        assertEquals(8.333333, buffer.refreshPeriodMs, 0);
        buffer.parse("bad\n0 123 0\n");
        assertSame(storage, buffer.values);
        assertEquals(1, buffer.size);
        assertEquals(123L, buffer.values[0]);
        assertEquals(-1, buffer.refreshPeriodMs, 0);
    }

    @Test public void growsWithoutTruncatingLongDumps() {
        LatencyTimestampBuffer buffer = new LatencyTimestampBuffer();
        StringBuilder dump = new StringBuilder("10000000\n");
        for (int i = 300; i > 0; i--) dump.append("0 ").append(i).append(" 0\n");
        buffer.parse(dump.toString());
        assertEquals(300, buffer.size);
        for (int i = 0; i < buffer.size; i++) assertEquals(i + 1L, buffer.values[i]);
    }

    @Test public void primitiveLiveWindowMatchesFullCalculatorIncludingGapsAndDuplicates() {
        FramePacingSummaryCalculator.LiveWindow live = new FramePacingSummaryCalculator.LiveWindow();
        Random random = new Random(42);
        for (int run = 0; run < 200; run++) {
            long[] times = new long[1 + random.nextInt(300)];
            times[0] = 1000000;
            List<Double> intervals = new ArrayList<>();
            double refresh = run % 3 == 0 ? -1 : 8.333333;
            for (int i = 1; i < times.length; i++) {
                long ns = random.nextInt(5) == 0 ? 0
                        : random.nextInt(20) == 0 ? 11_000_000_000L : random.nextInt(50_000_000);
                times[i] = times[i-1] + ns;
                intervals.add(ns / 1_000_000.0);
            }
            FramePacingSummaryCalculator.Result expected = FramePacingSummaryCalculator.calculate(
                    intervals, Collections.nCopies(intervals.size(), refresh));
            FramePacingSummaryCalculator.Result actual = live.calculate(times, 0, times.length - 1, refresh);
            assertEquals(expected.averageFrameTimeMs, actual.averageFrameTimeMs, 0);
            assertEquals(expected.standardDeviationMs, actual.standardDeviationMs, 0);
            assertEquals(expected.hitchCount, actual.hitchCount);
            assertEquals(expected.jankCount, actual.jankCount);
            assertEquals(expected.bigJankCount, actual.bigJankCount);
            assertEquals(expected.recordingGapCount, actual.recordingGapCount);
            assertEquals(expected.recordingGapDurationMs, actual.recordingGapDurationMs, 0);
            assertEquals(expected.validIntervalCount, actual.validIntervalCount);
            assertEquals(expected.refreshRateIntervalCount, actual.refreshRateIntervalCount);
        }
    }
}
