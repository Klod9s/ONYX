package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Test;

public class SensorGlitchFilterTest {
    private static List<Double> zones(double... v) {
        List<Double> l = new ArrayList<>();
        for (double d : v) l.add(d);
        return l;
    }

    @Test
    public void stuckHotZoneIsDroppedAfterTwentyIdenticalSamples() {
        SensorGlitchFilter f = new SensorGlitchFilter();
        for (int i = 0; i < SensorGlitchFilter.STUCK_SAMPLES - 1; i++) {
            assertEquals(105.0, f.pick(zones(105.0, 40.0 + i * 0.1)), 0.0001);
        }
        double after = f.pick(zones(105.0, 41.9));
        assertEquals(41.9, after, 0.0001);
        assertTrue(f.takeChanged());
        assertFalse(f.takeChanged());
    }

    @Test
    public void learnedSentinelIsIgnoredFromTheFirstSample() {
        SensorGlitchFilter first = new SensorGlitchFilter();
        for (int i = 0; i < SensorGlitchFilter.STUCK_SAMPLES; i++) {
            first.pick(zones(105.0, 40.0 + i));
        }
        SensorGlitchFilter next = new SensorGlitchFilter(first.sentinels());
        assertEquals(42.0, next.pick(zones(105.0, 42.0)), 0.0001);
    }

    @Test
    public void realHotZoneThatKeepsChangingIsKept() {
        SensorGlitchFilter f = new SensorGlitchFilter();
        for (int i = 0; i < 60; i++) {
            double hot = 96.0 + (i % 5) * 0.5;
            assertEquals(hot, f.pick(zones(hot, 60.0)), 0.0001);
        }
        assertFalse(f.takeChanged());
    }

    @Test
    public void aSingleZoneIsNeverDropped() {
        SensorGlitchFilter f = new SensorGlitchFilter();
        for (int i = 0; i < 60; i++) assertEquals(105.0, f.pick(zones(105.0)), 0.0001);
    }

    @Test
    public void stuckZoneWithNoCoolerZoneIsKept() {
        SensorGlitchFilter f = new SensorGlitchFilter();
        for (int i = 0; i < 60; i++) assertEquals(105.0, f.pick(zones(105.0, 104.0)), 0.0001);
    }

    @Test
    public void coolConstantZonesAreNeverTreatedAsGlitches() {
        SensorGlitchFilter f = new SensorGlitchFilter();
        for (int i = 0; i < 60; i++) assertEquals(45.0, f.pick(zones(45.0, 30.0)), 0.0001);
        assertFalse(f.takeChanged());
    }

    @Test
    public void emptyInputGivesUnavailable() {
        assertEquals(-1, new SensorGlitchFilter().pick(Collections.<Double>emptyList()), 0);
    }

    @Test
    public void thermalParserUsesTheFilter() {
        SensorGlitchFilter cpu = new SensorGlitchFilter(
                new java.util.HashSet<>(Arrays.asList(105000L)));
        Sample s = new Sample();
        MonitoringEngine.parseThermalTemperatures("CPU 105000\nCPU 52000\nGPU 48000", s, cpu, null);
        assertEquals(52.0, s.cpuTemperatureC, 0.0001);
        assertEquals(48.0, s.gpuTemperatureC, 0.0001);
    }
}
