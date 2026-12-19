package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.Arrays;
import java.util.Collections;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.io.File;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertEquals;

public class SessionCompareSummaryTest {
    @Test public void validZeroFpsIsIncluded() {
        assertEquals(90.0, SessionCompareSummary.avgNonNegative(
                Arrays.asList(120.0, 120.0, 0.0, 120.0, -1.0)), 0.001);
    }
    @Test public void normalizeHitchesByDuration() {
        assertEquals(2.0, SessionCompareSummary.rate(10, 300, 60), 0.001);
        assertEquals(2.0, SessionCompareSummary.rate(60, 1800, 60), 0.001);
        assertEquals(-1.0, SessionCompareSummary.rate(10, 0, 60), 0.001);
    }
    @Test public void batteryRateUsesValidEndpoints() {
        double[] stats = SessionCompareSummary.batteryStats(
                Arrays.asList(-1.0, 90.0, 85.0, -1.0),
                Arrays.asList(0.0, 10.0, 1810.0, 2000.0));
        assertEquals(5.0, stats[0], 0.001);
        assertEquals(10.0, stats[1], 0.001);
    }
    private SessionData sampleSession() throws Exception {
        File file = File.createTempFile("onyx_compare", ".csv");
        try {
            Files.write(file.toPath(), Arrays.asList(
                    "PERFORMANCE READINGS", "Time,App,FPS,Current,Voltage,Power,Battery,Temperature",
                    "00:00:01,com.example.game,120,1000,4000,4,80,35"), StandardCharsets.UTF_8);
            SessionData data = SessionData.load(file);
            assertNotNull(data);
            return data;
        } finally {
            file.delete();
        }
    }

    @Test public void comparisonUsesSameRawFrameSummaryAsAnalysis() throws Exception {
        SessionData data = sampleSession();
        data.frameIntervalsMs.addAll(Collections.nCopies(990, 8.0));
        data.frameIntervalsMs.addAll(Collections.nCopies(5, 20.0));
        data.frameIntervalsMs.addAll(Collections.nCopies(5, 40.0));
        data.frameIntervalsMs.add(20000.0); // recording gap, not a hitch
        data.averageFrameTime.add(999.0);
        data.frameTimeStdDev.add(999.0);
        data.stutterCount.add(999.0);
        AnalysisContentBuilder.PrecomputedSummary analysis =
                AnalysisContentBuilder.PrecomputedSummary.compute(data);
        SessionCompareSummary stats = SessionCompareSummary.compute(data, analysis);
        assertEquals(10000.0 / 300, stats.low, 0.001);
        assertEquals(stats.low, stats.worstLow, 0.001);
        assertEquals(analysis.onePercentLow, stats.low, 0.001);
        assertEquals(10.0, stats.hitches, 0.001);
        assertEquals(analysis.frameSummary.averageFrameTimeMs, stats.frameTime, 0.001);
        assertEquals(analysis.frameSummary.standardDeviationMs, stats.variation, 0.001);
    }

    @Test public void insufficientFramesDoNotInventFrameLowsOrLegacyHitches() throws Exception {
        SessionData data = sampleSession();
        data.frameIntervalsMs.addAll(Collections.nCopies(999, 8.0));
        data.stutterCount.add(42.0);
        SessionCompareSummary stats = SessionCompareSummary.compute(data,
                AnalysisContentBuilder.PrecomputedSummary.compute(data));
        assertEquals(-1, stats.low, 0.001);
        assertEquals(-1, stats.worstLow, 0.001);
        assertEquals(0, stats.hitches, 0.001);
        assertEquals(-1, stats.legacyStutters, 0.001);
    }
}
