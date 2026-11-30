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
        List<String> z = paths(HOT, COOL);
        for (int i = 0; i < SensorGlitchFilter.STUCK_SAMPLES - 1; i++) {
            assertEquals(105.0, f.pick(z, zones(105.0, 75.0 + i * 0.1)), 0.0001);
        }
        double after = f.pick(z, zones(105.0, 76.9));
        assertEquals(76.9, after, 0.0001);
        assertTrue(f.takeChanged());
        assertFalse(f.takeChanged());
    }

    @Test
    public void realHotZoneThatKeepsChangingIsKept() {
        SensorGlitchFilter f = new SensorGlitchFilter();
        for (int i = 0; i < 60; i++) {
            double hot = 96.0 + (i % 5) * 0.5;
            assertEquals(hot, f.pick(zones(hot, 75.0)), 0.0001);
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

    private static List<String> paths(String... p) {
        return new ArrayList<>(Arrays.asList(p));
    }

    private static final String HOT = "/sys/class/thermal/thermal_zone3/temp";
    private static final String OTHER = "/sys/class/thermal/thermal_zone7/temp";
    private static final String COOL = "/sys/class/thermal/thermal_zone1/temp";

    /** Drives a zone at a constant hot value next to a moving cool one until it is learned. */
    private static SensorGlitchFilter learnedHotZone() {
        SensorGlitchFilter f = new SensorGlitchFilter();
        for (int i = 0; i < SensorGlitchFilter.STUCK_SAMPLES; i++) {
            f.pick(paths(HOT, COOL), zones(105.0, 40.0 + i));
        }
        return f;
    }

    @Test
    public void learnedZoneIsRememberedByPathAndValue() {
        SensorGlitchFilter f = learnedHotZone();
        assertTrue(f.takeChanged());
        assertEquals(new java.util.HashSet<>(Arrays.asList(HOT + "=105000")), f.sentinels());
    }

    @Test
    public void learnedZoneIsIgnoredFromTheFirstSampleOfTheNextSession() {
        SensorGlitchFilter next = new SensorGlitchFilter(learnedHotZone().sentinels());
        assertEquals(42.0, next.pick(paths(HOT, COOL), zones(105.0, 42.0)), 0.0001);
    }

    @Test
    public void sameValueOnAnotherZoneIsNotHidden() {
        SensorGlitchFilter next = new SensorGlitchFilter(learnedHotZone().sentinels());
        // A different zone really reaches 105 C while a cooler zone is at 42 C.
        assertEquals(105.0, next.pick(paths(OTHER, COOL), zones(105.0, 75.0)), 0.0001);
    }

    @Test
    public void stuckZoneIsTrustedAgainOnceItReportsADifferentValue() {
        SensorGlitchFilter next = new SensorGlitchFilter(learnedHotZone().sentinels());
        assertEquals(42.0, next.pick(paths(HOT, COOL), zones(105.0, 42.0)), 0.0001);
        assertEquals(97.5, next.pick(paths(HOT, COOL), zones(97.5, 75.0)), 0.0001);
    }

    @Test
    public void streakIsCountedPerZoneNotPerValue() {
        SensorGlitchFilter f = new SensorGlitchFilter();
        // Two different zones alternate at 105 C, so neither is constant for 20 samples.
        for (int i = 0; i < 3 * SensorGlitchFilter.STUCK_SAMPLES; i++) {
            String zone = i % 2 == 0 ? HOT : OTHER;
            assertEquals(105.0, f.pick(paths(zone, COOL), zones(105.0, 75.0 + i % 7)), 0.0001);
        }
        assertFalse(f.takeChanged());
        assertTrue(f.sentinels().isEmpty());
    }

    @Test
    public void readingsWithoutAPathAreFilteredButNeverPersisted() {
        SensorGlitchFilter f = new SensorGlitchFilter();
        double last = 0;
        for (int i = 0; i < SensorGlitchFilter.STUCK_SAMPLES; i++) {
            last = f.pick(zones(105.0, 75.0 + i * 0.1));
        }
        assertEquals(76.9, last, 0.0001);
        assertFalse(f.takeChanged());
        assertTrue(f.sentinels().isEmpty());
    }

    @Test
    public void bareTemperatureOrMalformedEntriesAreNotLoaded() {
        SensorGlitchFilter f = new SensorGlitchFilter(new java.util.HashSet<>(
                Arrays.asList("105000", "#105000=105000", HOT + "=oops", "=105000", HOT + "=")));
        assertTrue(f.sentinels().isEmpty());
        assertEquals(105.0, f.pick(paths(HOT, COOL), zones(105.0, 75.0)), 0.0001);
    }

    @Test
    public void resetForgetsLearnedZonesAndRequestsPersist() {
        SensorGlitchFilter f = learnedHotZone();
        f.takeChanged();
        f.reset();
        assertTrue(f.sentinels().isEmpty());
        assertTrue(f.takeChanged());
        assertEquals(105.0, f.pick(paths(HOT, COOL), zones(105.0, 75.0)), 0.0001);
    }

    @Test
    public void thermalParserUsesTheFilterByZonePath() {
        SensorGlitchFilter cpu = new SensorGlitchFilter(
                new java.util.HashSet<>(Arrays.asList(HOT + "=105000")));
        Sample s = new Sample();
        MonitoringEngine.parseThermalTemperatures(
                "CPU 105000 " + HOT + "\nCPU 52000 " + COOL + "\nGPU 48000 " + OTHER, s, cpu, null);
        assertEquals(52.0, s.cpuTemperatureC, 0.0001);
        assertEquals(48.0, s.gpuTemperatureC, 0.0001);
    }

    @Test
    public void thermalParserKeepsAnotherZoneAtTheSameValue() {
        SensorGlitchFilter cpu = new SensorGlitchFilter(
                new java.util.HashSet<>(Arrays.asList(HOT + "=105000")));
        Sample s = new Sample();
        MonitoringEngine.parseThermalTemperatures(
                "CPU 105000 " + OTHER + "\nCPU 75000 " + COOL, s, cpu, null);
        assertEquals(105.0, s.cpuTemperatureC, 0.0001);
    }

    @Test
    public void thermalParserStillAcceptsTheOlderTwoPartLines() {
        Sample s = new Sample();
        MonitoringEngine.parseThermalTemperatures("CPU 41000\nCPU 52000\nGPU 48000", s, null, null);
        assertEquals(52.0, s.cpuTemperatureC, 0.0001);
        assertEquals(48.0, s.gpuTemperatureC, 0.0001);
    }

    @Test
    public void thermalParserIgnoresAnEmptyReadingThatCarriesOnlyAPath() {
        Sample s = new Sample();
        MonitoringEngine.parseThermalTemperatures("CPU  " + HOT + "\nCPU 52000 " + COOL, s, null, null);
        assertEquals(52.0, s.cpuTemperatureC, 0.0001);
    }

    @Test
    public void isolated95cSpikeDuringGamingIsDroppedOnFirstTick() {
        SensorGlitchFilter f = new SensorGlitchFilter();
        List<String> z = paths(HOT, COOL, OTHER);
        // One zone flashes 95 C while the rest of the die sits at 45-48 C.
        assertEquals(48.0, f.pick(z, zones(95.0, 45.0, 48.0)), 0.0001);
        // Transient spike is not persisted as permanently stuck.
        assertFalse(f.takeChanged());
        assertTrue(f.sentinels().isEmpty());
    }

    @Test
    public void stuck105cZoneIsDroppedOnTickOneAndStillPersistedAfterTwentyTicks() {
        SensorGlitchFilter f = new SensorGlitchFilter();
        List<String> z = paths(HOT, COOL);
        for (int i = 0; i < SensorGlitchFilter.STUCK_SAMPLES; i++) {
            double cool = 45.0 + i * 0.1;
            assertEquals(cool, f.pick(z, zones(105.0, cool)), 0.0001);
        }
        assertTrue(f.takeChanged());
        assertEquals(new java.util.HashSet<>(Arrays.asList(HOT + "=105000")), f.sentinels());
        // Even if the die later warms to 78 C (within OUTLIER_GAP_C), the learned zone stays ignored.
        assertEquals(78.0, f.pick(z, zones(105.0, 78.0)), 0.0001);
    }

    @Test
    public void real95cOverheatWithWarmDieIsKept() {
        SensorGlitchFilter f = new SensorGlitchFilter();
        List<String> z = paths(HOT, COOL, OTHER);
        // Under real heavy thermal load, neighboring zones are also hot (74-82 C).
        assertEquals(95.0, f.pick(z, zones(95.0, 74.0, 82.0)), 0.0001);
    }

    @Test
    public void singleZoneHotReadingIsNeverDroppedAsOutlier() {
        SensorGlitchFilter f = new SensorGlitchFilter();
        assertEquals(95.0, f.pick(paths(HOT), zones(95.0)), 0.0001);
    }

}
