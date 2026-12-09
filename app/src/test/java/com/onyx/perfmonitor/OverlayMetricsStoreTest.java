package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

import org.junit.Test;

public class OverlayMetricsStoreTest {

    @Test public void mirrorCoalescesAcceptedSamplesAndStopsWithoutPolling() {
        java.util.ArrayDeque<Runnable> queue = new java.util.ArrayDeque<>();
        java.util.concurrent.atomic.AtomicReference<Sample> rendered =
                new java.util.concurrent.atomic.AtomicReference<>();
        ForegroundRefreshCoalescer coalescer = new ForegroundRefreshCoalescer(
                queue::offer, queue::remove, () -> {
                    OverlayMetricsStore.SampleSnapshot snapshot = OverlayMetricsStore.readSampleSnapshot();
                    if (snapshot != null) rendered.set(snapshot.sample);
                });
        Runnable listener = coalescer::request;
        int old = OverlayMetricsStore.nextSampleGeneration();
        int current = OverlayMetricsStore.nextSampleGeneration();
        OverlayMetricsStore.setSampleListener(listener);
        try {
            OverlayMetricsStore.publishSample(new Sample(), "ROOT", old, 1L);
            org.junit.Assert.assertTrue(queue.isEmpty());
            OverlayMetricsStore.publishSample(new Sample(), "ROOT", current, 2L);
            Sample latest = new Sample();
            OverlayMetricsStore.publishSample(latest, "ROOT", current, 3L);
            assertEquals(1, queue.size());
            queue.remove().run();
            assertSame(latest, rendered.get());
            org.junit.Assert.assertTrue(queue.isEmpty());
            OverlayMetricsStore.publishSample(new Sample(), "ROOT", current, 4L);
            OverlayMetricsStore.removeSampleListener(listener);
            coalescer.close();
            org.junit.Assert.assertTrue(queue.isEmpty());
            OverlayMetricsStore.publishSample(new Sample(), "ROOT", current, 5L);
            org.junit.Assert.assertTrue(queue.isEmpty());
        } finally {
            OverlayMetricsStore.removeSampleListener(listener);
            coalescer.close();
            OverlayMetricsStore.nextSampleGeneration();
        }
    }

    @Test public void overlayAndMonitorSubscriptionsAreIndependent() {
        java.util.concurrent.atomic.AtomicInteger monitor = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger overlay = new java.util.concurrent.atomic.AtomicInteger();
        Runnable m = monitor::incrementAndGet, o = overlay::incrementAndGet;
        int old = OverlayMetricsStore.nextSampleGeneration();
        int gen = OverlayMetricsStore.nextSampleGeneration();
        try {
            OverlayMetricsStore.setSampleListener(m);
            OverlayMetricsStore.setOverlaySampleListener(o);
            OverlayMetricsStore.publishSample(new Sample(), "ROOT", old, 1L);
            assertEquals(0, monitor.get());
            assertEquals(0, overlay.get());
            OverlayMetricsStore.publishSample(new Sample(), "ROOT", gen, 2L);
            assertEquals(1, monitor.get());
            assertEquals(1, overlay.get());
            OverlayMetricsStore.removeSampleListener(m);
            OverlayMetricsStore.publishSample(new Sample(), "ROOT", gen, 3L);
            assertEquals(1, monitor.get());
            assertEquals(2, overlay.get());
            OverlayMetricsStore.removeOverlaySampleListener(o);
            OverlayMetricsStore.publishSample(new Sample(), "ROOT", gen, 4L);
            assertEquals(2, overlay.get());
        } finally {
            OverlayMetricsStore.removeSampleListener(m);
            OverlayMetricsStore.removeOverlaySampleListener(o);
            OverlayMetricsStore.nextSampleGeneration();
        }
    }

    @Test public void identicalOwnedReadingsStillReachMonitorButNotOverlay() {
        java.util.concurrent.atomic.AtomicInteger monitor = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger overlay = new java.util.concurrent.atomic.AtomicInteger();
        Runnable m = monitor::incrementAndGet, o = overlay::incrementAndGet;
        int gen = OverlayMetricsStore.nextSampleGeneration();
        OverlayMetricsStore store = new OverlayMetricsStore(null);
        try {
            OverlayMetricsStore.setSampleListener(m);
            OverlayMetricsStore.setOverlaySampleListener(o);
            Sample sample = new Sample();
            sample.fps = 60;
            assertEquals(true, store.publishOwnedSampleResolved(sample, "ROOT", gen, false, () -> "", () -> 1L));
            assertEquals(true, store.publishOwnedSampleResolved(sample, "ROOT", gen, false, () -> "", () -> 1L));
            assertEquals(2, monitor.get());
            assertEquals(1, overlay.get());
            sample.fps = 90;
            assertEquals(true, store.publishOwnedSampleResolved(sample, "ROOT", gen, false, () -> "", () -> 1L));
            assertEquals(2, overlay.get());
            assertEquals(true, store.publishOwnedSampleResolved(sample, "SHIZUKU", gen, false, () -> "", () -> 1L));
            assertEquals(3, overlay.get());
        } finally {
            OverlayMetricsStore.removeSampleListener(m);
            OverlayMetricsStore.removeOverlaySampleListener(o);
            OverlayMetricsStore.nextSampleGeneration();
        }
    }

    @Test public void overlayReplacementAndListenerFailureDoNotBreakMonitor() {
        java.util.concurrent.atomic.AtomicInteger monitor = new java.util.concurrent.atomic.AtomicInteger();
        Runnable m = monitor::incrementAndGet;
        Runnable old = () -> { throw new AssertionError("Old listener called"); };
        Runnable replacement = () -> { throw new IllegalStateException("UI failure"); };
        int gen = OverlayMetricsStore.nextSampleGeneration();
        try {
            OverlayMetricsStore.setSampleListener(m);
            OverlayMetricsStore.setOverlaySampleListener(old);
            OverlayMetricsStore.setOverlaySampleListener(replacement);
            OverlayMetricsStore.removeOverlaySampleListener(old);
            Sample sample = new Sample();
            OverlayMetricsStore.publishSample(sample, "ROOT", gen, 1L);
            assertEquals(1, monitor.get());
            assertSame(sample, OverlayMetricsStore.readSampleSnapshot().sample);
        } finally {
            OverlayMetricsStore.removeSampleListener(m);
            OverlayMetricsStore.removeOverlaySampleListener(replacement);
            OverlayMetricsStore.nextSampleGeneration();
        }
    }

    @Test public void oldMirrorCannotUnregisterReplacement() {
        java.util.concurrent.atomic.AtomicInteger first = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger second = new java.util.concurrent.atomic.AtomicInteger();
        Runnable old = first::incrementAndGet;
        Runnable replacement = second::incrementAndGet;
        int gen = OverlayMetricsStore.nextSampleGeneration();
        try {
            OverlayMetricsStore.setSampleListener(old);
            OverlayMetricsStore.setSampleListener(replacement);
            OverlayMetricsStore.removeSampleListener(old);
            OverlayMetricsStore.publishSample(new Sample(), "WADB", gen, 1L);
            assertEquals(0, first.get());
            assertEquals(1, second.get());
        } finally {
            OverlayMetricsStore.removeSampleListener(replacement);
            OverlayMetricsStore.nextSampleGeneration();
        }
    }

    @Test
    public void oldGenerationCannotPublishAfterInvalidation() {
        int oldGen = OverlayMetricsStore.nextSampleGeneration();
        int newGen = OverlayMetricsStore.nextSampleGeneration();

        Sample staleSample = new Sample();
        staleSample.fps = 60.0;
        OverlayMetricsStore.publishSample(staleSample, "ROOT", oldGen, 1000L);

        assertNull("Stale generation must not publish after invalidation",
                OverlayMetricsStore.readSampleSnapshot());

        Sample freshSample = new Sample();
        freshSample.fps = 120.0;
        OverlayMetricsStore.publishSample(freshSample, "ROOT", newGen, 2000L);

        OverlayMetricsStore.SampleSnapshot snap = OverlayMetricsStore.readSampleSnapshot();
        assertNotNull(snap);
        assertSame(freshSample, snap.sample);
        assertEquals(newGen, snap.generation);
        assertEquals(2000L, snap.timestampMs);
    }

    @Test
    public void nextGenerationClearsExistingSnapshot() {
        int gen = OverlayMetricsStore.nextSampleGeneration();
        OverlayMetricsStore.publishSample(new Sample(), "SHIZUKU", gen, 1000L);
        assertNotNull(OverlayMetricsStore.readSampleSnapshot());

        OverlayMetricsStore.nextSampleGeneration();
        assertNull(OverlayMetricsStore.readSampleSnapshot());
    }
    @Test
    public void appClaimInvalidatesServiceAndLateServiceStopDoesNotInvalidateApp() {
        OverlayMetricsStore.setAppSamplingNeeded(false);
        int service = OverlayMetricsStore.claimServiceSampling();
        try {
            OverlayMetricsStore.setAppSamplingNeeded(true);
            int app = OverlayMetricsStore.appSampleGeneration();
            org.junit.Assert.assertFalse(OverlayMetricsStore.isCurrentGeneration(service));
            assertEquals(0, OverlayMetricsStore.claimServiceSampling());
            OverlayMetricsStore.releaseServiceSampling(service);
            org.junit.Assert.assertTrue(OverlayMetricsStore.isCurrentGeneration(app));
            org.junit.Assert.assertFalse(new OverlayMetricsStore(null).publishOwnedSample(
                    new Sample(), "ROOT", service, false, ""));
            OverlayMetricsStore.setAppSamplingNeeded(false);
            org.junit.Assert.assertFalse(OverlayMetricsStore.isCurrentGeneration(app));
        } finally {
            OverlayMetricsStore.setAppSamplingNeeded(false);
        }
    }

    @Test public void displayRoundTripRejectsOldSamplesWithoutChangingOwner() {
        OverlayMetricsStore.setDisplayScope(0, 1000L);
        int gen = OverlayMetricsStore.nextSampleGeneration();
        try {
            Sample old = new Sample();
            old.displayScope = OverlayMetricsStore.displayScope();
            OverlayMetricsStore.publishSample(old, "ROOT", gen, 1000L);
            assertNotNull(OverlayMetricsStore.readSampleSnapshot());
            OverlayMetricsStore.setDisplayScope(15, 2000L);
            assertNull(OverlayMetricsStore.readSampleSnapshot());
            OverlayMetricsStore.setDisplayScope(0, 3000L);
            org.junit.Assert.assertFalse(OverlayMetricsStore.acceptsDisplaySample(old));
            org.junit.Assert.assertFalse(new OverlayMetricsStore(null).publishOwnedSample(old, "ROOT", gen));
            OverlayMetricsStore.publishSample(old, "ROOT", gen, 2000L);
            assertNull(OverlayMetricsStore.readSampleSnapshot());
            org.junit.Assert.assertTrue(OverlayMetricsStore.isCurrentGeneration(gen));
            Sample fresh = new Sample();
            fresh.displayScope = OverlayMetricsStore.displayScope();
            OverlayMetricsStore.publishSample(fresh, "ROOT", gen, 3000L);
            assertSame(fresh, OverlayMetricsStore.readSampleSnapshot().sample);
        } finally {
            OverlayMetricsStore.setDisplayScope(-1, 4000L);
        }
    }

    @Test public void perCoreReadingsPreserveMissingValuesAndPublishIndependentChanges() {
        OverlayMetricsStore store = new OverlayMetricsStore(null);
        store.publish(60, "SF Counter", 35, 16.7, new double[]{0, 70, -1},
                new double[]{1200, 2300, -1}, -1, -1, 50,
                -1, -1, -1, -1, -1, 50, -2, 6.2);
        String[] first = OverlayMetricsStore.renderSnapshot();
        assertEquals("0%", first[OverlayMetricsStore.CORE_USAGE_INDEX]);
        assertEquals("70%", first[OverlayMetricsStore.CORE_USAGE_INDEX + 1]);
        assertEquals("--%", first[OverlayMetricsStore.CORE_USAGE_INDEX + 2]);
        assertEquals("1200 MHz", first[OverlayMetricsStore.CORE_FREQ_INDEX]);
        assertEquals("-- MHz", first[OverlayMetricsStore.CORE_FREQ_INDEX + 2]);
        store.publish(60, "SF Counter", 35, 16.7, new double[]{70, 0, -1},
                new double[]{2300, 1200, -1}, -1, -1, 50,
                -1, -1, -1, -1, -1, 50, -2, 6.2);
        assertEquals("70%", OverlayMetricsStore.renderSnapshot()[OverlayMetricsStore.CORE_USAGE_INDEX]);
        assertEquals("2300 MHz", OverlayMetricsStore.renderSnapshot()[OverlayMetricsStore.CORE_FREQ_INDEX]);
        assertEquals("0%", first[OverlayMetricsStore.CORE_USAGE_INDEX]);
    }

    @Test public void ramGbSharesExistingSnapshotAndUpdatesIndependentlyOfPercent() {
        OverlayMetricsStore store = new OverlayMetricsStore(null);
        store.publish(60, "SF Counter", 35, 16.7, null, null, -1, -1, 50,
                -1, -1, -1, -1, -1, 50, -2, 6.2);
        String[] first = OverlayMetricsStore.renderSnapshot();
        assertEquals("50%", first[5]);
        assertEquals("6.2 GB", first[OverlayMetricsStore.RAM_GB_INDEX]);
        store.publish(60, "SF Counter", 35, 16.7, null, null, -1, -1, 50,
                -1, -1, -1, -1, -1, 50, -2, 6.3);
        assertEquals("6.3 GB", OverlayMetricsStore.renderSnapshot()[OverlayMetricsStore.RAM_GB_INDEX]);
        assertEquals("6.2 GB", first[OverlayMetricsStore.RAM_GB_INDEX]);
        store.publish(60, "SF Counter", 35, 16.7, null, null, -1, -1, 50,
                -1, -1, -1, -1, -1, 50, -2, -1);
        assertEquals("-- GB", OverlayMetricsStore.renderSnapshot()[OverlayMetricsStore.RAM_GB_INDEX]);
    }

    @Test public void batteryCurrentPreservesSignedOneZeroAndUnavailable() {
        OverlayMetricsStore store = new OverlayMetricsStore(null);
        double[] readings = {-850, 450, -1, 0, Double.NaN, 900};
        String[] expected = {"-850 mA", "450 mA", "-1 mA", "0 mA", "-- mA", "-- mA"};
        for (int i = 0; i < readings.length; i++) {
            store.publish(60, "", 35, 16.7, null, null, -1, -1, 50,
                    -1, -1, -1, -1, -1, 50, -1, 6.2, false, -1, -1, -1, -1, false,
                    readings[i], i != readings.length - 1);
            assertEquals(expected[i], OverlayMetricsStore.renderSnapshot()[OverlayMetricsStore.BATTERY_CURRENT_INDEX]);
        }
    }
    @org.junit.Test public void profileSampleEventsOnlyOnWadbEvidenceTransitions() {
        java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        Runnable listener = calls::incrementAndGet;
        int gen = OverlayMetricsStore.nextSampleGeneration();
        HardwareProfileEvents.SAMPLE.set(listener);
        try {
            OverlayMetricsStore.publishSample(new Sample(), "WADB", gen, 1000L);
            OverlayMetricsStore.publishSample(new Sample(), "WADB", gen, 2000L);
            org.junit.Assert.assertEquals(1, calls.get());
            OverlayMetricsStore.publishSample(new Sample(), "WADB", gen, 5000L);
            org.junit.Assert.assertEquals(2, calls.get());
            OverlayMetricsStore.publishSample(new Sample(), "ROOT", gen, 5500L);
            org.junit.Assert.assertEquals(3, calls.get());
            OverlayMetricsStore.publishSample(new Sample(), "ROOT", gen, 6000L);
            org.junit.Assert.assertEquals(3, calls.get());
        } finally {
            HardwareProfileEvents.SAMPLE.remove(listener);
            OverlayMetricsStore.nextSampleGeneration();
        }
    }
}
