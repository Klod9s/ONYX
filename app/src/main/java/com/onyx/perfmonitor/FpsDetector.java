
package com.onyx.perfmonitor;

import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Collections;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/*
 * Multi-method FPS detection that works over ROOT or Shizuku.
 *
 * Priority (one probe per sampling cycle):
 * 1. BLAST SF latency (frame pacing)
 * 2. SF latency (frame pacing)
 * 3. SF frame counter
 * 4. TimeStats
 */
public class FpsDetector {

    public interface Shell {
        String surfaceFlingerDump() throws Exception;
        String surfaceFlingerLayers() throws Exception;
        String surfaceFlingerLatency(String layerName) throws Exception;
        String surfaceFlingerTimeStatsDump() throws Exception;

        // Production shells can discover the layer and read its latency in one
        // shell process. Null means the implementation does not support batching.
        default String surfaceFlingerLayerLatencySnapshot(
                String packageName, boolean blastOnly) throws Exception {
            return null;
        }

        // Compatibility fallback for test shells and alternate implementations.
        // Production ROOT/Shizuku shells override this with one batched command.
        default String surfaceFlingerTimeStatsSnapshot() throws Exception {
            String layers = surfaceFlingerLayers();
            if (layers == null) {
                layers = "";
            }
            // Layer-list commands commonly include a trailing newline. Remove
            // only trailing line terminators so the section marker is separated
            // by exactly one newline without changing layer contents.
            while (layers.endsWith("\n") || layers.endsWith("\r")) {
                layers = layers.substring(0, layers.length() - 1);
            }
            return "__ONYX_LAYERS__\n" + layers
                    + "\n__ONYX_TIMESTATS__\n" + surfaceFlingerTimeStatsDump();
        }
    }

    public static final class Result {
        public final double fps;
        public final String source;
        final boolean pending;

        // Frame pacing metrics (-1 means unavailable)
        public final double averageFrameTimeMs;
        public final double frameTimeStdDevMs;
        public final int stutterCount;
        public final double frameRefreshPeriodMs;
        public final List<Double> frameIntervalsMs;
        public final int droppedGapCount;

        Result(double fps, String source, boolean pending) {
            this(fps, source, pending, -1, -1, -1, -1, Collections.emptyList());
        }

        Result(
                double fps,
                String source,
                boolean pending,
                double averageFrameTimeMs,
                double frameTimeStdDevMs,
                int stutterCount) {
            this(fps, source, pending, averageFrameTimeMs,
                    frameTimeStdDevMs, stutterCount, -1, Collections.emptyList());
        }

        Result(
                double fps, String source, boolean pending,
                double averageFrameTimeMs, double frameTimeStdDevMs,
                int stutterCount, double frameRefreshPeriodMs,
                List<Double> frameIntervalsMs) {
            this(fps, source, pending, averageFrameTimeMs, frameTimeStdDevMs,
                    stutterCount, frameRefreshPeriodMs, frameIntervalsMs, 0);
        }

        Result(
                double fps, String source, boolean pending,
                double averageFrameTimeMs, double frameTimeStdDevMs,
                int stutterCount, double frameRefreshPeriodMs,
                List<Double> frameIntervalsMs, int droppedGapCount) {

            this.fps = fps;
            this.source = source;
            this.pending = pending;
            this.averageFrameTimeMs = averageFrameTimeMs;
            this.frameTimeStdDevMs = frameTimeStdDevMs;
            this.stutterCount = stutterCount;
            this.frameRefreshPeriodMs = frameRefreshPeriodMs;
            this.frameIntervalsMs = frameIntervalsMs.isEmpty() ? Collections.emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(frameIntervalsMs));
            this.droppedGapCount = droppedGapCount;
        }

        public boolean valid() {
            return fps >= 0;
        }
    }
    private static final Result NONE = new Result(-1, "none", false);

    private static final int M_BLAST = 0;
    private static final int M_COUNTER = 2;
    private static final int M_LATENCY = 3;
    private static final int M_TIMESTATS = 4;

    private static final long LAYER_CACHE_MS = 30000;
    // How often to retry a layer lookup that found nothing. Without this, an app
    // with no matching layer triggers a fresh --list + --latency every probe.
    private static final long LOOKUP_RETRY_MS = 5000;

    // How long a method waits after returning nothing.
// One that worked a moment ago retries fast (loading screen, pause);
// one that never worked for this app backs off slowly.
    private static final long[] FAST_RETRY_MS = {500, 1000, 2000, 5000};
    private static final long[] SLOW_RETRY_MS = {2000, 4000, 6000};
    private static final long RECENT_OK_MS = 15000;
    private static final long[] CHEAP_RETRY_MS = {250, 500, 1000};

    private static final Pattern PKG_RE =
            Pattern.compile("^[A-Za-z0-9_.]+$");

    private static final Pattern FRAME_RE =
            Pattern.compile("frame=([0-9]+)");
    private static final Pattern TIMESTATS_LAYER_RE =
            Pattern.compile("^layerName\\s*=\\s*(.+)$");
    private static final Pattern TIMESTATS_FRAMES_RE =
            Pattern.compile("^totalFrames\\s*=\\s*([0-9]+)");
    private static final Pattern WHITESPACE_RE =
            Pattern.compile("\\s+");


    private final java.util.function.LongSupplier elapsedRealtime;
    // Presentation timestamps come from the same monotonic clock in production,
    // but tests need to control it independently of the retry clock.
    private final java.util.function.LongSupplier nanoTime;

    public FpsDetector() {
        this(SystemClock::elapsedRealtime, System::nanoTime);
    }

    // Package-private clock injection keeps retry and frame-counter tests deterministic.
    FpsDetector(java.util.function.LongSupplier elapsedRealtime) {
        this(elapsedRealtime, System::nanoTime);
    }

    /**
     * Tests pass a shared clock for both suppliers so a synthetic presentation
     * timestamp and the detector's own comparison stay on the same timebase.
     */
    FpsDetector(java.util.function.LongSupplier elapsedRealtime,
                java.util.function.LongSupplier nanoTime) {
        this.elapsedRealtime = elapsedRealtime;
        this.nanoTime = nanoTime;
    }

    private final long[] retryAt = new long[5];

    private final long[] lastAliveMs = new long[5];
    private final int[] misses = new int[5];
    private String pkg = "";
    private boolean discoveryPending = true;
    private long quietUntil = 0;

    // BLAST latency state
    private String blastLayerName = "";
    private long blastLayerCheckMs = 0;
    private long blastLookupFailMs = 0;

    // Other SurfaceView latency state
    private String otherLayerName = "";
    private long otherLayerCheckMs = 0;
    private long otherLookupFailMs = 0;

    // Session-scoped cursor through SurfaceFlinger presentation timestamps.
    private boolean frameCaptureActive = false;
    private boolean frameCaptureBaselinePending = false;
    private long lastCapturedPresentationNs = 0;
    private long frameCaptureStartNs = Long.MAX_VALUE;

    // SF Counter state
    private long lastSfTime = 0;
    private long lastSfFrames = 0;



    // TimeStats state
    private boolean timeStatsWorking = false;
    private String timeStatsLayerName = "";
    private long lastTimeStatsFrames = -1;
    private long lastTimeStatsTimeMs = 0;

    private volatile double maxDisplayFps = 0;
    public void setMaxDisplayFps(double hz) { maxDisplayFps = hz; }
    // 0 = FPS only, 1 = average frame time, 2 = full live pacing.
    private volatile int livePacingMode = 2;
    public void setLivePacingEnabled(boolean enabled) { setLivePacingMode(enabled ? 2 : 0); }
    void setLivePacingMode(int mode) { livePacingMode = mode; }

    public synchronized void reset() {
        boolean sessionBaselineNotYetEstablished =
                frameCaptureActive && frameCaptureBaselinePending;
        pkg = "";
        lastCapturedPresentationNs = 0;
        frameCaptureBaselinePending = frameCaptureActive;
        if (frameCaptureActive && !sessionBaselineNotYetEstablished) {
            frameCaptureStartNs = Long.MAX_VALUE;
        }

        blastLayerName = "";
        blastLayerCheckMs = 0;
        blastLookupFailMs = 0;

        otherLayerName = "";
        otherLayerCheckMs = 0;
        otherLookupFailMs = 0;

        lastSfTime = 0;
        lastSfFrames = 0;

        timeStatsWorking = false;
        timeStatsLayerName = "";
        lastTimeStatsFrames = -1;
        lastTimeStatsTimeMs = 0;

        java.util.Arrays.fill(lastAliveMs, 0);
        java.util.Arrays.fill(misses, 0);
        java.util.Arrays.fill(retryAt, 0);
        discoveryPending = true;
        quietUntil = 0;
    }

    /** Starts collecting unique frame intervals for the next recorded session. */
    public synchronized void beginFrameCapture(long sessionStartNs) {
        frameCaptureActive = true;
        frameCaptureBaselinePending = true;
        lastCapturedPresentationNs = 0;
        frameCaptureStartNs = sessionStartNs;
    }

    public synchronized void endFrameCapture() {
        frameCaptureActive = false;
        frameCaptureBaselinePending = false;
        lastCapturedPresentationNs = 0;
        frameCaptureStartNs = Long.MAX_VALUE;
    }



    public synchronized Result detect(Shell shell, String packageName) {
        boolean havePackage = packageName != null
                && !"Unknown".equals(packageName)
                && PKG_RE.matcher(packageName).matches();

        if (!havePackage) {
            reset();
            return NONE;
        }

        // A package change clears every layer name, so all sources are unknown
        // again. reset() sets discoveryPending so the next cycle probes them all.
        if (!packageName.equals(pkg)) {
            reset();
            pkg = packageName;
        }

        long now = elapsedRealtime.getAsLong();

        boolean discovery = discoveryPending;
        discoveryPending = false;


        // Nothing has worked for this app; stop paying a full dump per cycle to
        // rediscover that. A package change resets and retries immediately.
        if (!discovery && quietUntil != 0) {
            if (now < quietUntil) {
                return NONE;
            }
            // Quiet period expired and nothing worked: retry a full pass
            // instead of falling back to one-probe-per-cycle.
            discovery = true;
            quietUntil = 0;
        }

        int[] methods = {M_BLAST, M_LATENCY, M_COUNTER, M_TIMESTATS};
        Result idleResult = null;

        for (int method : methods) {
            if (!discovery && now < retryAt[method]) {
                continue;
            }

            Result result = attempt(method, shell, now);

            if (result.valid()) {
                // A zero means "nothing presented recently". While discovering,
                // keep looking for a live source and only fall back to the zero
                // if every source is idle.
                if (result.fps > 0 || !discovery) {
                    quietUntil = 0;
                    return result;
                }
                if (idleResult == null) idleResult = result;
                continue;
            }

            if (!discovery) {
                if ((method == M_BLAST || method == M_LATENCY)
                        && lastAliveMs[M_COUNTER] != 0) {
                    Result fallback = attempt(M_COUNTER, shell, now);
                    return fallback.valid() ? fallback : NONE;
                }
                return NONE;
            }
        }

        if (idleResult != null) {
            quietUntil = 0;
            return idleResult;
        }

        // A layer was discovered, so rendering is imminent — going quiet here
        // is what made a freshly launched game show "--" for 5 seconds.
        boolean anyLayerFound = !blastLayerName.isEmpty()
                || !otherLayerName.isEmpty();
        quietUntil = anyLayerFound ? 0 : now + 5000;
        return NONE;
    }

    private Result attempt(int method, Shell shell, long now) {

        if (now < retryAt[method]) {
            return NONE;
        }

        Result r;

        try {
            switch (method) {

                case M_BLAST:
                    r = bySurfaceFlingerLatency(shell, now, true);
                    break;

                case M_COUNTER:
                    r = bySurfaceFlingerCounter(shell, now);
                    break;

                case M_LATENCY:
                    r = bySurfaceFlingerLatency(shell, now, false);
                    break;

                case M_TIMESTATS:
                    r = byTimeStats(shell);
                    break;

                default:
                    r = NONE;
                    break;
            }

        } catch (Exception e) {
            return NONE; // service not ready: don't touch misses/retryAt
        }

        if (r == NONE) {
            misses[method]++;

            long[] steps;
            if (method == M_BLAST || method == M_LATENCY) {
                steps = CHEAP_RETRY_MS;
            } else {
                boolean workedRecently = lastAliveMs[method] != 0
                        && now - lastAliveMs[method] < RECENT_OK_MS;
                steps = workedRecently ? FAST_RETRY_MS : SLOW_RETRY_MS;
            }

            retryAt[method] = now
                    + steps[Math.min(misses[method] - 1, steps.length - 1)];

        } else {
            // Found something, even a "pending" baseline reading: the method is alive
            misses[method] = 0;
            lastAliveMs[method] = now;
            retryAt[method] = 0;

            if (method == M_TIMESTATS && r.valid()) {
                timeStatsWorking = true;
            }
        }

        return r;
    }

    // ------------------------------------------------------------
    // SF COUNTER
    // Reads frame counters from SurfaceFlinger layers.

    private Result bySurfaceFlingerCounter(
            Shell shell, long now) throws Exception {

        String out = shell.surfaceFlingerDump();
        now = elapsedRealtime.getAsLong();

        if (out == null || out.isEmpty()) {
            return NONE;
        }

        String[] lines = out.split("\n");
        long totalFrames = -1;

        // Prefer SurfaceView, then VRI- (ViewRootImpl), then any app layer.
        for (String type : new String[]{"SurfaceView", "VRI-", "Layer"}) {

            for (int i = 0;
                 i < lines.length - 1 && totalFrames < 0;
                 i++) {

                if (!lines[i].contains(type)
                        || !lines[i].contains(pkg)
                        || lines[i].contains("InputSink")
                        || lines[i].contains("leash")
                        || lines[i].contains("Bounds")) {
                    continue;
                }

                int limit = Math.min(lines.length, i + 12);
                for (int j = i + 1; j < limit; j++) {
                    if (lines[j].startsWith("Layer [")
                            || lines[j].startsWith("RequestedLayerState{")) {
                        break;
                    }
                    if (lines[j].contains("frame=")) {
                        Matcher frameMatcher = FRAME_RE.matcher(lines[j]);
                        if (frameMatcher.find()) {
                            try {
                                totalFrames = Long.parseLong(frameMatcher.group(1));
                                break;
                            } catch (NumberFormatException ignored) {
                            }
                        }
                    }
                }
            }

            if (totalFrames >= 0) break;
        }

        if (totalFrames < 0) {
            return NONE;
        }

        // Establish initial baseline.
        if (lastSfTime == 0) {
            lastSfTime = now;
            lastSfFrames = totalFrames;

            return new Result(-1, "SF Counter", true);
        }

        long elapsedMs = now - lastSfTime;

        if (elapsedMs < 200) {
            return new Result(-1, "SF Counter", true);
        }

        long frameDelta = totalFrames - lastSfFrames;

        // Handle layer recreation or frame-counter reset.
        if (frameDelta < 0) {
            lastSfTime = now;
            lastSfFrames = totalFrames;

            return new Result(-1, "SF Counter", true);
        }

        // No new frames means the tracked layer is idle, not that the
        // SF Counter source disappeared. Advance the baseline on every poll
        // so resumed rendering is measured only over the new interval.
        if (frameDelta == 0) {
            lastSfTime = now;
            lastSfFrames = totalFrames;
            return new Result(0, "SF Counter", false);
        }

        double fps = (frameDelta * 1000.0) / elapsedMs;

        lastSfTime = now;
        lastSfFrames = totalFrames;

        double cap = maxDisplayFps > 0 ? maxDisplayFps * 1.05 : 360;
        if (fps > cap) {
            return new Result(-1, "SF Counter", true);
        }
        if (maxDisplayFps > 0) fps = Math.min(fps, maxDisplayFps);

        return new Result(fps, "SF Counter", false);

    }

    // ------------------------------------------------------------
    // SF LATENCY
    // Uses actual presentation timestamps.

    private Result bySurfaceFlingerLatency(
            Shell shell, long now, boolean blastOnly) throws Exception {

        String selectedLayer;
        String source;
        String out = null;
        boolean refreshedLayer;

        if (blastOnly) {
            if (blastLayerName.isEmpty()) {
                // Nothing found yet: retry slowly instead of on every probe.
                refreshedLayer = now - blastLookupFailMs >= LOOKUP_RETRY_MS;
            } else {
                refreshedLayer = now - blastLayerCheckMs >= LAYER_CACHE_MS;
            }
            if (refreshedLayer) {
                LayerLatencySnapshot snapshot =
                        readLayerLatencySnapshot(shell, pkg, true);
                if (snapshot != null) {
                    blastLayerName = snapshot.layerName;
                    out = snapshot.latencyDump;
                } else {
                    // Keep this fallback: a null snapshot also means a malformed
                    // reply or a RemoteException, not only "no such layer".
                    blastLayerName = findLayer(shell, true);
                }
                blastLayerCheckMs = now;
                if (blastLayerName.isEmpty()) {
                    blastLookupFailMs = now;
                }
            }

            selectedLayer = blastLayerName;
            source = "BLAST SF latency";
        } else {
            if (otherLayerName.isEmpty()) {
                refreshedLayer = now - otherLookupFailMs >= LOOKUP_RETRY_MS;
            } else {
                refreshedLayer = now - otherLayerCheckMs >= LAYER_CACHE_MS;
            }
            if (refreshedLayer) {
                LayerLatencySnapshot snapshot =
                        readLayerLatencySnapshot(shell, pkg, false);
                if (snapshot != null) {
                    otherLayerName = snapshot.layerName;
                    out = snapshot.latencyDump;
                } else {
                    // Keep this fallback: a null snapshot also means a malformed
                    // reply or a RemoteException, not only "no such layer".
                    otherLayerName = findLayer(shell, false);
                }
                otherLayerCheckMs = now;
                if (otherLayerName.isEmpty()) {
                    otherLookupFailMs = now;
                }
            }

            selectedLayer = otherLayerName;
            source = "SF latency";
        }

        if (selectedLayer.isEmpty()) {
            return NONE;
        }

        if (out == null) {
            out = shell.surfaceFlingerLatency(selectedLayer);
        }

        if (out == null || out.isEmpty()
                || out.contains("permission")
                || out.contains("does not exist")) {

            if (blastOnly) {
                blastLayerName = "";
            } else {
                otherLayerName = "";
            }

            return NONE;
        }

        String[] lines = out.split("\n");
        double refreshPeriodMs = -1;
        if (lines.length > 0) {
            try {
                String first = lines[0].trim().split("\\s+")[0];
                double refreshNs = Double.parseDouble(first);
                if (Double.isFinite(refreshNs)
                        && refreshNs >= 1_000_000.0
                        && refreshNs <= 100_000_000.0) {
                    refreshPeriodMs = refreshNs / 1_000_000.0;
                }
            } catch (Exception ignored) {
                // Older or malformed dumps may not expose a refresh period.
            }
        }
        List<Long> presents = new ArrayList<>();

        // First line is the refresh period.
        // Second column is the actual presentation timestamp.
        for (int i = 1; i < lines.length; i++) {

            String[] cols = lines[i].trim().split("\\s+");

            if (cols.length < 3) continue;

            try {
                long timestamp = Long.parseLong(cols[1]);

                if (timestamp > 0
                        && timestamp < Long.MAX_VALUE / 2
                        && (presents.isEmpty()
                        || timestamp != presents.get(presents.size() - 1))) {

                    presents.add(timestamp);
                }

            } catch (NumberFormatException ignored) {
            }
        }

        if (presents.size() < 2) {
            return refreshedLayer ? NONE : dropLayer(blastOnly);
        }
        Collections.sort(presents);

        long latest = 0;

        for (long timestamp : presents) {
            latest = Math.max(latest, timestamp);
        }

// Ignore stale timestamps.
        if (nanoTime.getAsLong() - latest > 1_000_000_000L) {
            // Idle, or the layer was swapped. Re-check the layer at most once per second.
            long due = now - LAYER_CACHE_MS + 1000;
            if (blastOnly) blastLayerCheckMs = Math.min(blastLayerCheckMs, due);
            else           otherLayerCheckMs = Math.min(otherLayerCheckMs, due);
            return new Result(0, source, false);
        }

// Use the latest one-second window.
        long windowStart = latest - 500_000_000L;

        List<Long> windowPresents = new ArrayList<>();

        for (long timestamp : presents) {
            if (timestamp >= windowStart) {
                windowPresents.add(timestamp);
            }
        }

        if (windowPresents.size() < 2) {
            // Low frame rate: fall back to the last two frames instead of dropping the layer.
            windowPresents.clear();
            windowPresents.add(presents.get(presents.size() - 2));
            windowPresents.add(presents.get(presents.size() - 1));
        }

        long first = windowPresents.get(0);
        long last = windowPresents.get(windowPresents.size() - 1);

        if (last <= first) {
            return NONE;
        }

        int frameIntervals = windowPresents.size() - 1;
        CapturedIntervals captured = collectNewFrameIntervals(presents);

        double fps = frameIntervals * 1.0e9 / (last - first);

        if (fps <= 0 || fps > 360) {
            return NONE;
        }

        // Faster-reacting FPS: only the newest 500 ms, if there are enough frames.
// The pacing stats below still use the full one-second window.
        double shownFps = fps;
        long fastStart = last - 250_000_000L;
        int fastCount = 0;
        long fastFirst = 0;

        for (long timestamp : windowPresents) {
            if (timestamp >= fastStart) {
                if (fastCount == 0) fastFirst = timestamp;
                fastCount++;
            }
        }

        if (fastCount >= 3 && last > fastFirst) {
            double fast = (fastCount - 1) * 1.0e9 / (last - fastFirst);
            if (fast > 0 && fast <= 360) shownFps = fast;
        }

// Use the same median/refresh-period calculator as session analysis so
        // live and recorded frame-pacing thresholds cannot drift apart.
        double averageFrameTime = -1;
        double standardDeviation = -1;
        int stutterCount = -1;
        int pacingMode = livePacingMode;
        if (pacingMode == 1) {
            // Same valid-interval/gap rules as the full calculator, without boxing or sorting.
            double total = 0;
            int count = 0;
            for (int i = 1; i < windowPresents.size(); i++) {
                double ms = (windowPresents.get(i) - windowPresents.get(i - 1)) / 1_000_000.0;
                if (ms > 0 && ms <= FramePacingSummaryCalculator.RECORDING_GAP_THRESHOLD_MS) {
                    total += ms;
                    count++;
                }
            }
            if (count > 0) averageFrameTime = total / count;
        } else if (pacingMode == 2) {
            List<Double> frameTimes = new ArrayList<>(windowPresents.size() - 1);
            List<Double> refreshPeriods = new ArrayList<>(windowPresents.size() - 1);
            for (int i = 1; i < windowPresents.size(); i++) {
                double intervalMs = (windowPresents.get(i) - windowPresents.get(i - 1))
                        / 1_000_000.0;
                frameTimes.add(intervalMs);
                refreshPeriods.add(refreshPeriodMs);
            }
            FramePacingSummaryCalculator.Result livePacing =
                    FramePacingSummaryCalculator.calculate(frameTimes, refreshPeriods);
            averageFrameTime = livePacing.averageFrameTimeMs;
            standardDeviation = livePacing.standardDeviationMs;
            stutterCount = livePacing.hitchCount;
        }

        return new Result(
                shownFps,
                source,
                false,
                averageFrameTime,
                standardDeviation,
                stutterCount,
                refreshPeriodMs,
                captured.intervals,
                captured.droppedGapCount
        );
    }


    private Result dropLayer(boolean blastOnly) {
        if (blastOnly) { blastLayerName = ""; blastLayerCheckMs = 0; blastLookupFailMs = 0; }
        else           { otherLayerName = ""; otherLayerCheckMs = 0; otherLookupFailMs = 0; }
        return NONE;
    }

    /**
     * SurfaceFlinger returns a rolling timestamp buffer. Only consume intervals
     * after the last timestamp seen so overlapping polling windows never
     * contribute the same frame twice. The first read after session start is
     * used only to establish a baseline, excluding frames from before recording.
     */
    private static final class CapturedIntervals {
        final List<Double> intervals;
        final int droppedGapCount;

        CapturedIntervals(List<Double> intervals, int droppedGapCount) {
            this.intervals = intervals;
            this.droppedGapCount = droppedGapCount;
        }
    }

    private CapturedIntervals collectNewFrameIntervals(List<Long> presents) {
        if (!frameCaptureActive || presents.isEmpty()) {
            return new CapturedIntervals(Collections.emptyList(), 0);
        }

        long latest = presents.get(presents.size() - 1);
        int previousIndex;
        int droppedGaps = 0;

        if (frameCaptureBaselinePending || lastCapturedPresentationNs == 0) {
            if (frameCaptureStartNs == Long.MAX_VALUE) {
                previousIndex = presents.size() - 1;
            } else {
                previousIndex = 0;
                while (previousIndex < presents.size()
                        && presents.get(previousIndex) < frameCaptureStartNs) {
                    previousIndex++;
                }
                if (previousIndex >= presents.size()) {
                    lastCapturedPresentationNs = latest;
                    frameCaptureBaselinePending = false;
                    return new CapturedIntervals(Collections.emptyList(), 0);
                }
            }
            lastCapturedPresentationNs = presents.get(previousIndex);
            frameCaptureBaselinePending = false;
        } else {
            previousIndex = Collections.binarySearch(
                    presents, lastCapturedPresentationNs);
            if (previousIndex < 0) {
                // Rolling buffer overwrote our cursor or reset: record a capture gap.
                droppedGaps = 1;
                int insertionPoint = -previousIndex - 1;
                if (insertionPoint >= presents.size()) {
                    lastCapturedPresentationNs = latest;
                    return new CapturedIntervals(Collections.emptyList(), droppedGaps);
                }
                previousIndex = insertionPoint;
            }
        }

        List<Double> intervals = new ArrayList<>();
        for (int i = previousIndex + 1; i < presents.size(); i++) {
            long deltaNs = presents.get(i) - presents.get(i - 1);
            double intervalMs = deltaNs / 1_000_000.0;
            if (deltaNs > 0 && Double.isFinite(intervalMs)
                    && intervalMs > 0) {
                intervals.add(intervalMs);
            }
        }

        lastCapturedPresentationNs = latest;
        return new CapturedIntervals(intervals, droppedGaps);
    }

    private static final class LayerLatencySnapshot {
        final String layerName;
        final String latencyDump;

        LayerLatencySnapshot(String layerName, String latencyDump) {
            this.layerName = layerName;
            this.latencyDump = latencyDump;
        }
    }

    private static LayerLatencySnapshot readLayerLatencySnapshot(
            Shell shell, String packageName, boolean blastOnly) {
        final String snapshot;
        try {
            snapshot = shell.surfaceFlingerLayerLatencySnapshot(
                    packageName, blastOnly);
        } catch (Exception ignored) {
            // AIDL/service-version or shell execution failures must not disable
            // the established layer-list + latency lookup path.
            return null;
        }
        if (snapshot == null) {
            return null;
        }

        String layerMarker = "__ONYX_SELECTED_LAYER__";
        String latencyMarker = "__ONYX_LATENCY__";
        int layerStart = snapshot.indexOf(layerMarker);
        int latencyStart = snapshot.indexOf(latencyMarker);
        if (layerStart < 0 || latencyStart <= layerStart) {
            // A batched shell may behave differently under Shizuku than ROOT.
            // Treat malformed output as unsupported so the caller retries
            // through the established two-command lookup path.
            return null;
        }

        String layer = snapshot.substring(
                layerStart + layerMarker.length(), latencyStart).trim();
        String latency = snapshot.substring(
                latencyStart + latencyMarker.length()).trim();
        if (layer.isEmpty() || latency.isEmpty()) {
            // Do not let an empty batch result suppress BLAST discovery.
            return null;
        }
        return new LayerLatencySnapshot(layer, latency);
    }

    /**
     * Builds a single-shell script that selects the same SurfaceView layer
     * as findLayer() and immediately reads its latency buffer.
     */
    static String buildSurfaceFlingerLayerLatencyScript(
            String packageName, boolean blastOnly) {
        if (packageName == null || !PKG_RE.matcher(packageName).matches()) {
            throw new IllegalArgumentException("Invalid package name");
        }

        return "LAYERS=$(dumpsys SurfaceFlinger --list 2>/dev/null); " +
                "SELECTED=$(printf '%s\\n' \"$LAYERS\" | " +
                "awk -v pkg='" + packageName + "' -v blast=" +
                (blastOnly ? "1" : "0") + " '" +
                "index($0,pkg) {" +
                " isSv=(index($0,\"SurfaceView\")>0); isBlast=(index($0,\"BLAST\")>0);" +
                " line=$0; sub(/^[ \\t]+/, \"\", line); sub(/[ \\t]+$/, \"\", line);" +
                " start=index(line,\"{\"); end=index(line,\" parentId=\");" +
                " if (start > 0 && end > start) line=substr(line,start+1,end-start-1);" +
                " if (blast) { if (isSv && isBlast && sv==\"\") sv=line }" +
                " else if (isSv) { if (!isBlast && sv==\"\") sv=line }" +
                " else if (index(line,\"VRI-\")==1 && vri==\"\") vri=line;" +
                " else if (w==\"\" && index(line,\"/\")>0 && line !~ /Background|Task|Splash|leash|Bounds|InputSink/) w=line;" +
                "} END { if (sv!=\"\") print sv; else if (!blast) { if (vri!=\"\") print vri; else print w } }'); " +
                "echo __ONYX_SELECTED_LAYER__; echo \"$SELECTED\"; " +
                "echo __ONYX_LATENCY__; " +
                "if [ -n \"$SELECTED\" ]; then " +
                "dumpsys SurfaceFlinger --latency \"$SELECTED\" 2>/dev/null; fi";
    }

    private String findLayer(
            Shell shell, boolean blastOnly) throws Exception {

        String out = shell.surfaceFlingerLayers();

        if (out == null) return "";

        String selectedSurfaceView = "";
        String selectedVriLayer = "";
        String selectedAppLayer = "";

        for (String raw : out.split("\n")) {
            String line = raw.trim();

            if (!line.contains(pkg)) continue;

            boolean isSurfaceView = line.contains("SurfaceView");
            boolean isBlast = line.contains("BLAST");

            if (blastOnly) {
                if (!isSurfaceView || !isBlast) continue;
            } else if (isSurfaceView && isBlast) {
                continue;
            }

            if (!isSurfaceView) {
                if (blastOnly || !line.contains("/")
                        || line.contains("Background")
                        || line.contains("Task")
                        || line.contains("Splash")
                        || line.contains("leash")
                        || line.contains("Bounds")
                        || line.contains("InputSink")) {
                    continue;
                }
            }

            // Extract the layer name from RequestedLayerState.
            int start = line.indexOf('{');
            int end = line.indexOf(" parentId=");

            if (start >= 0 && end > start) {
                line = line.substring(start + 1, end).trim();
            }

            if (blastOnly) return line;

            if (isSurfaceView) {
                if (selectedSurfaceView.isEmpty()) selectedSurfaceView = line;
            } else if (line.startsWith("VRI-")) {
                if (selectedVriLayer.isEmpty()) selectedVriLayer = line;
            } else if (selectedAppLayer.isEmpty()) {
                selectedAppLayer = line;
            }
        }

        if (!selectedSurfaceView.isEmpty()) return selectedSurfaceView;
        return !selectedVriLayer.isEmpty() ? selectedVriLayer : selectedAppLayer;
    }

    // ------------------------------------------------------------
    // TIMESTATS
    // Uses SurfaceFlinger per-layer average FPS.


    private Result byTimeStats(Shell shell) throws Exception {

        String snapshot = shell.surfaceFlingerTimeStatsSnapshot();
        if (snapshot == null || snapshot.isEmpty()) {
            return NONE;
        }

        int layersStart = snapshot.indexOf("__ONYX_LAYERS__");
        int statsStart = snapshot.indexOf("__ONYX_TIMESTATS__");
        if (layersStart < 0 || statsStart <= layersStart) {
            return NONE;
        }

        String layers = snapshot.substring(
                layersStart + "__ONYX_LAYERS__".length(), statsStart).trim();
        String dump = snapshot.substring(
                statsStart + "__ONYX_TIMESTATS__".length()).trim();

        if (layers.isEmpty() || dump.isEmpty()) {
            return NONE;
        }

        java.util.HashSet<String> normalizedLiveLayers = new java.util.HashSet<>();

        for (String raw : layers.split("\n")) {
            String line = raw.trim();

            if (line.contains("SurfaceView")
                    && line.contains(pkg)) {
                normalizedLiveLayers.add(normalizeLayerName(line));
            }
        }

        if (normalizedLiveLayers.isEmpty()) {
            return NONE;
        }

        String currentLayer = null;
        String selectedLayer = null;
        long selectedFrames = -1;

        for (String raw : dump.split("\n")) {
            String line = raw.trim();

            Matcher layerMatcher = TIMESTATS_LAYER_RE.matcher(line);

            if (layerMatcher.find()) {
                currentLayer = layerMatcher.group(1).trim();
                continue;
            }

            Matcher framesMatcher = TIMESTATS_FRAMES_RE.matcher(line);

            if (currentLayer != null && framesMatcher.find()) {
                if (currentLayer.contains(pkg)
                        && currentLayer.contains("SurfaceView")
                        && normalizedLiveLayers.contains(normalizeLayerName(currentLayer))) {
                    try {
                        selectedLayer = currentLayer;
                        selectedFrames = Long.parseLong(
                                framesMatcher.group(1));
                        break;
                    } catch (NumberFormatException ignored) {
                    }
                }

                currentLayer = null;
            }
        }

        if (selectedLayer == null || selectedFrames < 0) {
            return NONE;
        }

        long now = elapsedRealtime.getAsLong();

        // Establish initial baseline.
        if (!selectedLayer.equals(timeStatsLayerName)
                || lastTimeStatsTimeMs == 0
                || selectedFrames < lastTimeStatsFrames) {

            timeStatsLayerName = selectedLayer;
            lastTimeStatsFrames = selectedFrames;
            lastTimeStatsTimeMs = now;

            return new Result(-1, "TimeStats", true);
        }

        long elapsedMs = now - lastTimeStatsTimeMs;
        long frameDelta = selectedFrames - lastTimeStatsFrames;

        if (elapsedMs < 500) {
            return new Result(-1, "TimeStats", true);
        }

        // Update baseline.
        lastTimeStatsFrames = selectedFrames;
        lastTimeStatsTimeMs = now;

        if (frameDelta <= 0) {
            return new Result(-1, "TimeStats", true);
        }

        double fps = frameDelta * 1000.0 / elapsedMs;

        if (fps <= 0 || fps > 360) {
            return new Result(-1, "TimeStats", true);
        }

        return new Result(fps, "TimeStats", false);
    }

    private static String normalizeLayerName(String name) {
        return WHITESPACE_RE.matcher(
                        name.replace("\\(", "(").replace("\\)", ")"))
                .replaceAll(" ")
                .trim();
    }
}
