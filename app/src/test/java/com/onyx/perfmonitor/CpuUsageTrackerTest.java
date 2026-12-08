package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import org.junit.Test;

public class CpuUsageTrackerTest {
    @Test public void firstSnapshotEstablishesBaseline() {
        double[] loads = new CpuUsageTracker().parse("cpu0 100 0 50 0 50\ncpu1 200 0 100 0 100");
        assertEquals(CpuTopology.MAX_CORES, loads.length);
        assertEquals(-1.0, loads[0], 0.0001);
        assertEquals(-1.0, loads[1], 0.0001);
        assertEquals(-1.0, loads[7], 0.0001);
    }

    @Test public void calculatesUsageFromTwoSnapshots() {
        CpuUsageTracker tracker = new CpuUsageTracker();
        tracker.parse("cpu0 100 0 50 0 50");
        double[] loads = tracker.parse("cpu0 150 0 70 0 80");
        assertEquals(70.0, loads[0], 0.0001);
        assertEquals(-1.0, loads[1], 0.0001);
    }

    @Test public void malformedOrMissingCoreDoesNotCorruptOtherResults() {
        CpuUsageTracker tracker = new CpuUsageTracker();
        tracker.parse("cpu0 100 0 50 0 50\ncpu1 100 0 50 0 50");
        double[] loads = tracker.parse("cpu0 130 0 50 0 70\ncpu1 invalid counters\ncpu2 200 0 100 0 100");
        assertEquals(60.0, loads[0], 0.0001);
        assertEquals(-1.0, loads[1], 0.0001);
        assertEquals(-1.0, loads[2], 0.0001);
    }

    @Test public void missingCoreRequiresFreshBaselineWhenItReturns() {
        CpuUsageTracker tracker = new CpuUsageTracker();
        tracker.parse("cpu0 100 0 50 0 50");
        assertEquals(70.0,
                tracker.parse("cpu0 150 0 70 0 80")[0], 0.0001);

        // A missing or malformed row invalidates only that core's baseline.
        assertEquals(-1.0, tracker.parse("cpu0 invalid counters")[0], 0.0001);
        assertEquals(-1.0,
                tracker.parse("cpu0 250 0 110 0 140")[0], 0.0001);

        // The next consecutive valid sample can be calculated normally.
        assertEquals(70.0,
                tracker.parse("cpu0 300 0 130 0 170")[0], 0.0001);
    }

    @Test public void counterResetReturnsUnavailableAndEstablishesNewBaseline() {
        CpuUsageTracker tracker = new CpuUsageTracker();
        tracker.parse("cpu0 500 0 200 0 300");
        assertEquals(-1.0, tracker.parse("cpu0 100 0 40 0 60")[0], 0.0001);
        assertEquals(70.0, tracker.parse("cpu0 150 0 60 0 90")[0], 0.0001);
    }

    @Test public void resetRequiresANewBaseline() {
        CpuUsageTracker tracker = new CpuUsageTracker();
        tracker.parse("cpu0 100 0 50 0 50");
        tracker.parse("cpu0 150 0 70 0 80");
        tracker.reset();
        assertEquals(-1.0, tracker.parse("cpu0 200 0 90 0 110")[0], 0.0001);
    }

    @Test public void guestTimeIsNotCountedTwice() {
        CpuUsageTracker tracker = new CpuUsageTracker();
        tracker.parse("cpu0 100 0 50 100 0 0 0 0 100 0");
        double[] loads = tracker.parse("cpu0 150 0 70 130 0 0 0 0 200 0");
        assertEquals(70.0, loads[0], 0.0001);
    }

    @Test public void clampsUsageToPercentageRange() {
        CpuUsageTracker tracker = new CpuUsageTracker();
        tracker.parse("cpu0 100 0 50 0 100");
        assertEquals(100.0, tracker.parse("cpu0 150 0 40 0 80")[0], 0.0001);
    }

    @Test public void tracksCoresEightAndNineOnTenCoreCpus() {
        CpuUsageTracker tracker = new CpuUsageTracker();
        tracker.parse("cpu8 100 0 50 0 50\ncpu9 200 0 100 0 100");
        double[] loads = tracker.parse("cpu8 150 0 70 0 80\ncpu9 300 0 100 0 200");
        assertEquals(70.0, loads[8], 0.0001);
        assertEquals(50.0, loads[9], 0.0001);
    }

    @Test public void ignoresCpuCoresWithMoreThanOneDigitWithoutOverwritingCoreOne() {
        CpuUsageTracker tracker = new CpuUsageTracker();
        tracker.parse("cpu1 100 0 50 0 50\ncpu10 1000 0 0 0 0");
        double[] loads = tracker.parse("cpu1 150 0 70 0 80\ncpu10 1100 0 0 0 0");
        assertEquals(70.0, loads[1], 0.0001);
    }
    @Test public void mixedWhitespaceAndAggregateDoNotAffectPerCoreRows() {
        CpuUsageTracker tracker = new CpuUsageTracker();
        double[] destination = new double[CpuTopology.MAX_CORES];
        tracker.parseInto("cpu 1000 0 500 1000\ncpu0\t100  0 50 100\r\ncpu1 200 0 50 100", destination);
        tracker.parseInto("cpu 9999 0 500 1000\ncpu0\t150 0 70 130\r\ncpu1 220 0 80 150", destination);
        assertEquals(70.0, destination[0], 0.0001);
        assertEquals(50.0, destination[1], 0.0001);
    }

    @Test public void malformedOrOverflowingCountersRequireNewBaseline() {
        CpuUsageTracker tracker = new CpuUsageTracker();
        double[] destination = new double[CpuTopology.MAX_CORES];
        tracker.parseInto("cpu0 100 0 50 100", destination);
        tracker.parseInto("cpu0 9223372036854775808 0 50 100", destination);
        assertEquals(-1, destination[0], 0);
        tracker.parseInto("cpu0 150 0 70 130", destination);
        assertEquals(-1, destination[0], 0);
        tracker.parseInto("cpu0 200 0 90 160", destination);
        assertEquals(70, destination[0], 0.0001);
    }

    @Test public void guestFieldsAreIgnoredEvenIfMalformed() {
        CpuUsageTracker tracker = new CpuUsageTracker();
        tracker.parse("cpu0 100 0 50 100 0 0 0 0 bad");
        assertEquals(70, tracker.parse("cpu0 150 0 70 130 0 0 0 0 bad")[0], 0.0001);
    }
}
