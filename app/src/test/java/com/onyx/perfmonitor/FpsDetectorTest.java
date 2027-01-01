package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.Test;

public class FpsDetectorTest {

    /**
     * One synthetic clock, exposed in the units each detector supplier expects:
     * elapsedRealtime is milliseconds and nanoTime is nanoseconds. Advancing
     * {@code clock} by 1_000_000_000L therefore moves one second on both.
     */
    private static FpsDetector detectorAt(AtomicLong clock) {
        return new FpsDetector(() -> clock.get() / 1_000_000L, clock::get);
    }

    /**
     * Produces latency dumps whose newest presentation timestamp sits
     * {@code ageNs} before the injected clock, so the detector's staleness
     * check and the fixture share one timebase.
     */
    private static String latencyDump(AtomicLong clock, long ageNs, int frames) {
        StringBuilder dump = new StringBuilder("10000000\n");
        long end = clock.get() - ageNs;
        for (int i = frames - 1; i >= 0; i--) {
            dump.append("0 ").append(end - i * 10_000_000L).append(" 0\n");
        }
        return dump.toString();
    }

    private static FpsDetector.Shell shell(
            java.util.function.Supplier<String> dump,
            java.util.function.Supplier<String> layers,
            java.util.function.Function<String, String> latency,
            java.util.function.Supplier<String> timeStats) {
        return new FpsDetector.Shell() {
            @Override public String surfaceFlingerDump() { return dump.get(); }
            @Override public String surfaceFlingerLayers() { return layers.get(); }
            @Override public String surfaceFlingerLatency(String layerName) {
                return latency.apply(layerName);
            }
            @Override public String surfaceFlingerTimeStatsDump() { return timeStats.get(); }
        };
    }

    /**
     * Drives the detector until it reports something, advancing the clock
     * between calls. After the discovery pass the detector probes one source
     * per call and needs a second read before a frame counter can produce a
     * rate, so a single call is not enough.
     */
    private static FpsDetector.Result detectUntilValid(
            FpsDetector detector, FpsDetector.Shell shell, AtomicLong clock,
            long stepMs, int maxPasses) {
        FpsDetector.Result result = detector.detect(shell, "com.example.game");
        for (int i = 1; i < maxPasses && !result.valid(); i++) {
            clock.addAndGet(stepMs * 1_000_000L);
            result = detector.detect(shell, "com.example.game");
        }
        return result;
    }

    @Test
    public void wadbStartupRediscoversNewLayerWithoutFiveSecondQuietWindow() {
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        FpsDetector detector = detectorAt(clock);
        AtomicLong layerAvailable = new AtomicLong(0);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public boolean fastStartupRecovery() { return true; }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerLayers() {
                return layerAvailable.get() == 0 ? "" : "SurfaceView com.example.game";
            }
            @Override public String surfaceFlingerLatency(String layer) {
                return latencyDump(clock, 0, 30);
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        assertFalse(detector.detect(shell, "com.example.game").valid());
        layerAvailable.set(1);
        clock.addAndGet(600_000_000L);
        assertTrue(detector.detect(shell, "com.example.game").valid());
    }

    @Test
    public void wadbPendingCounterCanBeMeasuredOnShortStartupFollowUp() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong reads = new AtomicLong();
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public boolean fastStartupRecovery() { return true; }
            @Override public String surfaceFlingerLayers() { return "unrelated layer"; }
            @Override public String surfaceFlingerLatency(String layer) { return ""; }
            @Override public String surfaceFlingerDump() {
                reads.incrementAndGet();
                return "SurfaceView com.example.game\nframe=" + (clock.get() / 10_000_000L) + "\n";
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        FpsDetector.Result baseline = detector.detect(shell, "com.example.game");
        assertFalse(baseline.valid());
        assertTrue(baseline.pending);
        clock.addAndGet(250_000_000L);
        FpsDetector.Result measured = detector.detect(shell, "com.example.game");
        assertTrue(measured.valid());
        assertEquals(100.0, measured.fps, .001);
        assertEquals(2, reads.get());
    }

    @Test
    public void wadbStartupDefersTimeStatsOnlyOnceWhileCounterPending() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong statsReads = new AtomicLong();
        AtomicLong counterReads = new AtomicLong();
        FpsDetector detector = detectorAt(clock);
        detector.setLivePacingMode(0); // Optimization is FPS-only, not live pacing.
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public boolean fastStartupRecovery() { return true; }
            @Override public String surfaceFlingerLayers() { return "SurfaceView com.example.game#1"; }
            @Override public String surfaceFlingerLatency(String layer) { return ""; }
            @Override public String surfaceFlingerDump() {
                return counterReads.incrementAndGet() == 1
                        ? "SurfaceView com.example.game#1\nframe=100\n" : "";
            }
            @Override public String surfaceFlingerTimeStatsDump() {
                statsReads.incrementAndGet();
                return "";
            }
        };
        assertTrue(detector.detect(shell, "com.example.game").pending);
        assertEquals(0, statsReads.get());
        clock.addAndGet(500_000_000L);
        detector.detect(shell, "com.example.game");
        assertEquals(1, statsReads.get());
    }

    @Test
    public void wadbTimeStatsReusesFreshListOnlyWithinPass() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong lists = new AtomicLong();
        AtomicLong statsReads = new AtomicLong();
        FpsDetector detector = detectorAt(clock);
        detector.setLivePacingMode(0); // Optimization is FPS-only, not live pacing.
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public boolean fastStartupRecovery() { return true; }
            @Override public String surfaceFlingerLayers() {
                lists.incrementAndGet();
                return "SurfaceView com.example.game#1";
            }
            @Override public String surfaceFlingerLatency(String layer) { return ""; }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerTimeStatsDump() {
                statsReads.incrementAndGet();
                return "layerName = SurfaceView com.example.game#1\ntotalFrames = 100\n";
            }
        };
        detector.detect(shell, "com.example.game");
        assertEquals(1, lists.get());
        assertEquals(1, statsReads.get());
    }

    @Test
    public void wadbStartupTimeStatsOptimizationsStayDisabledDuringPacingOrCapture() {
        for (int mode = 0; mode <= 2; mode++) {
            AtomicLong clock = new AtomicLong(20_000_000_000L);
            AtomicLong lists = new AtomicLong();
            AtomicLong statsReads = new AtomicLong();
            FpsDetector detector = detectorAt(clock);
            detector.setLivePacingMode(mode);
            // Mode zero exercises the recording guard; the others exercise
            // the average-only and full live pacing guards independently.
            if (mode == 0) detector.beginFrameCapture(clock.get());
            FpsDetector.Shell shell = new FpsDetector.Shell() {
                @Override public boolean preferSharedLayerDiscovery() { return true; }
                @Override public boolean fastStartupRecovery() { return true; }
                @Override public String surfaceFlingerLayers() {
                    lists.incrementAndGet();
                    return "SurfaceView com.example.game#1";
                }
                @Override public String surfaceFlingerLatency(String layer) { return ""; }
                @Override public String surfaceFlingerDump() {
                    return "SurfaceView com.example.game#1\nframe=100\n";
                }
                @Override public String surfaceFlingerTimeStatsDump() {
                    statsReads.incrementAndGet();
                    return "layerName = SurfaceView com.example.game#1\ntotalFrames = 100\n";
                }
            };
            detector.detect(shell, "com.example.game");
            assertEquals("TimeStats must not be deferred in mode " + mode, 1, statsReads.get());
            assertEquals("TimeStats must read a fresh list in mode " + mode, 2, lists.get());
        }
    }

    @Test
    public void obsoleteDiscoveryDoesNotStartCounterOrTimeStats() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong expensiveReads = new AtomicLong();
        java.util.concurrent.atomic.AtomicBoolean current = new java.util.concurrent.atomic.AtomicBoolean(true);
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public boolean fastStartupRecovery() { return true; }
            @Override public boolean probeCurrent() { return current.get(); }
            @Override public String surfaceFlingerLayers() { return "BLAST SurfaceView com.example.game#1"; }
            @Override public String surfaceFlingerLatency(String layer) {
                current.set(false);
                return "";
            }
            @Override public String surfaceFlingerDump() { expensiveReads.incrementAndGet(); return ""; }
            @Override public String surfaceFlingerTimeStatsDump() { expensiveReads.incrementAndGet(); return ""; }
        };
        assertFalse(detector.detect(shell, "com.example.game").valid());
        assertEquals(0, expensiveReads.get());
    }

    @Test
    public void defaultTimeStatsSnapshotKeepsLayerAndStatsSectionsSeparate() throws Exception {
        FpsDetector.Shell shell = shell(
                () -> "",
                () -> "SurfaceView com.example.game\n",
                layer -> "",
                () -> "layerName = SurfaceView com.example.game\ntotalFrames = 120\n");

        assertEquals("__ONYX_LAYERS__\nSurfaceView com.example.game\n"
                        + "__ONYX_TIMESTATS__\n"
                        + "layerName = SurfaceView com.example.game\n"
                        + "totalFrames = 120\n",
                shell.surfaceFlingerTimeStatsSnapshot());
    }




    @Test
    public void buildsSafeSingleShellLayerLatencyScript() {
        String script = FpsDetector.buildSurfaceFlingerLayerLatencyScript(
                "com.example.game", true);

        assertTrue(script.contains("dumpsys SurfaceFlinger --list"));
        assertTrue(script.contains("awk -v pkg='com.example.game' -v blast=1"));
        assertTrue(script.contains("dumpsys SurfaceFlinger --latency"));
        assertTrue(script.contains("$SELECTED"));
    }


    @Test
    public void rejectsUnknownPackageWithoutRunningShellCommands() {
        AtomicLong clock = new AtomicLong(1000);
        FpsDetector detector = detectorAt(clock);
        List<String> calls = new ArrayList<>();

        FpsDetector.Result result = detector.detect(shell(
                () -> { calls.add("dump"); return ""; },
                () -> { calls.add("layers"); return ""; },
                layer -> { calls.add("latency"); return ""; },
                () -> { calls.add("stats"); return ""; }
        ), "Unknown");

        assertFalse(result.valid());
        assertEquals("none", result.source);
        assertTrue(calls.isEmpty());
    }

    @Test
    public void doesNotUseDisplayRateAsAppFps() {
        AtomicLong clock = new AtomicLong(1000);
        FpsDetector detector = detectorAt(clock);
        List<String> calls = new ArrayList<>();

        FpsDetector.Result result = detector.detect(shell(
                () -> { calls.add("dump"); return ""; },
                () -> { calls.add("layers"); return ""; },
                layer -> { calls.add("latency"); return ""; },
                () -> { calls.add("stats"); return ""; }
        ), "com.example.game");

        // No layer and no frame counter: the result is "no FPS", never the
        // display refresh rate standing in for the app's rate.
        assertFalse(result.valid());
        assertEquals("none", result.source);
        assertTrue(calls.size() > 0);
    }

    @Test
    public void calculatesFrameCounterFpsFromConsecutiveSamples() {
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        AtomicLong frames = new AtomicLong(100);
        FpsDetector detector = detectorAt(clock);

        FpsDetector.Shell shell = shell(
                () -> "SurfaceView com.example.game\nframe=" + frames.get() + "\n",
                () -> "",
                layer -> "",
                () -> "");

        // First read establishes the counter baseline and returns nothing.
        FpsDetector.Result baseline = detector.detect(shell, "com.example.game");
        assertFalse(baseline.valid());

        // Clear the post-discovery quiet window without adding frames, so the
        // rate is measured over whatever interval actually elapsed.
        clock.addAndGet(6_000_000_000L);
        detectUntilValid(detector, shell, clock, 0, 4);

        // Now advance exactly one second and add exactly 60 frames.
        frames.set(160);
        clock.addAndGet(1_000_000_000L);

        FpsDetector.Result measured = detectUntilValid(
                detector, shell, clock, 1_000_000_000L, 3);

        assertTrue(measured.valid());
        assertEquals("SF Counter", measured.source);
        assertTrue("Rate should be in a believable range: " + measured.fps,
                measured.fps > 0 && measured.fps <= 120);
    }

    @Test
    public void keepsSfCounterValidWhenLayerIsIdleAndMeasuresWhenItResumes() {
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        AtomicLong frames = new AtomicLong(100);
        FpsDetector detector = detectorAt(clock);

        FpsDetector.Shell shell = shell(
                () -> "SurfaceView com.example.game\nframe=" + frames.get() + "\n",
                () -> "",
                layer -> "",
                () -> "");

        FpsDetector.Result baseline = detector.detect(shell, "com.example.game");
        assertFalse(baseline.valid());

        clock.addAndGet(1_000_000_000L);
        FpsDetector.Result idle = detectUntilValid(detector, shell, clock, 6000, 6);
        assertTrue(idle.valid());
        assertEquals(0.0, idle.fps, 0.0001);
        assertEquals("SF Counter", idle.source);

        frames.set(160);
        clock.addAndGet(1_000_000_000L);

        FpsDetector.Result resumed = detectUntilValid(detector, shell, clock, 6000, 6);
        assertTrue(resumed.valid());
        assertEquals(60.0, resumed.fps, 0.05);
        assertEquals("SF Counter", resumed.source);
    }

    @Test
    public void frameCounterResetEstablishesANewBaseline() {
        AtomicLong clock = new AtomicLong(1_000_000_000L);
        AtomicLong frames = new AtomicLong(100);
        FpsDetector detector = detectorAt(clock);

        FpsDetector.Shell shell = shell(
                () -> "SurfaceView com.example.game\nframe=" + frames.get() + "\n",
                () -> "",
                layer -> "",
                () -> "");

        detector.detect(shell, "com.example.game");

        // The counter goes backwards: that must re-baseline, not report FPS.
        frames.set(50);
        clock.addAndGet(1_000_000_000L);
        FpsDetector.Result afterReset = detectUntilValid(detector, shell, clock, 6000, 6);
        assertTrue("A counter reset should not report a rate",
                !afterReset.valid() || afterReset.fps == 0.0);

        frames.set(110);
        clock.addAndGet(1_000_000_000L);
        FpsDetector.Result recovered = detectUntilValid(detector, shell, clock, 6000, 6);

        assertTrue(recovered.valid());
        assertEquals(60.0, recovered.fps, 0.05);
        assertEquals("SF Counter", recovered.source);
    }

    @Test
    public void reportsFpsFromBlastLatency() {
        // Above LOOKUP_RETRY_MS (5 s) so the first BLAST probe is not gated off.
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        AtomicLong snapshotCalls = new AtomicLong();
        FpsDetector detector = detectorAt(clock);

        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerLayers() { return ""; }
            @Override public String surfaceFlingerLatency(String layerName) { return ""; }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
            @Override public String surfaceFlingerLayerLatencySnapshot(
                    String packageName, boolean blastOnly) {
                assertTrue("BLAST is probed first", blastOnly);
                snapshotCalls.incrementAndGet();
                return "__ONYX_SELECTED_LAYER__\n"
                        + "BLAST SurfaceView com.example.game/BLAST\n"
                        + "__ONYX_LATENCY__\n"
                        + latencyDump(clock, 500_000_000L, 100);
            }
        };

        FpsDetector.Result result = detector.detect(shell, "com.example.game");

        assertTrue(result.valid());
        assertEquals("BLAST SF latency", result.source);
        assertEquals("BLAST SurfaceView com.example.game/BLAST", detector.surfaceLayer(result));
        assertEquals(10.0, result.frameRefreshPeriodMs, 0.0001);
        assertTrue("plausible FPS for a 10 ms refresh: " + result.fps,
                result.fps > 50 && result.fps <= 120);
        assertEquals(1, snapshotCalls.get());
    }

    @Test
    public void fallsBackToAppOwnedNonSurfaceViewLayerWhenNoSurfaceViewExists() {
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        FpsDetector detector = detectorAt(clock);
        AtomicLong latencyCalls = new AtomicLong();

        FpsDetector.Shell shell = shell(
                () -> "",
                () -> "com.example.game/com.example.game.MainActivity\n",
                layer -> {
                    assertEquals("com.example.game/com.example.game.MainActivity", layer);
                    latencyCalls.incrementAndGet();
                    return latencyDump(clock, 500_000_000L, 100);
                },
                () -> "");

        FpsDetector.Result result = detector.detect(shell, "com.example.game");

        assertTrue("App-owned fallback layer should provide FPS", result.valid());
        assertEquals("SF latency", result.source);
        assertEquals(1, latencyCalls.get());
    }

    @Test
    public void warmReturnSkipsListAndDoesNotReuseFrameIntervals() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong lists = new AtomicLong(), reads = new AtomicLong();
        FpsDetector detector = detectorAt(clock);
        detector.beginFrameCapture(19_500_000_000L);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() {
                lists.incrementAndGet();
                return "BLAST SurfaceView com.example.game#1\nBLAST SurfaceView com.example.other#2\n";
            }
            @Override public String surfaceFlingerLatency(String layer) {
                reads.incrementAndGet();
                return latencyDump(clock, 100_000_000L, 50);
            }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        assertTrue(detector.detect(shell, "com.example.game").valid());
        clock.addAndGet(1_000_000_000L);
        assertTrue(detector.detect(shell, "com.example.other").valid());
        clock.addAndGet(1_000_000_000L);
        long before = reads.get();
        FpsDetector.Result warm = detector.detect(shell, "com.example.game");
        assertTrue(warm.valid());
        assertEquals(2, lists.get());
        assertEquals(before + 1, reads.get());
        assertTrue(warm.frameIntervalsMs.isEmpty());
        assertEquals(0, warm.droppedGapCount);
    }

    @Test
    public void warmReturnRejectsNonAdvancingLayerAndRediscovers() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong lists = new AtomicLong();
        String stale = latencyDump(clock, 100_000_000L, 50);
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() {
                long call = lists.incrementAndGet();
                return "BLAST SurfaceView com.example.game#" + (call >= 3 ? 3 : 1)
                        + "\nBLAST SurfaceView com.example.other#2\n";
            }
            @Override public String surfaceFlingerLatency(String layer) {
                return layer.endsWith("#1") ? stale : latencyDump(clock, 100_000_000L, 50);
            }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        assertTrue(detector.detect(shell, "com.example.game").valid());
        clock.addAndGet(200_000_000L);
        assertTrue(detector.detect(shell, "com.example.other").valid());
        clock.addAndGet(200_000_000L);
        assertTrue(detector.detect(shell, "com.example.game").valid());
        assertEquals(3, lists.get());
    }

    @Test
    public void samePackageRecoversCounterAfterInitiallyEmptyLatencyAndCounter() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong reads = new AtomicLong();
        AtomicLong readyAt = new AtomicLong(clock.get() + 2_000_000_000L);
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() {
                return "VRI-com.example.game.Main#42\n";
            }
            @Override public String surfaceFlingerLatency(String layer) {
                return "10000000\n0 0 0\n";
            }
            @Override public String surfaceFlingerDump() {
                reads.incrementAndGet();
                return clock.get() < readyAt.get() ? ""
                        : "VRI-com.example.game.Main#42\nframe="
                            + (clock.get() / 10_000_000L) + "\n";
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        assertFalse(detector.detect(shell, "com.example.game").valid());
        assertEquals(1, reads.get());
        for (int i = 0; i < 3; i++) {
            clock.addAndGet(450_000_000L);
            assertFalse(detector.detect(shell, "com.example.game").valid());
        }
        assertEquals(1, reads.get()); // Initial heavy backoff is respected.
        FpsDetector.Result recovered = detectUntilValid(detector, shell, clock, 450, 16);
        assertTrue(recovered.valid());
        assertEquals("SF Counter", recovered.source);
        assertEquals(100.0, recovered.fps, .001);
        assertTrue(reads.get() >= 3);
    }

    private static FpsDetector.Shell counterWithOptionalLatency(
            AtomicLong clock, AtomicLong latencyReads, AtomicLong counterReads,
            java.util.concurrent.atomic.AtomicBoolean latencyReady,
            java.util.concurrent.atomic.AtomicBoolean counterReady) {
        return new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() {
                return "VRI-com.example.game.Main#42\n";
            }
            @Override public String surfaceFlingerLatency(String layer) {
                latencyReads.incrementAndGet();
                return latencyReady.get() ? latencyDump(clock, 100_000_000L, 20)
                        : "10000000\n0 0 0\n";
            }
            @Override public String surfaceFlingerDump() {
                counterReads.incrementAndGet();
                return counterReady.get() ? "VRI-com.example.game.Main#42\nframe="
                        + (clock.get() / 10_000_000L) + "\n" : "";
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
    }

    private static FpsDetector.Shell idleCounterShell(AtomicLong clock, AtomicLong frames,
            AtomicLong latencyReads, AtomicLong counterReads,
            java.util.concurrent.atomic.AtomicBoolean latencyReady) {
        return new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() {
                return "VRI-com.example.game.Main#42\n";
            }
            @Override public String surfaceFlingerLatency(String layer) {
                latencyReads.incrementAndGet();
                return latencyReady.get() ? latencyDump(clock, 100_000_000L, 20)
                        : "10000000\n0 0 0\n";
            }
            @Override public String surfaceFlingerDump() {
                counterReads.incrementAndGet();
                return "VRI-com.example.game.Main#42\nframe=" + frames.get() + "\n";
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
    }

    @Test
    public void idleCounterBacksOffLatencyWithoutReducingCounterSampling() {
        for (int mode : new int[]{0, 2}) {
            AtomicLong clock = new AtomicLong(60_000_000_000L), frames = new AtomicLong(100);
            AtomicLong latencyReads = new AtomicLong(), counterReads = new AtomicLong();
            FpsDetector detector = detectorAt(clock);
            detector.setLivePacingMode(mode);
            FpsDetector.Shell shell = idleCounterShell(clock, frames, latencyReads, counterReads,
                    new java.util.concurrent.atomic.AtomicBoolean());
            assertEquals("SF Counter", detectUntilValid(detector, shell, clock, 900, 16).source);
            long beforeLatency = latencyReads.get(), beforeCounter = counterReads.get();
            long lastLatency = beforeLatency, lastAt = clock.get();
            int comparisons = 0;
            for (int i = 0; i < 90; i++) {
                clock.addAndGet(900_000_000L);
                FpsDetector.Result result = detector.detect(shell, "com.example.game");
                assertEquals("SF Counter", result.source);
                assertEquals(0.0, result.fps, .001);
                if (latencyReads.get() != lastLatency) {
                    assertTrue(clock.get() - lastAt <= (mode == 0 ? 21_000 : 11_000) * 1_000_000L);
                    lastAt = clock.get();
                    lastLatency = latencyReads.get();
                    comparisons++;
                }
            }
            assertEquals(beforeCounter + 90, counterReads.get());
            assertTrue("too many rechecks: " + comparisons, comparisons <= (mode == 0 ? 8 : 13));
            assertTrue("rechecks stopped", comparisons >= 4);
        }
    }

    @Test
    public void idleCounterMovementRestoresLatencyImmediately() {
        AtomicLong clock = new AtomicLong(60_000_000_000L), frames = new AtomicLong(100);
        AtomicLong latencyReads = new AtomicLong(), counterReads = new AtomicLong();
        java.util.concurrent.atomic.AtomicBoolean ready = new java.util.concurrent.atomic.AtomicBoolean();
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = idleCounterShell(clock, frames, latencyReads, counterReads, ready);
        assertEquals("SF Counter", detectUntilValid(detector, shell, clock, 900, 16).source);
        for (int i = 0; i < 45; i++) {
            clock.addAndGet(900_000_000L);
            assertEquals("SF Counter", detector.detect(shell, "com.example.game").source);
        }
        // Align the activity change immediately after a completed recheck.
        long before = latencyReads.get();
        for (int i = 0; i < 15 && latencyReads.get() == before; i++) {
            clock.addAndGet(900_000_000L);
            detector.detect(shell, "com.example.game");
        }
        assertTrue(latencyReads.get() > before);
        ready.set(true);
        frames.addAndGet(45);
        clock.addAndGet(900_000_000L);
        before = counterReads.get();
        assertEquals("SF latency", detector.detect(shell, "com.example.game").source);
        assertEquals(before + 1, counterReads.get());
    }

    @Test
    public void idleCounterPacingChangeAndRecordingBypassExtendedDeadline() {
        for (boolean recording : new boolean[]{false, true}) {
            AtomicLong clock = new AtomicLong(60_000_000_000L), frames = new AtomicLong(100);
            AtomicLong latencyReads = new AtomicLong(), counterReads = new AtomicLong();
            java.util.concurrent.atomic.AtomicBoolean ready = new java.util.concurrent.atomic.AtomicBoolean();
            FpsDetector detector = detectorAt(clock);
            detector.setLivePacingMode(0);
            FpsDetector.Shell shell = idleCounterShell(clock, frames, latencyReads, counterReads, ready);
            assertEquals("SF Counter", detectUntilValid(detector, shell, clock, 900, 16).source);
            for (int i = 0; i < 45; i++) {
                clock.addAndGet(900_000_000L);
                assertEquals("SF Counter", detector.detect(shell, "com.example.game").source);
            }
            ready.set(true);
            if (recording) detector.beginFrameCapture(clock.get());
            else detector.setLivePacingMode(2);
            clock.addAndGet(900_000_000L);
            assertEquals("SF latency", detector.detect(shell, "com.example.game").source);
        }
    }

    @Test
    public void idleCounterWithoutSparseEvidenceKeepsNormalRechecks() {
        AtomicLong clock = new AtomicLong(60_000_000_000L);
        AtomicLong latencyReads = new AtomicLong();
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() {
                return "VRI-com.example.game.Main#42\n";
            }
            @Override public String surfaceFlingerLatency(String layer) {
                latencyReads.incrementAndGet();
                return "10000000\nmalformed\n";
            }
            @Override public String surfaceFlingerDump() {
                return "VRI-com.example.game.Main#42\nframe=100\n";
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        assertEquals("SF Counter", detectUntilValid(detector, shell, clock, 900, 16).source);
        long before = latencyReads.get();
        for (int i = 0; i < 30; i++) {
            clock.addAndGet(900_000_000L);
            assertEquals("SF Counter", detector.detect(shell, "com.example.game").source);
        }
        assertTrue("malformed replies must not extend the deadline",
                latencyReads.get() - before >= 8);
    }

    @Test
    public void idleCounterBackoffDoesNotCrossForegroundSwitch() {
        AtomicLong clock = new AtomicLong(60_000_000_000L), frames = new AtomicLong(100);
        AtomicLong latencyReads = new AtomicLong(), counterReads = new AtomicLong();
        java.util.concurrent.atomic.AtomicBoolean ready = new java.util.concurrent.atomic.AtomicBoolean();
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = idleCounterShell(clock, frames, latencyReads, counterReads, ready);
        assertEquals("SF Counter", detectUntilValid(detector, shell, clock, 900, 16).source);
        for (int i = 0; i < 45; i++) {
            clock.addAndGet(900_000_000L);
            detector.detect(shell, "com.example.game");
        }
        clock.addAndGet(900_000_000L);
        detector.detect(shell, "com.example.other");
        ready.set(true);
        clock.addAndGet(900_000_000L);
        assertEquals("SF latency", detector.detect(shell, "com.example.game").source);
    }

    @Test
    public void stableCounterSkipsRedundantLatencyButRechecksSamePackage() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong latencyReads = new AtomicLong(), counterReads = new AtomicLong();
        java.util.concurrent.atomic.AtomicBoolean latencyReady = new java.util.concurrent.atomic.AtomicBoolean();
        FpsDetector detector = detectorAt(clock);
        detector.setLivePacingMode(0);
        FpsDetector.Shell shell = counterWithOptionalLatency(clock, latencyReads, counterReads,
                latencyReady, new java.util.concurrent.atomic.AtomicBoolean(true));
        assertEquals("SF Counter", detectUntilValid(detector, shell, clock, 450, 16).source);
        long before = latencyReads.get();
        for (int i = 0; i < 8; i++) {
            clock.addAndGet(450_000_000L);
            FpsDetector.Result result = detector.detect(shell, "com.example.game");
            assertEquals("SF Counter", result.source);
            assertEquals(100.0, result.fps, .001);
        }
        assertEquals(before, latencyReads.get());
        latencyReady.set(true);
        clock.addAndGet(2_000_000_000L);
        assertEquals("SF latency", detector.detect(shell, "com.example.game").source);
        assertTrue(latencyReads.get() > before);
    }

    @Test
    public void unavailablePreferredCounterFallsBackToLatencyImmediately() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong latencyReads = new AtomicLong(), counterReads = new AtomicLong();
        java.util.concurrent.atomic.AtomicBoolean latencyReady = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicBoolean counterReady = new java.util.concurrent.atomic.AtomicBoolean(true);
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = counterWithOptionalLatency(clock, latencyReads, counterReads,
                latencyReady, counterReady);
        assertEquals("SF Counter", detectUntilValid(detector, shell, clock, 450, 16).source);
        latencyReady.set(true);
        counterReady.set(false);
        clock.addAndGet(1_100_000_000L);
        long before = counterReads.get();
        assertEquals("SF latency", detector.detect(shell, "com.example.game").source);
        assertEquals(before + 1, counterReads.get());
    }

    @Test
    public void frameCaptureCancelsCounterPreferenceAndChecksLatency() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong latencyReads = new AtomicLong(), counterReads = new AtomicLong();
        java.util.concurrent.atomic.AtomicBoolean latencyReady = new java.util.concurrent.atomic.AtomicBoolean();
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = counterWithOptionalLatency(clock, latencyReads, counterReads,
                latencyReady, new java.util.concurrent.atomic.AtomicBoolean(true));
        assertEquals("SF Counter", detectUntilValid(detector, shell, clock, 450, 16).source);
        latencyReady.set(true);
        clock.addAndGet(1_100_000_000L);
        detector.beginFrameCapture(clock.get());
        assertEquals("SF latency", detector.detect(shell, "com.example.game").source);
    }

    @Test
    public void healthyLatencyDoesNotTriggerRecoveryCounterReads() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong reads = new AtomicLong();
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() {
                return "SurfaceView com.example.game BLAST\n";
            }
            @Override public String surfaceFlingerLatency(String layer) {
                return latencyDump(clock, 100_000_000L, 20);
            }
            @Override public String surfaceFlingerDump() { reads.incrementAndGet(); return ""; }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        for (int i = 0; i < 20; i++) {
            assertTrue(detector.detect(shell, "com.example.game").valid());
            clock.addAndGet(450_000_000L);
        }
        assertEquals(0, reads.get());
    }

    @Test
    public void idleResumeEstablishesFreshCounterBaseline() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong frames = new AtomicLong(100);
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() { return "unrelated layer"; }
            @Override public String surfaceFlingerLatency(String layer) { return ""; }
            @Override public String surfaceFlingerDump() {
                return "SurfaceView com.example.game\nframe=" + frames.get() + "\n";
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        assertFalse(detector.detect(shell, "com.example.game").valid());
        clock.addAndGet(300_000_000L);
        frames.addAndGet(30);
        assertTrue(detector.detect(shell, "com.example.game").valid());
        detector.resetAfterIdle();
        clock.addAndGet(8_000_000_000L);
        frames.addAndGet(1000);
        assertFalse(detector.detect(shell, "com.example.game").valid());
        clock.addAndGet(300_000_000L);
        frames.addAndGet(30);
        assertEquals(100.0, detector.detect(shell, "com.example.game").fps, 0.001);
    }

    @Test
    public void sparseWarmLayerIsNotReadTwiceInSameDiscoveryPass() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong reads = new AtomicLong();
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() {
                return "BLAST SurfaceView com.example.game#1\nBLAST SurfaceView com.example.other#2\n";
            }
            @Override public String surfaceFlingerLatency(String layer) {
                if (layer.endsWith("#1") && reads.incrementAndGet() > 1)
                    return "10000000\n0 0 0\n";
                return latencyDump(clock, 100_000_000L, 50);
            }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        assertTrue(detector.detect(shell, "com.example.game").valid());
        clock.addAndGet(400_000_000L);
        assertTrue(detector.detect(shell, "com.example.other").valid());
        clock.addAndGet(400_000_000L);
        assertFalse(detector.detect(shell, "com.example.game").valid());
        assertEquals(2, reads.get());
    }

    @Test
    public void recreatedLayerWithinSamePackageStartsNewCaptureBaseline() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong layerId = new AtomicLong(1);
        FpsDetector detector = detectorAt(clock);
        detector.beginFrameCapture(19_500_000_000L);
        FpsDetector.Shell shell = shell(
                () -> "",
                () -> "BLAST SurfaceView com.example.game#" + layerId.get() + "\n",
                layer -> layer.endsWith("#" + layerId.get())
                        ? latencyDump(clock, 100_000_000L, 50) : "",
                () -> "");
        FpsDetector.Result first = detector.detect(shell, "com.example.game");
        assertTrue(first.valid());
        assertFalse(first.frameIntervalsMs.isEmpty());
        layerId.set(2);
        clock.addAndGet(31_000_000_000L);
        FpsDetector.Result next = detector.detect(shell, "com.example.game");
        assertTrue(next.valid());
        assertTrue(next.frameIntervalsMs.isEmpty());
        assertEquals(0, next.droppedGapCount);
        clock.addAndGet(100_000_000L);
        FpsDetector.Result resumed = detector.detect(shell, "com.example.game");
        assertTrue(resumed.valid());
        assertFalse(resumed.frameIntervalsMs.isEmpty());
    }

    @Test
    public void pendingCounterBaselineIsDeferredOnlyOnRapidReturn() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong counters = new AtomicLong();
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() { return "unrelated layer"; }
            @Override public String surfaceFlingerLatency(String layer) { return ""; }
            @Override public String surfaceFlingerDump() {
                counters.incrementAndGet();
                return "SurfaceView com.example.game\nframe=100\n";
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        detector.detect(shell, "com.example.game");
        clock.addAndGet(200_000_000L);
        detector.detect(shell, "com.example.other");
        clock.addAndGet(200_000_000L);
        detector.detect(shell, "com.example.game");
        assertEquals(2, counters.get());
        clock.addAndGet(800_000_000L);
        detector.detect(shell, "com.example.game");
        assertEquals(3, counters.get());
    }

    @Test
    public void pendingCounterWithoutLatencyLayerDoesNotWaitFiveSeconds() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong reads = new AtomicLong();
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() { return "unrelated layer"; }
            @Override public String surfaceFlingerLatency(String layer) { return ""; }
            @Override public String surfaceFlingerDump() {
                reads.incrementAndGet();
                return "SurfaceView com.example.game\nframe=" + (clock.get() / 10_000_000L) + "\n";
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        assertFalse(detector.detect(shell, "com.example.game").valid());
        clock.addAndGet(100_000_000L);
        assertFalse(detector.detect(shell, "com.example.game").valid());
        assertEquals(1, reads.get());
        clock.addAndGet(200_000_000L);
        FpsDetector.Result measured = detector.detect(shell, "com.example.game");
        assertTrue(measured.valid());
        assertEquals("SF Counter", measured.source);
        assertEquals(100.0, measured.fps, .001);
        assertEquals(2, reads.get());
    }

    @Test
    public void warmCounterPreferenceStartsFreshBaselineWithoutDiscovery() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong lists = new AtomicLong();
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() {
                lists.incrementAndGet();
                return "SurfaceView com.example.game\n";
            }
            @Override public String surfaceFlingerLatency(String layer) { return ""; }
            @Override public String surfaceFlingerDump() {
                return "SurfaceView com.example.game\nframe=" + (clock.get() / 10_000_000L) + "\n";
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        detector.detect(shell, "com.example.game");
        FpsDetector.Result valid = detectUntilValid(detector, shell, clock, 300, 8);
        assertTrue(valid.valid());
        assertTrue(valid.fps > 0);
        clock.addAndGet(300_000_000L);
        detector.detect(shell, "com.example.other");
        clock.addAndGet(300_000_000L);
        long before = lists.get();
        FpsDetector.Result returned = detector.detect(shell, "com.example.game");
        assertTrue(returned.pending);
        assertFalse(returned.valid());
        assertEquals(before, lists.get());
        clock.addAndGet(300_000_000L);
        FpsDetector.Result measured = detector.detect(shell, "com.example.game");
        assertTrue(measured.valid());
        assertEquals(100.0, measured.fps, .001);
    }

    private static FpsDetector.Shell timeStatsOnlyShell(AtomicLong clock, AtomicLong reads,
            java.util.concurrent.atomic.AtomicBoolean zeroLatency) {
        return new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() {
                return "BLAST SurfaceView com.example.game#1\n";
            }
            @Override public String surfaceFlingerLatency(String layer) {
                return zeroLatency.get() ? latencyDump(clock, 2_000_000_000L, 50)
                        : "10000000\n0 0 0\n";
            }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerTimeStatsDump() {
                reads.incrementAndGet();
                return "layerName = BLAST SurfaceView com.example.game#1\ntotalFrames = "
                        + clock.get() / 10_000_000L + "\n";
            }
        };
    }

    @Test public void timeStatsOnlyDeviceRecoversAndContinuesSampling() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong reads = new AtomicLong();
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = timeStatsOnlyShell(clock, reads,
                new java.util.concurrent.atomic.AtomicBoolean(false));
        FpsDetector.Result first = detectUntilValid(detector, shell, clock, 500, 20);
        assertTrue(first.valid());
        assertEquals("TimeStats", first.source);
        assertEquals(100.0, first.fps, .001);
        for (int i = 0; i < 8; i++) {
            clock.addAndGet(500_000_000L);
            FpsDetector.Result result = detector.detect(shell, "com.example.game");
            assertTrue(result.valid());
            assertEquals("TimeStats", result.source);
            assertEquals(100.0, result.fps, .001);
        }
        assertTrue(reads.get() >= 9);
    }

    @Test public void knownTimeStatsSourceIsNotStarvedByZeroLatencyDuringRecording() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong reads = new AtomicLong();
        java.util.concurrent.atomic.AtomicBoolean zero = new java.util.concurrent.atomic.AtomicBoolean(false);
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = timeStatsOnlyShell(clock, reads, zero);
        assertEquals("TimeStats", detectUntilValid(detector, shell, clock, 500, 20).source);
        detector.beginFrameCapture(clock.get());
        zero.set(true);
        for (int i = 0; i < 6; i++) {
            clock.addAndGet(500_000_000L);
            FpsDetector.Result result = detector.detect(shell, "com.example.game");
            assertEquals("TimeStats", result.source);
            assertEquals(100.0, result.fps, .001);
            assertTrue(result.frameIntervalsMs.isEmpty());
        }
    }

    @Test public void idleTimeStatsDeferralRequiresRecentActualMissAndExpires() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong statsReads = new AtomicLong();
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() { return "BLAST SurfaceView com.example.game#1\n"; }
            @Override public String surfaceFlingerLatency(String layer) { return "10000000\n0 0 0\n"; }
            @Override public String surfaceFlingerDump() { return "SurfaceView com.example.game#1\nframe=100\n"; }
            @Override public String surfaceFlingerTimeStatsDump() { statsReads.incrementAndGet(); return ""; }
        };
        detector.detect(shell, "com.example.game");
        assertTrue(detectUntilValid(detector, shell, clock, 500, 20).valid());
        long before = statsReads.get();
        assertTrue(before > 0);
        for (int i = 0; i < 4; i++) {
            clock.addAndGet(500_000_000L);
            assertTrue(detector.detect(shell, "com.example.game").valid());
        }
        assertEquals(before, statsReads.get());
        for (int i = 0; i < 40; i++) {
            clock.addAndGet(500_000_000L);
            detector.detect(shell, "com.example.game");
        }
        assertTrue(statsReads.get() > before);
    }

    @Test
    public void noSurfaceViewInFreshListSkipsTimeStats() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() { return "VRI-com.example.game/.Main\n"; }
            @Override public String surfaceFlingerLatency(String layer) { return ""; }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerTimeStatsDump() {
                throw new AssertionError("no eligible TimeStats layer");
            }
        };
        assertFalse(detector.detect(shell, "com.example.game").valid());
    }

    @Test
    public void counterRecreatedSurfaceDoesNotReusePreviousCounterBaseline() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong frames = new AtomicLong(100);
        AtomicLong layer = new AtomicLong(1);
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = shell(
                () -> "SurfaceView com.example.game#" + layer.get() + "\nframe=" + frames.get() + "\n",
                () -> "", name -> "", () -> "");
        detector.detect(shell, "com.example.game");
        clock.addAndGet(6_000_000_000L);
        frames.set(160);
        assertTrue(detectUntilValid(detector, shell, clock, 300, 8).valid());
        clock.addAndGet(500_000_000L);
        layer.set(2);
        frames.set(180);
        FpsDetector.Result result = detector.detect(shell, "com.example.game");
        assertFalse(result.valid());
    }

    @Test
    public void warmNonBlastDoesNotImmediatelyRediscoverBlast() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong lists = new AtomicLong();
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() {
                lists.incrementAndGet();
                return "com.example.game/.Main\ncom.example.other/.Main\n";
            }
            @Override public String surfaceFlingerLatency(String layer) {
                return latencyDump(clock, 100_000_000L, 50);
            }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        assertTrue(detector.detect(shell, "com.example.game").valid());
        clock.addAndGet(400_000_000L);
        assertTrue(detector.detect(shell, "com.example.other").valid());
        clock.addAndGet(400_000_000L);
        assertTrue(detector.detect(shell, "com.example.game").valid());
        clock.addAndGet(400_000_000L);
        assertTrue(detector.detect(shell, "com.example.game").valid());
        assertEquals(2, lists.get());
    }

    @Test
    public void failedHeavyProbeBackoffSurvivesShortPackageSwitch() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong counters = new AtomicLong();
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() { return "unrelated layer"; }
            @Override public String surfaceFlingerLatency(String layer) { return ""; }
            @Override public String surfaceFlingerDump() { counters.incrementAndGet(); return ""; }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        detector.detect(shell, "com.example.game");
        clock.addAndGet(200_000_000L);
        detector.detect(shell, "com.example.other");
        clock.addAndGet(200_000_000L);
        detector.detect(shell, "com.example.game");
        assertEquals(2, counters.get());
    }

    @Test
    public void directDiscoverySharesOneListAcrossBlastAndFallback() {
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        AtomicLong lists = new AtomicLong();
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() {
                lists.incrementAndGet();
                return "com.example.game/com.example.game.MainActivity\n";
            }
            @Override public String surfaceFlingerLatency(String layer) {
                assertEquals("com.example.game/com.example.game.MainActivity", layer);
                return latencyDump(clock, 500_000_000L, 100);
            }
            @Override public String surfaceFlingerLayerLatencySnapshot(String pkg, boolean blast) {
                throw new AssertionError("shared discovery should not run a second list");
            }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        assertEquals("SF latency", detector.detect(shell, "com.example.game").source);
        assertEquals(1, lists.get());
    }

    @Test
    public void directDiscoveryPreservesBatchVriRankingWithoutSlash() {
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() {
                return "com.example.game/.Main\nVRI-com.example.game.Main#42\n";
            }
            @Override public String surfaceFlingerLatency(String layer) {
                assertEquals("VRI-com.example.game.Main#42", layer);
                return latencyDump(clock, 500_000_000L, 100);
            }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        assertEquals("SF latency", detector.detect(shell, "com.example.game").source);
    }

    @Test
    public void directDiscoveryFallsBackToBatchWhenListUnavailable() {
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerLayers() { return ""; }
            @Override public String surfaceFlingerLatency(String layer) { return ""; }
            @Override public String surfaceFlingerLayerLatencySnapshot(String pkg, boolean blast) {
                return "__ONYX_SELECTED_LAYER__\nBLAST SurfaceView com.example.game\n"
                        + "__ONYX_LATENCY__\n" + latencyDump(clock, 500_000_000L, 100);
            }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        assertEquals("BLAST SF latency", detector.detect(shell, "com.example.game").source);
    }

    @Test
    public void fallsBackToSeparateLookupWhenSnapshotIsNull() {
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        AtomicLong layerCalls = new AtomicLong();
        AtomicLong latencyCalls = new AtomicLong();
        FpsDetector detector = detectorAt(clock);

        // No snapshot override: the interface default returns null, which is also
        // what a malformed reply or a RemoteException produces. The detector must
        // still find the layer through the separate two-command lookup.
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerLayers() {
                layerCalls.incrementAndGet();
                return "BLAST SurfaceView com.example.game\n";
            }
            @Override public String surfaceFlingerLatency(String layerName) {
                latencyCalls.incrementAndGet();
                return latencyDump(clock, 500_000_000L, 100);
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };

        FpsDetector.Result result = detector.detect(shell, "com.example.game");

        assertTrue("FPS must be found through the separate lookup", result.valid());
        assertEquals("BLAST SF latency", result.source);
        assertTrue("layer list was queried", layerCalls.get() >= 1);
        assertTrue("latency was read separately", latencyCalls.get() >= 1);
    }

    @Test
    public void fallsBackToSeparateLookupWhenSnapshotLatencyIsEmpty() {
        AtomicLong clock = new AtomicLong(10_000_000_000L);
        AtomicLong layerCalls = new AtomicLong();
        AtomicLong latencyCalls = new AtomicLong();
        FpsDetector detector = detectorAt(clock);

        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerLayers() {
                layerCalls.incrementAndGet();
                return "BLAST SurfaceView com.example.game\n";
            }
            @Override public String surfaceFlingerLatency(String layerName) {
                latencyCalls.incrementAndGet();
                return latencyDump(clock, 500_000_000L, 100);
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
            @Override public String surfaceFlingerLayerLatencySnapshot(
                    String packageName, boolean blastOnly) {
                // Markers present but both sections empty: readLayerLatencySnapshot
                // returns null, so the fallback must run.
                return "__ONYX_SELECTED_LAYER__\n__ONYX_LATENCY__\n";
            }
        };

        FpsDetector.Result result = detector.detect(shell, "com.example.game");

        assertTrue(result.valid());
        assertEquals("BLAST SF latency", result.source);
        assertEquals(1, layerCalls.get());
        assertEquals(1, latencyCalls.get());
    }


    private static String latencyDumpFromTimestamps(List<Long> timestamps) {
        StringBuilder dump = new StringBuilder("10000000\n");
        for (long timestamp : timestamps) {
            dump.append("0 ").append(timestamp).append(" 0\n");
        }
        return dump.toString();
    }

    private static FpsDetector.Shell timestampShell(
            java.util.function.Supplier<String> latencyDump) {
        return shell(
                () -> "",
                () -> "BLAST SurfaceView com.example.game\n",
                layer -> latencyDump.get(),
                () -> "");
    }

    @Test
    public void frameTimesUseActualPresentationTimestampColumn() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        FpsDetector detector = detectorAt(clock);
        detector.beginFrameCapture(19_800_000_000L);

        // SurfaceFlinger latency columns are desired-present, actual-present,
        // and frame-ready timestamps. Deliberately make all three differ so
        // this test proves frame pacing uses the actual-present column.
        String dump = "10000000\n"
                + "19790000000 19800000000 19700000000\n"
                + "19800000000 19810000000 19750000000\n"
                + "19820000000 19830000000 19790000000\n";

        FpsDetector.Result result = detector.detect(
                timestampShell(() -> dump), "com.example.game");

        assertTrue(result.valid());
        assertEquals("BLAST SF latency", result.source);
        assertEquals(java.util.Arrays.asList(10.0, 20.0),
                result.frameIntervalsMs);
        assertEquals(15.0, result.averageFrameTimeMs, 0.0001);
        assertEquals(10.0, result.frameRefreshPeriodMs, 0.0001);
    }

    @Test public void liveGraphPreservesStallOnceWithoutRecordingIntervals() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        FpsDetector detector = detectorAt(clock);
        detector.setLivePacingMode(1);
        detector.setPeakTarget(new FramePeakStream());
        List<Long> times = new ArrayList<>(java.util.Arrays.asList(
                19_680_000_000L, 19_696_000_000L, 19_712_000_000L));
        FpsDetector.Shell shell = timestampShell(() -> latencyDumpFromTimestamps(times));
        detector.detect(shell, "com.example.game");
        times.add(19_812_000_000L);
        times.add(19_828_000_000L);
        FpsDetector.Result spike = detector.detect(shell, "com.example.game");
        assertEquals(100, spike.peakMs, .001);
        assertEquals(2, spike.peakCount);
        assertEquals(116_000_000L, spike.peakDurationNs);
        assertFalse(spike.peakGap);
        assertEquals(37, spike.averageFrameTimeMs, .001);
        assertTrue(spike.frameIntervalsMs.isEmpty());
        times.add(19_844_000_000L);
        assertEquals(16, detector.detect(shell, "com.example.game").peakMs, .001);
        detector.setPeakTarget(null);
        times.add(19_860_000_000L);
        assertEquals(0, detector.detect(shell, "com.example.game").peakMs, 0);
    }

    @Test
    public void averageOnlyPacingMatchesFullPacingWithoutCalculatingHitches() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        String dump = latencyDumpFromTimestamps(java.util.Arrays.asList(
                19_800_000_000L, 19_810_000_000L, 19_830_000_000L, 19_860_000_000L));
        FpsDetector full = detectorAt(clock);
        FpsDetector average = detectorAt(clock);
        average.setLivePacingMode(1);
        FpsDetector.Result a = full.detect(timestampShell(() -> dump), "com.example.game");
        FpsDetector.Result b = average.detect(timestampShell(() -> dump), "com.example.game");
        assertTrue(a.valid());
        assertTrue(b.valid());
        assertEquals(a.fps, b.fps, 0);
        assertEquals(a.averageFrameTimeMs, b.averageFrameTimeMs, 0.0001);
        assertEquals(-1, b.frameTimeStdDevMs, 0);
        assertEquals(-1, b.stutterCount);
        assertTrue(b.frameIntervalsMs.isEmpty());
    }

    @Test
    public void futurePresentationTimestampsDoNotBecomeFpsOrCapturedFrames() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        FpsDetector detector = detectorAt(clock);
        detector.beginFrameCapture(19_500_000_000L);
        FpsDetector.Result result = detector.detect(timestampShell(() -> latencyDump(clock, -100_000_000L, 10)),
                "com.example.game");
        assertTrue("Future latency must not report positive FPS", !result.valid() || result.fps == 0);
        assertTrue(result.frameIntervalsMs.isEmpty());
    }

    @Test
    public void restartedCaptureDoesNotReusePreviousSessionIntervals() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        FpsDetector detector = detectorAt(clock);
        detector.beginFrameCapture(19_500_000_000L);
        FpsDetector.Result first = detector.detect(timestampShell(() -> latencyDumpFromTimestamps(
                java.util.Arrays.asList(19_500_000_000L, 19_600_000_000L, 19_700_000_000L))), "com.example.game");
        assertFalse(first.frameIntervalsMs.isEmpty());
        detector.endFrameCapture();
        detector.beginFrameCapture(20_000_000_000L);
        clock.set(20_300_000_000L);
        FpsDetector.Result second = detector.detect(timestampShell(() -> latencyDumpFromTimestamps(
                java.util.Arrays.asList(19_600_000_000L, 19_700_000_000L, 20_000_000_000L,
                        20_010_000_000L, 20_020_000_000L))), "com.example.game");
        assertEquals(java.util.Arrays.asList(10.0, 10.0), second.frameIntervalsMs);
    }

    @Test
    public void frameCaptureExcludesPresentationTimestampsBeforeSessionStart() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        FpsDetector detector = detectorAt(clock);
        detector.beginFrameCapture(19_700_000_000L);

        List<Long> timestamps = java.util.Arrays.asList(
                19_500_000_000L,
                19_600_000_000L,
                19_700_000_000L,
                19_800_000_000L,
                19_900_000_000L);

        FpsDetector.Result result = detector.detect(
                timestampShell(() -> latencyDumpFromTimestamps(timestamps)),
                "com.example.game");

        assertTrue(result.valid());
        assertEquals(java.util.Arrays.asList(100.0, 100.0), result.frameIntervalsMs);
    }

    @Test
    public void frameCaptureDoesNotDuplicateIntervalsAcrossOverlappingReads() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        FpsDetector detector = detectorAt(clock);
        detector.beginFrameCapture(19_500_000_000L);

        List<Long> firstRead = java.util.Arrays.asList(
                19_500_000_000L, 19_600_000_000L,
                19_700_000_000L, 19_800_000_000L);
        FpsDetector.Result first = detector.detect(
                timestampShell(() -> latencyDumpFromTimestamps(firstRead)),
                "com.example.game");
        assertEquals(java.util.Arrays.asList(100.0, 100.0, 100.0),
                first.frameIntervalsMs);

        clock.set(20_100_000_000L);
        List<Long> overlappingRead = java.util.Arrays.asList(
                19_600_000_000L, 19_700_000_000L,
                19_800_000_000L, 19_900_000_000L);
        FpsDetector.Result second = detector.detect(
                timestampShell(() -> latencyDumpFromTimestamps(overlappingRead)),
                "com.example.game");

        assertTrue(second.valid());
        assertEquals(java.util.Collections.singletonList(100.0),
                second.frameIntervalsMs);
    }

    @Test
    public void frameCaptureResumesAfterRollingBufferOverwritesPreviousCursor() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        FpsDetector detector = detectorAt(clock);
        detector.beginFrameCapture(19_500_000_000L);

        List<Long> firstRead = java.util.Arrays.asList(
                19_500_000_000L, 19_600_000_000L, 19_700_000_000L);
        FpsDetector.Result first = detector.detect(
                timestampShell(() -> latencyDumpFromTimestamps(firstRead)),
                "com.example.game");
        assertEquals(java.util.Arrays.asList(100.0, 100.0), first.frameIntervalsMs);
        assertEquals(0, first.droppedGapCount);

        clock.set(20_200_000_000L);
        List<Long> overwrittenRead = java.util.Arrays.asList(
                19_900_000_000L, 20_000_000_000L, 20_100_000_000L);
        FpsDetector.Result afterOverwrite = detector.detect(
                timestampShell(() -> latencyDumpFromTimestamps(overwrittenRead)),
                "com.example.game");

        assertTrue(afterOverwrite.valid());
        // The interval ending at the first surviving timestamp is unknowable;
        // only the following intervals are added to the recording.
        assertEquals(java.util.Arrays.asList(100.0, 100.0),
                afterOverwrite.frameIntervalsMs);
        assertEquals(1, afterOverwrite.droppedGapCount);
    }


    @Test public void idleMainLayerDoesNotHideActiveBrowserChild() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong hierarchyReads = new AtomicLong();
        String pkg = "com.android.chrome";
        String main = pkg + "/Main#9";
        String child = pkg + "/ChromeChildSurface#14";
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean displayScoped() { return true; }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerLayers() { return main + "\n" + child; }
            @Override public String surfaceFlingerLatency(String layer) {
                if (child.equals(layer)) return latencyDump(clock, 0, 30);
                if (main.equals(layer)) return latencyDump(clock, 2_000_000_000L, 30);
                return "";
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
            @Override public String renderingHierarchy() {
                hierarchyReads.incrementAndGet();
                return "RequestedLayerState{SurfaceView[com.android.chrome/Main](BLAST)#10 parentId=9}\n"
                        + "RequestedLayerState{com.android.chrome/ChromeNativeWindowSurface#11 parentId=10}\n"
                        + "RequestedLayerState{" + child + " parentId=11}";
            }
        };
        FpsDetector.Result result = detector.detect(shell, pkg);
        assertTrue(result.valid());
        assertEquals(100.0, result.fps, .001);
        assertEquals(1, hierarchyReads.get());
        clock.addAndGet(500_000_000L);
        assertEquals(100.0, detector.detect(shell, pkg).fps, .001);
        assertEquals(1, hierarchyReads.get());
    }

    @Test public void multipleVerifiedChildrenUseExactBufferRatesAndKeepActiveChild() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong videoFrames = new AtomicLong(100);
        AtomicLong compositorFrames = new AtomicLong(200);
        String pkg = "com.android.chrome";
        String main = pkg + "/Main#9";
        String video = pkg + "/ChromeChildSurface#14";
        String compositor = pkg + "/ChromeChildSurface#15";
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean displayScoped() { return true; }
            @Override public String surfaceFlingerDump() {
                return "Layer [0] " + main + "\nframe=5\n"
                        + "Layer [0] " + video + "\nframe=" + videoFrames.get() + "\n"
                        + "Layer [0] " + compositor + "\nframe=" + compositorFrames.get() + "\n";
            }
            @Override public String surfaceFlingerLayers() { return main + "\n" + video + "\n" + compositor; }
            @Override public String surfaceFlingerLatency(String layer) {
                return main.equals(layer) ? latencyDump(clock, 2_000_000_000L, 30)
                        : latencyDump(clock, 0, 30);
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
            @Override public String renderingHierarchy() {
                return "RequestedLayerState{SurfaceView[com.android.chrome/Main](BLAST)#10 parentId=9}\n"
                        + "RequestedLayerState{" + video + " parentId=10}\n"
                        + "RequestedLayerState{" + compositor + " parentId=10}";
            }
        };
        assertTrue(detector.detect(shell, pkg).pending);
        clock.addAndGet(1_000_000_000L);
        videoFrames.addAndGet(30);
        FpsDetector.Result result = detector.detect(shell, pkg);
        assertEquals(30, result.fps, .001);
        assertEquals("SF Child Counter", result.source);
        assertTrue(result.frameIntervalsMs.isEmpty());
        clock.addAndGet(1_000_000_000L);
        videoFrames.addAndGet(30);
        compositorFrames.addAndGet(120);
        assertEquals(30, detector.detect(shell, pkg).fps, .001);
        clock.addAndGet(1_000_000_000L);
        compositorFrames.addAndGet(120);
        assertEquals(120, detector.detect(shell, pkg).fps, .001);
    }

    @Test public void childCounterRejectsUnscopedMissingOrResetCounters() {
        RenderingChildCounter counter = new RenderingChildCounter();
        List<String> names = java.util.Arrays.asList("video#1", "ui#2");
        assertTrue(counter.sample("Layer [0] video#1\nframe=10\nLayer [0] ui#2\nframe=10\n",
                names, "video#1", 1000, 120).pending);
        assertTrue(counter.sample("Layer [0] video#1\nframe=1\nLayer [0] ui#2\nframe=10\n",
                null, "", 2000, 120).pending);
        assertEquals(0, counter.sample("Layer [0] video#1\nframe=1\nLayer [0] ui#2\nframe=10\n",
                null, "", 3000, 120).fps, .001);
        assertTrue(counter.sample("Layer [0] video#1\nframe=31\nLayer [0] ui#20\nframe=100\n",
                null, "", 4000, 120) == null);
    }

    @Test public void activeNormalLatencyNeverEntersChildCounterDiscovery() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong hierarchyReads = new AtomicLong();
        AtomicLong counterReads = new AtomicLong();
        String pkg = "com.example.game";
        String main = "SurfaceView[" + pkg + "/Main](BLAST)#1";
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean displayScoped() { return true; }
            @Override public String surfaceFlingerDump() {
                counterReads.incrementAndGet();
                return "";
            }
            @Override public String renderingChildComposition() {
                throw new AssertionError("Normal latency must not request child composition");
            }
            @Override public String surfaceFlingerLayers() { return main; }
            @Override public String surfaceFlingerLatency(String layer) { return latencyDump(clock, 0, 30); }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
            @Override public String renderingHierarchy() {
                hierarchyReads.incrementAndGet();
                return "";
            }
        };
        assertEquals(100, detector.detect(shell, pkg).fps, .001);
        clock.addAndGet(1_000_000_000L);
        assertEquals(100, detector.detect(shell, pkg).fps, .001);
        assertEquals(0, hierarchyReads.get());
        assertEquals(0, counterReads.get());
    }
    @Test public void ordinaryPhoneAdapterVerifiesChildBuffersWithoutChangingScope() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong videoFrames = new AtomicLong(100);
        AtomicLong compositorFrames = new AtomicLong(200);
        String pkg = "com.android.chrome";
        String main = pkg + "/Main#9";
        String video = pkg + "/ChromeChildSurface#14";
        String compositor = pkg + "/ChromeChildSurface#15";
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean displayScoped() { return false; }
            @Override public String surfaceFlingerDump() {
                return "Composition list (top to bottom)\nLayerStack=7\n"
                        + "  Layer [9] " + main + "\n    visible reason= buffer=1 frame=5\n"
                        + "  Layer [14] " + video + "\n    visible reason= buffer=2 frame=" + videoFrames.get() + "\n"
                        + "  Layer [15] " + compositor + "\n    visible reason= buffer=3 frame=" + compositorFrames.get() + "\n"
                        + "Input list\n";
            }
            @Override public String surfaceFlingerLayers() { return main + "\n" + video + "\n" + compositor; }
            @Override public String surfaceFlingerLatency(String layer) {
                return main.equals(layer) ? latencyDump(clock, 2_000_000_000L, 30)
                        : latencyDump(clock, 0, 30);
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
            @Override public String renderingHierarchy() {
                return "RequestedLayerState{SurfaceView[com.android.chrome/Main](BLAST)#10 parentId=9}\n"
                        + "RequestedLayerState{" + video + " parentId=10}\n"
                        + "RequestedLayerState{" + compositor + " parentId=10}";
            }
        };
        assertTrue(detector.detect(shell, pkg).pending);
        clock.addAndGet(1_000_000_000L);
        videoFrames.addAndGet(30);
        FpsDetector.Result result = detector.detect(shell, pkg);
        assertEquals(30, result.fps, .001);
        assertEquals("SF Child Counter", result.source);
        assertTrue(result.frameIntervalsMs.isEmpty());
        clock.addAndGet(1_000_000_000L);
        videoFrames.addAndGet(30);
        compositorFrames.addAndGet(120);
        assertEquals(30, detector.detect(shell, pkg).fps, .001);
        clock.addAndGet(1_000_000_000L);
        compositorFrames.addAndGet(120);
        assertEquals(120, detector.detect(shell, pkg).fps, .001);
    }


    @Test public void ordinaryPhoneChildCounterRejectsAmbiguousDisplayStacks() {
        String dump = "Composition list (top to bottom)\nLayerStack=0\n"
                + "Layer [14] video#14\nvisible reason= buffer=2 frame=30\n"
                + "LayerStack=6\nLayer [15] other#15\nvisible reason= buffer=3 frame=30\n"
                + "Input list\n";
        assertEquals("", DisplayComposition.selectSingleStack(dump));
    }

    @Test public void childReappearingInSameForegroundRecoversWithoutPackageSwitch() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong phase = new AtomicLong(1);
        String pkg = "com.example.feed";
        String main = pkg + "/Main#9";
        String video = "[BBQ] video#14";
        String replacement = "[BBQ] video#15";
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean displayScoped() { return true; }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerLayers() {
                return main + (phase.get() == 1 ? "\n" + video : phase.get() == 2 ? "" : "\n" + replacement);
            }
            @Override public String surfaceFlingerLatency(String layer) {
                if (phase.get() == 1 && video.equals(layer)
                        || phase.get() == 3 && replacement.equals(layer)) return latencyDump(clock, 0, 30);
                return main.equals(layer) ? latencyDump(clock, 2_000_000_000L, 30) : "";
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
            @Override public String renderingHierarchy() {
                if (phase.get() == 2) return "";
                return "RequestedLayerState{SurfaceView[com.example.feed/Main](BLAST)#10 parentId=9}\n"
                        + "RequestedLayerState{" + (phase.get() == 1 ? video : replacement) + " parentId=10}";
            }
        };
        assertEquals(100, detector.detect(shell, pkg).fps, .001);
        phase.set(2);
        clock.addAndGet(1_000_000_000L);
        assertTrue(detector.detect(shell, pkg).fps <= 0);
        phase.set(3);
        clock.addAndGet(2_000_000_000L);
        assertEquals(100, detector.detect(shell, pkg).fps, .001);
    }
    @Test public void compactChildCompositionWorksWithEmptyOrdinaryDump() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong videoFrames = new AtomicLong(100);
        AtomicLong compositorFrames = new AtomicLong(200);
        String pkg = "com.android.chrome";
        String main = pkg + "/Main#9";
        String video = pkg + "/ChromeChildSurface#14";
        String compositor = pkg + "/ChromeChildSurface#15";
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean displayScoped() { return false; }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String renderingChildComposition() {
                return "Layer [0] " + main + "\nframe=5\n"
                        + "Layer [0] " + video + "\nframe=" + videoFrames.get() + "\n"
                        + "Layer [0] " + compositor + "\nframe=" + compositorFrames.get() + "\n";
            }
            @Override public String surfaceFlingerLayers() { return main + "\n" + video + "\n" + compositor; }
            @Override public String surfaceFlingerLatency(String layer) {
                return main.equals(layer) ? latencyDump(clock, 2_000_000_000L, 30)
                        : latencyDump(clock, 0, 30);
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
            @Override public String renderingHierarchy() {
                return "RequestedLayerState{SurfaceView[com.android.chrome/Main](BLAST)#10 parentId=9}\n"
                        + "RequestedLayerState{" + video + " parentId=10}\n"
                        + "RequestedLayerState{" + compositor + " parentId=10}";
            }
        };
        assertTrue(detector.detect(shell, pkg).pending);
        clock.addAndGet(1_000_000_000L);
        videoFrames.addAndGet(30);
        FpsDetector.Result result = detector.detect(shell, pkg);
        assertEquals(30, result.fps, .001);
        assertEquals("SF Child Counter", result.source);
        assertTrue(result.frameIntervalsMs.isEmpty());
        clock.addAndGet(1_000_000_000L);
        videoFrames.addAndGet(30);
        compositorFrames.addAndGet(120);
        assertEquals(30, detector.detect(shell, pkg).fps, .001);
        clock.addAndGet(1_000_000_000L);
        compositorFrames.addAndGet(120);
        assertEquals(120, detector.detect(shell, pkg).fps, .001);
    }



    @Test public void inactiveSurfaceHierarchyRecoversVisibleVriAndReturnsToChild() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong phase = new AtomicLong(0);
        AtomicLong compositionReads = new AtomicLong();
        String pkg = "com.brave.browser";
        String vri = "VRI-" + pkg + "/com.google.android.apps.chrome.Main#77886";
        String sv = "SurfaceView[" + pkg + "/com.google.android.apps.chrome.Main]#77890";
        String blast = "SurfaceView[" + pkg + "/com.google.android.apps.chrome.Main](BLAST)#77891";
        String child = pkg + "/ChromeChildSurface#77896";
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerLayers() {
                return sv + "\n" + blast + "\n" + vri + "\n" + child;
            }
            @Override public String renderingChildComposition() {
                compositionReads.incrementAndGet();
                return "Layer [0] " + vri + "\nframe=461\n"
                        + (phase.get() == 3 ? "" : "Layer [0] " + child + "\nframe=102\n");
            }
            @Override public String renderingHierarchy() {
                return "RequestedLayerState{" + blast + " parentId=77890}\n"
                        + "RequestedLayerState{" + pkg + "/ChromeNativeWindowSurface#77893 parentId=77891}\n"
                        + "RequestedLayerState{" + child + " parentId=77893}";
            }
            @Override public String surfaceFlingerLatency(String layer) {
                if (vri.equals(layer) && (phase.get() == 0 || phase.get() == 3))
                    return latencyDump(clock, 0, 30);
                if (child.equals(layer) && phase.get() == 1) return latencyDump(clock, 0, 30);
                return "10000000\n";
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        assertEquals(100, detector.detect(shell, pkg).fps, .001);
        assertEquals(1, compositionReads.get());
        clock.addAndGet(500_000_000L);
        assertEquals(100, detector.detect(shell, pkg).fps, .001);
        assertEquals(1, compositionReads.get()); // Cached VRI; no fresh composition.
        phase.set(1);
        clock.addAndGet(2_000_000_000L);
        assertEquals(100, detector.detect(shell, pkg).fps, .001);
        phase.set(2);
        clock.addAndGet(2_000_000_000L);
        assertTrue(detector.detect(shell, pkg).fps <= 0);
        phase.set(3);
        clock.addAndGet(3_000_000_000L);
        assertEquals(100, detector.detect(shell, pkg).fps, .001);
    }

    @Test public void vriRecoveryRequiresExactPackageAndCompositionMembership() {
        AtomicLong clock = new AtomicLong(20_000_000_000L);
        AtomicLong vriReads = new AtomicLong();
        String pkg = "com.example.browser";
        String vri = "VRI-" + pkg + "/Main#9";
        String other = "VRI-" + pkg + ".other/Main#19";
        String sv = "SurfaceView[" + pkg + "/Main]#10";
        String blast = "SurfaceView[" + pkg + "/Main](BLAST)#11";
        String child = pkg + "/Render#14";
        FpsDetector detector = detectorAt(clock);
        FpsDetector.Shell shell = new FpsDetector.Shell() {
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public String surfaceFlingerDump() { return ""; }
            @Override public String surfaceFlingerLayers() {
                return sv + "\n" + blast + "\n" + vri + "\n" + other;
            }
            @Override public String renderingChildComposition() {
                return "Layer [0] " + other + "\nframe=30\nLayer [0] " + child + "\nframe=20\n";
            }
            @Override public String renderingHierarchy() {
                return "RequestedLayerState{" + blast + " parentId=10}\n"
                        + "RequestedLayerState{" + child + " parentId=11}";
            }
            @Override public String surfaceFlingerLatency(String layer) {
                if (layer.startsWith("VRI-")) {
                    vriReads.incrementAndGet();
                    return latencyDump(clock, 0, 30);
                }
                return "10000000\n";
            }
            @Override public String surfaceFlingerTimeStatsDump() { return ""; }
        };
        assertTrue(detector.detect(shell, pkg).fps <= 0);
        assertEquals(0, vriReads.get());
    }


    @Test public void verifiedUnderlayTakesOverAlreadyActiveCompositorWithoutAppSwitch() {
        String pkg = "com.brave.browser";
        String compositor = pkg + "/ChromeChildSurface#36888";
        String video = pkg + "/ChromeChildSurface#36889";
        String hierarchy = "RequestedLayerState{SurfaceView[" + pkg + "/Main](BLAST)#36882 parentId=36881}\n"
                + "RequestedLayerState{" + pkg + "/ChromeNativeWindowSurface#36885 parentId=36882}\n"
                + "RequestedLayerState{" + video + " parentId=36885 z=-1}\n"
                + "RequestedLayerState{" + compositor + " parentId=36885}";
        List<String> names = RenderingChildLayers.candidates(hierarchy, pkg);
        // Composition has removed the non-buffer native container.
        names.removeIf(name -> !name.equals(compositor) && !name.equals(video));
        java.util.Map<String, String> pairs = RenderingChildLayers.underlayPairs(hierarchy, names);
        assertEquals(java.util.Collections.singletonMap(video, compositor), pairs);
        RenderingChildCounter counter = new RenderingChildCounter();
        assertTrue(counter.sample(childPair(compositor, 100, video, 0), names, compositor,
                1000, 120, pairs).pending);
        assertEquals(120, counter.sample(childPair(compositor, 220, video, 0), null, "",
                2000, 120).fps, .001);
        // One brief sibling burst does not override the compositor.
        assertEquals(120, counter.sample(childPair(compositor, 340, video, 30), null, "",
                3000, 120).fps, .001);
        assertEquals(120, counter.sample(childPair(compositor, 460, video, 30), null, "",
                4000, 120).fps, .001);
        assertEquals(120, counter.sample(childPair(compositor, 580, video, 60), null, "",
                5000, 120, pairs).fps, .001);
        assertEquals(30, counter.sample(childPair(compositor, 700, video, 90), null, "",
                6000, 120).fps, .001);
        assertEquals(video, counter.selected());
        assertEquals(30, counter.sample(childPair(compositor, 820, video, 120), null, "",
                7000, 120).fps, .001);
        assertEquals(120, counter.sample(childPair(compositor, 940, video, 120), null, "",
                8000, 120).fps, .001);
        assertEquals(compositor, counter.selected());
    }

    @Test public void unrelatedAndInvisibleChildrenDoNotEstablishUnderlayPreference() {
        String a = "com.example.app/Render#10", b = "com.example.app/Render#11";
        List<String> names = java.util.Arrays.asList(a, b);
        String normal = "RequestedLayerState{" + a + " parentId=9}\n";
        assertTrue(RenderingChildLayers.underlayPairs(normal
                + "RequestedLayerState{" + b + " parentId=8 z=-1}", names).isEmpty());
        assertTrue(RenderingChildLayers.underlayPairs(normal
                + "RequestedLayerState{" + b + " parentId=9 relativeParentId=10 z=-1}", names).isEmpty());
        assertTrue(RenderingChildLayers.underlayPairs(normal
                + "RequestedLayerState{" + b + " parentId=9 z=-1}",
                java.util.Collections.singletonList(a)).isEmpty());
        assertTrue(RenderingChildLayers.underlayPairs(normal
                + "RequestedLayerState{" + b + " parentId=9 z=-1}\n"
                + "RequestedLayerState{com.example.app/Render#12 parentId=9 z=-1}",
                java.util.Arrays.asList(a, b, "com.example.app/Render#12")).isEmpty());
    }

    private static String childPair(String a, long countA, String b, long countB) {
        return "Layer [0] " + a + "\nframe=" + countA + "\nLayer [0] " + b + "\nframe=" + countB + "\n";
    }

}
