package com.onyx.perfmonitor;

import android.widget.TextView;
import org.junit.Test;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class GfxInfoFallbackTest {
    private static final String PKG = "com.example.reader";
    private long now = 20_000_000_000L;
    private final FpsDetector detector = new FpsDetector(() -> now / 1_000_000L, () -> now);
    private final GfxInfoFallback fallback = new GfxInfoFallback();

    private static String window(long end, int frames, long period) {
        StringBuilder dump = new StringBuilder("Window: Reader\n---PROFILEDATA---\n"
                + "Flags,FrameTimelineVsyncId,IntendedVsync,Vsync,FrameCompleted,Extra,\n");
        for (int i = frames - 1; i >= 0; i--) {
            long t = end - period * i;
            dump.append("0,4,").append(t).append(',').append(t).append(',')
                    .append(t + 1_000_000).append(",0,\n");
        }
        return dump.append("---PROFILEDATA---\n").toString();
    }

    private class Probe implements FpsDetector.Shell {
        int calls;
        boolean scoped, counter, current = true;
        String layers = "";
        @Override public boolean preferSharedLayerDiscovery() { return true; }
        @Override public boolean fastStartupRecovery() { return true; }
        @Override public boolean displayScoped() { return scoped; }
        @Override public boolean probeCurrent() { return current; }
        @Override public String surfaceFlingerDump() {
            return counter ? "SurfaceView " + PKG + "\nframe=50\n" : "";
        }
        @Override public String surfaceFlingerLayers() { return layers; }
        @Override public String surfaceFlingerLatency(String layer) {
            StringBuilder dump = new StringBuilder("10000000\n");
            for (int i = 29; i >= 0; i--)
                dump.append("0 ").append(now - i * 10_000_000L).append(" 0\n");
            return dump.toString();
        }
        @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        @Override public String gfxInfo(String pkg) {
            calls++;
            return window(now - 5_000_000, 31, 16_666_667);
        }
    }

    @Test public void newestWindowWinsWithoutPoolingOrReplayingFrames() {
        String dump = window(now - 5_000_000, 31, 16_666_667)
                + window(now - 30_000_000, 21, 25_000_000);
        assertEquals(60, fallback.estimate(dump, now, 120), .01);
        assertEquals(-1, fallback.estimate(dump, now, 120), 0);
        fallback.reset();
        assertEquals(60, fallback.estimate(dump, now, 120), .01);
    }

    @Test public void rejectsStaleInvalidAndImpossibleFrames() {
        String dump = window(now - 5_000_000, 31, 16_666_667);
        for (String bad : new String[]{"", "permission denied", window(now - 500_000_000, 30, 16_666_667),
                window(now + 2_000_000_000L, 30, 16_666_667), window(now, 3, 100_000_000),
                dump.replace("0,4,", "1,4,"), dump.replace("FrameCompleted", "Unknown"),
                dump.replaceAll(",[0-9]+,0,\n", ",9223372036854775807,0,\n"),
                dump.substring(0, dump.length() - 6), window(now, 90, 5_000_000)})
            assertEquals(-1, fallback.estimate(bad, now, 120), 0);
    }

    @Test public void fallbackWaitsForRepeatedMissAndYieldsToRecoveredSurface() {
        Probe probe = new Probe();
        assertFalse(detector.detect(probe, PKG).valid());
        assertEquals(0, probe.calls);
        now += 600_000_000;
        FpsDetector.Result estimate = detector.detect(probe, PKG);
        assertTrue(estimate.estimated());
        assertEquals(60, estimate.fps, .01);
        assertTrue(estimate.frameIntervalsMs.isEmpty());
        assertEquals(-1, estimate.averageFrameTimeMs, 0);
        probe.layers = "SurfaceView " + PKG;
        now += 2_500_000_000L;
        FpsDetector.Result recovered = detector.detect(probe, PKG);
        assertTrue(recovered.valid());
        assertFalse(recovered.estimated());
        assertEquals(1, probe.calls);
    }

    @Test public void pendingAndIdleCountersSuppressFallback() {
        Probe probe = new Probe();
        probe.counter = true;
        assertTrue(detector.detect(probe, PKG).pending);
        for (int i = 0; i < 5; i++) {
            now += 500_000_000;
            assertEquals(0, detector.detect(probe, PKG).fps, 0);
        }
        assertEquals(0, probe.calls);
    }

    @Test public void noCrossPackageOrMultiDisplayEstimate() {
        Probe probe = new Probe();
        detector.detect(probe, PKG);
        now += 600_000_000;
        assertFalse(detector.detect(probe, "com.other.app").valid());
        probe.scoped = true;
        now += 600_000_000;
        assertFalse(detector.detect(probe, "com.other.app").valid());
        assertEquals(0, probe.calls);
    }

    @Test public void cancelledReadAndDeniedDumpGiveNoEstimate() {
        Probe cancelled = new Probe() {
            @Override public String gfxInfo(String pkg) {
                current = false;
                return super.gfxInfo(pkg);
            }
        };
        detector.detect(cancelled, PKG);
        now += 600_000_000;
        assertFalse(detector.detect(cancelled, PKG).valid());
        assertEquals(1, cancelled.calls);
        Probe denied = new Probe() {
            @Override public String gfxInfo(String pkg) {
                calls++;
                throw new SecurityException();
            }
        };
        for (int i = 0; i < 4; i++) {
            now += 100_000_000;
            assertFalse(detector.detect(denied, PKG).valid());
        }
        assertEquals(1, denied.calls);
    }

    @Test public void onlyAcceptsPackageNamesOnPrivilegedTransports() {
        assertTrue(WadbOfflineMain.valid("WG\t" + PKG));
        assertTrue(WadbLegacyQuery.handles("WG\t" + PKG));
        assertTrue(GfxInfoFallback.command(PKG).contains("gfxinfo " + PKG + " framestats"));
        for (String bad : new String[]{"", "-a", "a b", "a;id", "x\ny", "x\ty", "a".repeat(257)}) {
            assertNull(GfxInfoFallback.command(bad));
            assertFalse(WadbOfflineMain.valid("WG\t" + bad));
        }
    }

    @Test public void estimatesAreDisplayOnlyAndKeepPlainDigitsOnRecovery() {
        FpsDetector.Result estimate = new FpsDetector.Result(60, GfxInfoFallback.SOURCE, false);
        Sample sample = new Sample();
        sample.fps = 42;
        MonitoringEngine.applyLiveFps(sample, estimate);
        assertEquals(60, sample.estimatedFps, 0);
        assertEquals(-1, sample.fps, 0);
        assertEquals("none", sample.fpsSource);
        StringBuilder csv = new StringBuilder();
        SessionCsvFormatter.appendBasicMetrics(csv, sample);
        assertFalse(csv.toString().contains("60"));
        String[] published = new String[15];
        published[2] = "23.8 ms";
        OverlayReadingCache cache = new OverlayReadingCache();
        String[] live = cache.resolve(published, estimate);
        assertEquals("60", live[0]);
        assertEquals(GfxInfoFallback.SOURCE, live[11]);
        assertEquals("--.- ms", live[2]);
        FpsDetector.Result measured = new FpsDetector.Result(60, "SF Counter", false);
        String[] recovered = cache.resolve(published, measured);
        assertEquals("60", recovered[0]);
        assertEquals("SF Counter", recovered[11]);
        MonitoringEngine.applyLiveFps(sample, measured);
        assertEquals(-1, sample.estimatedFps, 0);
        assertEquals(60, sample.fps, 0);
    }

    @Test public void updatesContinuouslyAcrossQuietWindowsAndResumesAfterIdle() {
        long start = now;
        long idle = start + 60_000_000_000L;
        long resume = idle + 5_000_000_000L;
        Probe probe = new Probe() {
            @Override public String gfxInfo(String pkg) {
                if (now >= idle && now < resume)
                    return window(idle - 100_000_000, 31, 16_666_667);
                return super.gfxInfo(pkg);
            }
        };
        for (int i = 0; i < 200; i++) {
            FpsDetector.Result r = detector.detect(probe, PKG);
            if (i > 0 && (now < idle || now >= resume + 1_000_000_000L)) {
                assertTrue("Missing estimate at poll " + i, r.estimated());
                assertEquals(60, r.fps, .01);
            }
            if (now >= idle + 500_000_000L && now < resume) assertFalse(r.valid());
            now += MonitoringEngine.fpsPollDelayMs(false, false, false, false) * 1_000_000L;
        }
    }

    @Test public void aHealthyGameNeverPollsGfxInfoEvenWhileRecording() {
        Probe probe = new Probe();
        probe.layers = "SurfaceView " + PKG;
        boolean lastWasMiss = false;
        for (int i = 0; i < 80; i++) {
            if (i == 20) detector.beginFrameCapture(now);
            if (i == 60) detector.endFrameCapture();
            FpsDetector.Result r = detector.detect(probe, PKG);
            // An individual poll may probe another SF method during rediscovery.
            assertFalse("Lost the active layer", lastWasMiss && !r.valid());
            lastWasMiss = !r.valid();
            if (r.valid()) assertEquals(100, r.fps, .01);
            assertFalse(r.estimated());
            now += 450_000_000L;
        }
        assertEquals(0, probe.calls);
    }

    @Test public void switchAndReturnRequiresFreshDiscoveryAndDoesNotInheritBackoff() {
        Probe probe = new Probe() {
            @Override public String gfxInfo(String pkg) {
                if (PKG.equals(pkg)) return super.gfxInfo(pkg);
                return "";
            }
        };
        for (String pkg : new String[]{PKG, "com.other.app", PKG}) {
            assertFalse(detector.detect(probe, pkg).valid());
            now += 450_000_000L;
            assertEquals(PKG.equals(pkg), detector.detect(probe, pkg).estimated());
            now += 450_000_000L;
        }
        assertEquals(2, probe.calls);
    }

    @Test public void samePackageOnReplacementTransportDropsOldBackoff() {
        Probe denied = new Probe() {
            @Override public String gfxInfo(String pkg) { return ""; }
        };
        for (int i = 0; i < 10; i++) {
            assertFalse(detector.detect(denied, PKG).valid());
            now += 450_000_000L;
        }
        Probe fresh = new Probe();
        assertFalse(detector.detect(fresh, PKG).valid());
        now += 450_000_000L;
        assertTrue(detector.detect(fresh, PKG).estimated());
    }

    @Test public void parsesReorderedColumnsAndRejectsOversizedOrDuplicateData() {
        StringBuilder rows = new StringBuilder("---PROFILEDATA---\r\nFrameCompleted, Flags, IntendedVsync\r\n");
        for (int i = 15; i > 0; i--) {
            long time = now - i * 10_000_000;
            String line = (time + 2_000_000) + ",0," + time + "\r\n";
            rows.append(line).append(line).append("broken,0,missing\r\n");
        }
        String dump = rows + "---PROFILEDATA---";
        assertEquals(-1, fallback.estimate(dump + "x".repeat(GfxInfoFallback.MAX_CHARS), now, 120), 0);
        assertEquals(100, fallback.estimate(dump, now, 120), .01);
    }

    @Test public void estimateCannotReachEitherCsvOrSurviveDisabledFps() {
        Sample sample = new Sample();
        sample.app = PKG;
        MonitoringEngine.applyLiveFps(sample, new FpsDetector.Result(120, GfxInfoFallback.SOURCE, false));
        StringBuilder app = new StringBuilder(), overlay = new StringBuilder();
        SessionCsvFormatter.appendSample(app, sample);
        OverlaySessionRecorder.appendRow(overlay, sample);
        for (String row : new String[]{app.toString(), overlay.toString()}) {
            assertEquals("", row.split(",", -1)[3]);
            assertFalse(row.contains(GfxInfoFallback.SOURCE));
        }
        MonitoringEngine.applyMask(sample, MetricMask.NONE);
        assertEquals(-1, sample.estimatedFps, 0);
        assertEquals(-1, sample.fps, 0);
    }

    @Test public void publishedOverlayAndLiveCacheUseTheSamePlainThreeDigits() {
        int generation = OverlayMetricsStore.nextSampleGeneration();
        try {
            Sample sample = new Sample();
            FpsDetector.Result estimate = new FpsDetector.Result(119.8, GfxInfoFallback.SOURCE, false);
            MonitoringEngine.applyLiveFps(sample, estimate);
            OverlayMetricsStore store = new OverlayMetricsStore(null);
            assertTrue(store.publishOwnedSampleResolved(sample, "ROOT", generation, false, () -> "", () -> 1L));
            String[] published = OverlayMetricsStore.renderSnapshot();
            assertEquals("120", published[0]);
            assertEquals(GfxInfoFallback.SOURCE, published[11]);
            OverlayReadingCache cache = new OverlayReadingCache();
            assertSame(published, cache.resolve(published, estimate));
            MonitoringEngine.applyLiveFps(sample, null);
            assertTrue(store.publishOwnedSampleResolved(sample, "ROOT", generation, false, () -> "", () -> 2L));
            assertEquals("--", OverlayMetricsStore.renderSnapshot()[0]);
        } finally {
            OverlayMetricsStore.nextSampleGeneration();
        }
    }

    @Test public void monitorUsesPlainDigitsAndIdentifiesTheSourceSeparately() {
        Sample sample = new Sample();
        TextView number = mock(TextView.class);
        GlassStyle.TileTag tag = new GlassStyle.TileTag();
        tag.label = mock(TextView.class);
        when(number.getTag()).thenReturn(tag);
        when(number.getText()).thenReturn("");
        when(tag.label.getText()).thenReturn("");
        MonitoringEngine.applyLiveFps(sample, new FpsDetector.Result(119.8, GfxInfoFallback.SOURCE, false));
        MonitorSampleRenderer.renderFps(sample, number);
        verify(number).setText("120");
        verify(tag.label).setText("FPS · GFXINFO EST.");
        MonitoringEngine.applyLiveFps(sample, new FpsDetector.Result(120, "SF Counter", false));
        MonitorSampleRenderer.renderFps(sample, number);
        verify(number, times(2)).setText("120");
        verify(tag.label).setText("FPS · SF COUNT");
    }
}
