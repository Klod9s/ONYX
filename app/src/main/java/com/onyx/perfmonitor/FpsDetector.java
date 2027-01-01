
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
 * 5. Rendering child, then estimated HWUI FPS (single display only)
 */
public class FpsDetector {

    public interface Shell {
        String surfaceFlingerDump() throws Exception;
        default SfCounterReading surfaceFlingerCounter(String pkg) throws Exception {
            return SfCounterReading.parse(surfaceFlingerDump(), pkg);
        }
        String surfaceFlingerLayers() throws Exception;
        String surfaceFlingerLatency(String layerName) throws Exception;
        String surfaceFlingerTimeStatsDump() throws Exception;

        // Production shells can discover the layer and read its latency in one
        // shell process. Null means the implementation does not support batching.
        default String surfaceFlingerLayerLatencySnapshot(
                String packageName, boolean blastOnly) throws Exception {
            return null;
        }

        // Prefer one shared layer list and the normal latency transport when
        // direct Binder is available. Legacy shells retain batched discovery.
        default boolean preferSharedLayerDiscovery() { return false; }
        // Opt-in for supported transports: bounded foreground startup recovery, not steady polling.
        default boolean fastStartupRecovery() { return false; }
        // WADB can abandon the remainder of an obsolete foreground probe.
        default boolean probeCurrent() { return true; }
        default boolean displayScoped() { return false; }
        default String gfxInfo(String pkg) throws Exception { return ""; }
        // Hierarchy is needed only when normal FPS discovery fails.
        default String renderingHierarchy() throws Exception { return ""; }
        // Dedicated, compact composition for the child-only fallback. Ordinary
        // WADB sampling intentionally has no full SurfaceFlinger dump transport.
        default String renderingChildComposition() throws Exception {
            String dump = surfaceFlingerDump();
            return displayScoped() ? dump : DisplayComposition.selectSingleStack(dump);
        }
        default void beginProbe(String pkg) {}
        default FpsProbeStats probeStats() { return null; }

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
        // Populated only on a newly allocated presentation result before publication.
        FramePeakStream graph;
        float peakMs;
        int peakCount;
        long peakDurationNs;
        boolean peakGap;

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

        Result(
                double fps, String source, boolean pending,
                double averageFrameTimeMs, double frameTimeStdDevMs,
                int stutterCount, double frameRefreshPeriodMs,
                double[] rawIntervals, int droppedGapCount) {
            this.fps = fps;
            this.source = source;
            this.pending = pending;
            this.averageFrameTimeMs = averageFrameTimeMs;
            this.frameTimeStdDevMs = frameTimeStdDevMs;
            this.stutterCount = stutterCount;
            this.frameRefreshPeriodMs = frameRefreshPeriodMs;
            this.frameIntervalsMs = (rawIntervals == null || rawIntervals.length == 0)
                    ? Collections.emptyList()
                    : new SessionData.FixedDoubleList(rawIntervals);
            this.droppedGapCount = droppedGapCount;
        }

        boolean estimated() { return GfxInfoFallback.SOURCE.equals(source); }

        public boolean valid() {
            return fps >= 0;
        }
    }
    private static final Result NONE = new Result(-1, "none", false);

    private static final int M_BLAST = 0;
    private static final int M_COUNTER = 2;
    private static final int M_LATENCY = 3;
    private static final int M_TIMESTATS = 4;
    private static final int[] PROBE_METHODS = {M_BLAST, M_LATENCY, M_COUNTER, M_TIMESTATS};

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
    // A cheap but persistently empty latency source must not starve a
    // counter/TimeStats source that becomes available later in the same app.
    private static final long RECOVERY_DISCOVERY_MS = 2_000;
    private long nextRecoveryDiscoveryAt;
    private static final long STARTUP_RECOVERY_MS = 4000;
    private static final long STARTUP_LOOKUP_MS = 500;
    private long startupRecoveryUntil;
    private boolean startupStatsDeferred;
    private boolean startupRecovering(long now) {
        return now < startupRecoveryUntil;
    }
    // Once a counter has produced a valid rate, avoid paying for a known
    // unavailable latency source every poll. Recheck periodically so a new
    // rendering surface in the same app can still become the preferred source.
    private static final long COUNTER_LATENCY_RECHECK_MS = 5_000;
    private static final long COUNTER_PACING_RECHECK_MS = 2_000;
    private long counterPriorityUntil;
    private int counterPriorityPacingMode = -1;
    private int idleCounterRechecks;
    private boolean counterWasIdle;
    // Only the current scheduled recheck can advance the idle backoff.
    private boolean idleRecheckPass, idleRecheckSparse;

    private void resetCounterPriority() {
        counterPriorityUntil = 0;
        counterPriorityPacingMode = -1;
        idleCounterRechecks = 0;
        counterWasIdle = false;
    }

    private long counterRecheckInterval(int pacingMode) {
        if (pacingMode == 0)
            return Math.min(20_000L, COUNTER_LATENCY_RECHECK_MS * (idleCounterRechecks + 1));
        return idleCounterRechecks >= 3 ? 10_000L
                : COUNTER_PACING_RECHECK_MS * (idleCounterRechecks + 1);
    }

    private void forceLatencyDiscovery(long now) {
        retryAt[M_BLAST] = retryAt[M_LATENCY] = 0;
        blastLayerCheckMs = otherLayerCheckMs = now - LAYER_CACHE_MS;
        blastLookupFailMs = otherLookupFailMs = now - LOOKUP_RETRY_MS;
    }
    private static final long WARM_LAYER_MS = 15_000;
    private static final long PENDING_REVISIT_MS = 750;
    private static final long WARM_NON_BLAST_RECHECK_MS = 1_000;
    private long counterPendingUntil, statsPendingUntil;

    private static void count(Shell shell, FpsProbeStats.Event event) {
        FpsProbeStats stats = shell.probeStats();
        if (stats != null) stats.add(event);
    }
    private static final int MAX_RECENT_PACKAGES = 16;
    private Shell cacheShell;
    private final java.util.LinkedHashMap<String, RecentPackage> recentPackages =
            new java.util.LinkedHashMap<>(MAX_RECENT_PACKAGES, .75f, true);
    private String captureLayer = "";

    // Called under the existing detector lock. No discovery or change to FPS selection.
    String surfaceLayer(Result result) {
        if (!result.valid()) return "";
        switch (result.source) {
            case "BLAST SF latency":
            case "SF latency": return captureLayer;
            case "SF Counter": return lastSfLayer;
            case "TimeStats": return timeStatsLayerName;
            default: return "";
        }
    }

    // Never retain FPS, raw dumps, frame intervals or counter baselines.
    private static final class RecentPackage {
        String layer = "";
        boolean blast;
        long seenAt;
        long latest;
        long counterRetryAt, statsRetryAt;
        long counterPreferredAt = -1;
        int counterMisses, statsMisses;
    }

    private RecentPackage recentPackage() {
        RecentPackage recent = recentPackages.get(pkg);
        if (recent == null) {
            recent = new RecentPackage();
            recentPackages.put(pkg, recent);
            if (recentPackages.size() > MAX_RECENT_PACKAGES)
                recentPackages.remove(recentPackages.keySet().iterator().next());
        }
        return recent;
    }

    private void saveHeavyBackoff() {
        if (pkg.isEmpty() || cacheShell == null) return;
        RecentPackage recent = recentPackage();
        recent.counterRetryAt = Math.max(retryAt[M_COUNTER], counterPendingUntil);
        recent.statsRetryAt = Math.max(retryAt[M_TIMESTATS], statsPendingUntil);
        recent.counterMisses = misses[M_COUNTER];
        recent.statsMisses = misses[M_TIMESTATS];
    }

    private void restoreHeavyBackoff(RecentPackage recent, long now) {
        if (recent == null) return;
        if (recent.counterRetryAt > now) {
            retryAt[M_COUNTER] = recent.counterRetryAt;
            misses[M_COUNTER] = recent.counterMisses;
        }
        if (recent.statsRetryAt > now) {
            retryAt[M_TIMESTATS] = recent.statsRetryAt;
            misses[M_TIMESTATS] = recent.statsMisses;
        }
    }

    // BLAST latency state
    private String blastLayerName = "";
    private long blastLayerCheckMs = 0;
    private long blastLookupFailMs = 0;

    // Other SurfaceView latency state
    private String otherLayerName = "";
    private String renderingChild = "";
    // Last-resort visible app window, separate from child and normal FPS caches.
    private String renderingWindow = "";
    private Shell renderingChildShell;
    private final RenderingChildCounter childCounter = new RenderingChildCounter();
    private long renderingChildCheckedAt = -1, renderingChildRetryAt = 0;
    private boolean childSeenInForeground, childPreviousActive;
    private long childLastDiscoveryAt = -1;
    private long otherLayerCheckMs = 0;
    private long otherLookupFailMs = 0;

    // Session-scoped cursor through SurfaceFlinger presentation timestamps.
    private boolean frameCaptureActive = false;
    private boolean frameCaptureBaselinePending = false;
    private long lastCapturedPresentationNs = 0;
    private long frameCaptureStartNs = Long.MAX_VALUE;

    // SF Counter state
    private String lastSfLayer = "";
    private long lastSfTime = 0;
    private long lastSfFrames = 0;



    // TimeStats state
    private boolean timeStatsWorking = false;
    private long lastUnavailableTimeStatsAt = -1;
    private static final long IDLE_TIMESTATS_RETRY_MS = 10_000;
    private String timeStatsLayerName = "";
    private long lastTimeStatsFrames = -1;
    private long lastTimeStatsTimeMs = 0;

    private volatile double maxDisplayFps = 0;
    public void setMaxDisplayFps(double hz) { maxDisplayFps = hz; }
    // 0 = FPS only, 1 = average frame time, 2 = full live pacing.
    private volatile int livePacingMode = 2;
    private final FramePeakStream.Cursor peakCursor = new FramePeakStream.Cursor();
    private FramePeakStream peakTarget;
    void setPeakTarget(FramePeakStream stream) {
        peakTarget = stream;
        if (stream == null) peakCursor.reset();
    }
    // detect() is synchronized; these buffers never escape the detector.
    private final LatencyTimestampBuffer latencyBuffer = new LatencyTimestampBuffer();
    private final FramePacingSummaryCalculator.LiveWindow liveWindow =
            new FramePacingSummaryCalculator.LiveWindow();
    public void setLivePacingEnabled(boolean enabled) { setLivePacingMode(enabled ? 2 : 0); }
    void setLivePacingMode(int mode) { livePacingMode = mode; }

    public synchronized void reset() {
        recentPackages.clear();
        cacheShell = null;
        resetDetection();
    }

    /** Idle gaps must not contribute counter deltas or captured intervals. */
    synchronized void resetAfterIdle() {
        resetDetection();
    }

    private final GfxInfoFallback gfxInfo = new GfxInfoFallback();
    private boolean missingPreviousProbe;

    private void resetDetection() {
        gfxInfo.reset();
        missingPreviousProbe = false;
        captureLayer = "";
        peakCursor.reset();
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
        renderingChild = "";
        renderingWindow = "";
        renderingChildShell = null;
        childCounter.reset();
        renderingChildCheckedAt = -1;
        renderingChildRetryAt = 0;
        childSeenInForeground = childPreviousActive = false;
        childLastDiscoveryAt = -1;

        lastSfLayer = "";
        lastSfTime = 0;
        lastSfFrames = 0;
        counterPendingUntil = statsPendingUntil = 0;

        timeStatsWorking = false;
        lastUnavailableTimeStatsAt = -1;
        timeStatsLayerName = "";
        lastTimeStatsFrames = -1;
        lastTimeStatsTimeMs = 0;

        java.util.Arrays.fill(lastAliveMs, 0);
        java.util.Arrays.fill(misses, 0);
        java.util.Arrays.fill(retryAt, 0);
        discoveryPending = true;
        quietUntil = 0;
        nextRecoveryDiscoveryAt = 0;
        startupRecoveryUntil = 0;
        startupStatsDeferred = false;
        resetCounterPriority();
    }

    /** Starts collecting unique frame intervals for the next recorded session. */
    public synchronized void beginFrameCapture(long sessionStartNs) {
        if (counterPriorityUntil != 0) {
            discoveryPending = true;
            forceLatencyDiscovery(elapsedRealtime.getAsLong());
        }
        resetCounterPriority();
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
        idleRecheckPass = idleRecheckSparse = false;
        int pacingMode = livePacingMode;
        shell.beginProbe(packageName == null ? "" : packageName);
        Result result = detectInternal(shell, packageName, pacingMode);
        // An idle main window does not prove its independently rendered children
        // are idle. Keep the normal idle reading if the bounded fallback misses.
        boolean active = result.valid() && result.fps > 0;
        if (active) renderingWindow = "";
        if (!active && !result.pending && childPreviousActive && childLastDiscoveryAt >= 0) {
            // A UI scroll just ended. A new embedded video can appear without
            // a package change. Permit one bounded child-only rediscovery.
            renderingChildRetryAt = Math.min(renderingChildRetryAt,
                    Math.max(elapsedRealtime.getAsLong(), childLastDiscoveryAt + 2000));
        }
        if (!result.pending) childPreviousActive = active;
        if ((!result.valid() || result.fps == 0) && !result.pending && shell.probeCurrent()
                && packageName != null && packageName.equals(pkg)) {
            Result child = tryRenderingChild(shell, elapsedRealtime.getAsLong(), false);
            if (child.valid() || child.pending) result = child;
        }
        if (!shell.probeCurrent()) {
            resetDetection();
            return NONE;
        }
        if (result.valid()) {
            // Zero is a genuine idle reading too. Do not increase polling
            // or run heavy fallback probes while a source remains healthy.
            long now = elapsedRealtime.getAsLong();
            if (result.fps > 0) startupRecoveryUntil = 0;
            nextRecoveryDiscoveryAt = now + RECOVERY_DISCOVERY_MS;
            if (shell.preferSharedLayerDiscovery() && !frameCaptureActive
                    && "SF Counter".equals(result.source)
                    && (result.fps > 0 || lastAliveMs[M_TIMESTATS] == 0)) {
                if (result.fps == 0) {
                    if (idleRecheckPass) {
                        idleCounterRechecks = idleRecheckSparse
                                ? Math.min(3, idleCounterRechecks + 1) : 0;
                        if (idleCounterRechecks > 0)
                            count(shell, FpsProbeStats.Event.COUNTER_IDLE_BACKOFF);
                    }
                    counterWasIdle = true;
                } else {
                    idleCounterRechecks = 0;
                    counterWasIdle = false;
                }
                if (counterPriorityUntil == 0) {
                    counterPriorityUntil = now + counterRecheckInterval(pacingMode);
                    counterPriorityPacingMode = pacingMode;
                }
            } else {
                resetCounterPriority();
            }
        } else {
            resetCounterPriority();
        }
        // A single miss can be a surface replacement. Keep pending baselines and
        // real idle readings authoritative. Estimates never change SF recovery timers.
        if (result.valid() || result.pending || pkg.isEmpty()) {
            missingPreviousProbe = false;
            return result;
        }
        long now = elapsedRealtime.getAsLong();
        boolean missing = now >= counterPendingUntil && now >= statsPendingUntil;
        if (missing && missingPreviousProbe) {
            Result estimate = gfxInfo.read(shell, pkg, now, nanoTime, maxDisplayFps);
            if (!shell.probeCurrent()) {
                resetDetection();
                return NONE;
            }
            if (estimate != null) return estimate;
        }
        missingPreviousProbe = missing;
        return result;
    }

    private Result detectInternal(Shell shell, String packageName, int pacingMode) {
        boolean havePackage = packageName != null
                && !"Unknown".equals(packageName)
                && PKG_RE.matcher(packageName).matches();

        if (!havePackage) {
            reset();
            return NONE;
        }

        boolean reuse = shell.preferSharedLayerDiscovery();
        if (reuse ? cacheShell != shell : cacheShell != null) {
            // Scope hints to the live adapter. Never cross modes/connections.
            reset();
            cacheShell = reuse ? shell : null;
        }
        long now = elapsedRealtime.getAsLong();
        boolean switched = !packageName.equals(pkg);
        RecentPackage recent = null;
        if (switched) {
            count(shell, FpsProbeStats.Event.SWITCH);
            saveHeavyBackoff();
            resetDetection();
            pkg = packageName;
            if (shell.fastStartupRecovery()) startupRecoveryUntil = now + STARTUP_RECOVERY_MS;
            if (reuse) {
                recent = recentPackages.get(pkg);
                restoreHeavyBackoff(recent, now);
            }
        }

        if (renderingChildShell == shell && !renderingChild.isEmpty()) {
            Result child = tryRenderingChild(shell, now, true);
            if (child.valid() || child.pending) return child;
            // A replaced or inactive child must not suppress ordinary detection.
            discoveryPending = true;
            quietUntil = 0;
        } else if (renderingChildShell != shell) {
            renderingChild = "";
            renderingWindow = "";
            renderingChildShell = shell;
            childCounter.reset();
            renderingChildRetryAt = 0;
            renderingChildCheckedAt = -1;
            childSeenInForeground = childPreviousActive = false;
            childLastDiscoveryAt = -1;
        }
        boolean discovery = discoveryPending;
        discoveryPending = false;
        if (startupRecovering(now) && (quietUntil == 0 || now >= quietUntil)) {
            // A new surface may appear just after the initial list. Respect
            // per-method deadlines but revisit all eligible sources.
            discovery = true;
        }
        if (counterPriorityUntil != 0 && counterPriorityPacingMode != pacingMode) {
            resetCounterPriority();
            forceLatencyDiscovery(now);
            discovery = true;
            count(shell, FpsProbeStats.Event.COUNTER_IDLE_RESET);
        }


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
        if (!discovery && nextRecoveryDiscoveryAt > 0 && now >= nextRecoveryDiscoveryAt) {
            // Revisit all eligible methods without clearing their backoff
            // or a pending counter baseline. This also works after wake-up
            // when there is no task change to trigger normal discovery.
            discovery = true;
            count(shell, FpsProbeStats.Event.RECOVERY_DISCOVERY);
        }
        if (discovery) nextRecoveryDiscoveryAt = now + RECOVERY_DISCOVERY_MS;

        int[] methods = PROBE_METHODS;
        Result idleResult = null;
        Result pendingCounter = null;
        DiscoveryPass pass = new DiscoveryPass(shell, elapsedRealtime);
        boolean counterAlreadyRead = false;
        if (!discovery && reuse && !frameCaptureActive && counterPriorityUntil != 0) {
            if (now < counterPriorityUntil && now >= retryAt[M_COUNTER]) {
                Result preferred = attempt(M_COUNTER, shell, now, pass);
                counterAlreadyRead = true;
                if (preferred.valid() && !(counterWasIdle && preferred.fps > 0)) {
                    count(shell, FpsProbeStats.Event.COUNTER_STEADY_REUSE);
                    return preferred;
                }
                // Activity after an idle counter is a reason to rediscover
                // latency now, not after the expanded deadline. Preserve the
                // fresh counter as a fallback; never read it twice this pass.
                if (preferred.valid()) idleResult = preferred;
                if (counterWasIdle) {
                    forceLatencyDiscovery(now);
                    count(shell, FpsProbeStats.Event.COUNTER_IDLE_RESET);
                }
                resetCounterPriority();
            } else if (now >= counterPriorityUntil && counterWasIdle
                    && now >= retryAt[M_COUNTER]) {
                idleRecheckPass = true;
                pass.idleCounterRecheck = true;
            } else {
                resetCounterPriority();
            }
            counterPriorityUntil = 0;
            discovery = true;
            nextRecoveryDiscoveryAt = now + RECOVERY_DISCOVERY_MS;
            count(shell, FpsProbeStats.Event.COUNTER_LATENCY_RECHECK);
        }
        if (switched && recent != null && !recent.layer.isEmpty()
                && now >= recent.seenAt && now - recent.seenAt < WARM_LAYER_MS) {
            Result warm = tryWarmLayer(shell, pass, recent, now);
            if (warm != NONE && warm.valid() && warm.fps > 0) {
                count(shell, FpsProbeStats.Event.WARM_HIT);
                // A known working non-BLAST source should get a short chance
                // to keep producing before the next higher-priority search.
                if (!recent.blast) retryAt[M_BLAST] = now + WARM_NON_BLAST_RECHECK_MS;
                quietUntil = 0;
                return warm;
            }
            count(shell, FpsProbeStats.Event.WARM_REJECT);
            // Missing, idle, stale or unchanged cached layer: rediscover now.
            recent.layer = "";
            blastLayerName = otherLayerName = "";
            blastLayerCheckMs = otherLayerCheckMs = 0;
            blastLookupFailMs = otherLookupFailMs = 0;
            retryAt[M_BLAST] = retryAt[M_LATENCY] = 0;
            misses[M_BLAST] = misses[M_LATENCY] = 0;
        } else if (switched) {
            count(shell, FpsProbeStats.Event.WARM_MISS);
        }
        // A previously successful counter source gets one fresh baseline on
        // a warm return. Never carry its old counter or rate across packages.
        // Recording keeps latency-first discovery for actual frametimes.
        if (switched && recent != null && !frameCaptureActive && recent.layer.isEmpty()
                && recent.counterPreferredAt >= 0 && now >= recent.counterPreferredAt
                && now - recent.counterPreferredAt < WARM_LAYER_MS
                && now >= retryAt[M_COUNTER]) {
            Result preferred = attempt(M_COUNTER, shell, now, pass);
            if (preferred.pending || preferred.valid()) {
                count(shell, FpsProbeStats.Event.COUNTER_PREFERRED);
                retryAt[M_BLAST] = retryAt[M_LATENCY] = now + 750;
                quietUntil = 0;
                return preferred;
            }
            recent.counterPreferredAt = -1;
            counterAlreadyRead = true;
        }
        if (discovery) count(shell, FpsProbeStats.Event.DISCOVERY);

        for (int method : methods) {
            if (!shell.probeCurrent()) return NONE;
            if (method == M_COUNTER && counterAlreadyRead) continue;
            if (now < retryAt[method]) {
                if (method == M_COUNTER || method == M_TIMESTATS)
                    count(shell, FpsProbeStats.Event.HEAVY_DEFER);
                if (!discovery) continue;
            }

            // One short startup deferral only. A fresh counter baseline
            // can produce a rate on the next poll; do not pay for an optional
            // heavy TimeStats query first. A known TimeStats source, recording
            // or a failed follow-up always retains normal discovery.
            if (method == M_TIMESTATS && shell.fastStartupRecovery()
                    && startupRecovering(now) && !frameCaptureActive && pacingMode == 0
                    && pendingCounter != null && idleResult == null && !startupStatsDeferred
                    && !timeStatsWorking && lastAliveMs[M_TIMESTATS] == 0
                    && (recent == null || recent.statsRetryAt <= now)) {
                startupStatsDeferred = true;
                count(shell, FpsProbeStats.Event.STARTUP_TIMESTATS_DEFER);
                break;
            }
            Result result = attempt(method, shell, now, pass);
            if (!shell.probeCurrent()) return NONE;
            if (method == M_COUNTER && result.pending) pendingCounter = result;

            if (result.valid()) {
                // A zero means "nothing presented recently". While discovering,
                // keep looking for a live source and only fall back to the zero
                // if every source is idle.
                if (result.fps > 0 || !discovery) {
                    if (!discovery && result.fps == 0 && method != M_TIMESTATS
                            && lastAliveMs[M_TIMESTATS] != 0) {
                        Result stats = attempt(M_TIMESTATS, shell, now, pass);
                        if (stats.valid()) result = stats;
                    }
                    quietUntil = 0;
                    return result;
                }
                if (idleResult == null) idleResult = result;
                continue;
            }

            if (!discovery) {
                if ((method == M_BLAST || method == M_LATENCY)
                        && lastAliveMs[M_COUNTER] != 0) {
                    Result fallback = counterAlreadyRead ? NONE : attempt(M_COUNTER, shell, now, pass);
                    if (fallback.valid() && (fallback.fps > 0 || lastAliveMs[M_TIMESTATS] == 0))
                        return fallback;
                    if (lastAliveMs[M_TIMESTATS] != 0) {
                        Result stats = attempt(M_TIMESTATS, shell, now, pass);
                        if (stats.valid()) return stats;
                    }
                    return fallback.valid() ? fallback : NONE;
                }
                if (method != M_TIMESTATS && lastAliveMs[M_TIMESTATS] != 0) {
                    Result stats = attempt(M_TIMESTATS, shell, now, pass);
                    if (stats.valid()) return stats;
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
        quietUntil = anyLayerFound ? 0 : now + (startupRecovering(now) ? STARTUP_LOOKUP_MS : 5000);
        // A pending counter is an available source, not a discovery failure.
        // Give its fresh baseline time to advance rather than hiding FPS for
        // the entire five-second no-source quiet window. Keep the existing
        // legacy-only scheduling unchanged.
        if (!anyLayerFound && reuse) {
            if (counterPendingUntil > now && lastSfTime != 0)
                quietUntil = Math.min(quietUntil, lastSfTime + 200);
            if (statsPendingUntil > now && lastTimeStatsTimeMs != 0)
                quietUntil = Math.min(quietUntil, lastTimeStatsTimeMs + 500);
        }
        // A returning app whose expensive probes were deliberately deferred
        // should retry when the original backoff expires, not after a new 5s wait.
        if (!anyLayerFound && switched && recent != null) {
            if (recent.counterRetryAt > now) quietUntil = Math.min(quietUntil, recent.counterRetryAt);
            if (recent.statsRetryAt > now) quietUntil = Math.min(quietUntil, recent.statsRetryAt);
        }
        // Keep a real baseline visible to the FPS worker so it can
        // schedule the second counter read sooner. Never invent a rate.
        if (shell.fastStartupRecovery() && startupRecovering(now)
                && !frameCaptureActive && pendingCounter != null)
            return pendingCounter;
        return NONE;
    }

    private Result tryWarmLayer(Shell shell, DiscoveryPass pass, RecentPackage recent, long now) {
        try {
            if (!shell.probeCurrent()) return NONE;
            String raw = shell.surfaceFlingerLatency(recent.layer);
            if (!shell.probeCurrent()) return NONE;
            if (raw == null || raw.isEmpty() || raw.contains("permission")
                    || raw.contains("does not exist")
                    || raw.contains(ExperimentalLatencyTransport.ERROR_PREFIX)) {
                count(shell, FpsProbeStats.Event.WARM_INVALID);
                return NONE;
            }
            latencyBuffer.parse(raw);
            if (latencyBuffer.size < 2 || latencyBuffer.refreshPeriodMs <= 0) {
                count(shell, FpsProbeStats.Event.WARM_SPARSE);
                pass.rejectedLayer = recent.layer;
                return NONE;
            }
            long latest = latencyBuffer.values[latencyBuffer.size - 1];
            long age = nanoTime.getAsLong() - latest;
            if (age < 0 || age > 1_000_000_000L) {
                count(shell, FpsProbeStats.Event.WARM_STALE);
                pass.rejectedLayer = recent.layer;
                return NONE;
            }
            if (latest <= recent.latest) {
                count(shell, FpsProbeStats.Event.WARM_UNCHANGED);
                pass.rejectedLayer = recent.layer;
                return NONE;
            }
            pass.warmLayer = recent.layer;
            pass.warmDump = raw;
            if (recent.blast) {
                blastLayerName = recent.layer;
                blastLayerCheckMs = now;
            } else {
                otherLayerName = recent.layer;
                otherLayerCheckMs = now;
            }
            Result result = attempt(recent.blast ? M_BLAST : M_LATENCY, shell, now, pass);
            if (!result.valid() || result.fps <= 0) count(shell, FpsProbeStats.Event.WARM_RESULT_INVALID);
            return result;
        } catch (Exception | LinkageError ignored) {
            count(shell, FpsProbeStats.Event.WARM_INVALID);
            return NONE;
        } finally {
            pass.warmLayer = pass.warmDump = null;
        }
    }

    private Result attempt(int method, Shell shell, long now, DiscoveryPass pass) {

        if (now < retryAt[method] || !shell.probeCurrent()) {
            return NONE;
        }

        Result r;

        try {
            switch (method) {

                case M_BLAST:
                    r = bySurfaceFlingerLatency(shell, now, true, pass);
                    break;

                case M_COUNTER:
                    count(shell, FpsProbeStats.Event.COUNTER);
                    r = bySurfaceFlingerCounter(shell, now);
                    if (pass.idleCounterRecheck && r.valid() && r.fps == 0) {
                        idleRecheckSparse = pass.sparseLatencySeen;
                        pass.validIdleCounter = true;
                    }
                    counterPendingUntil = r.pending ? elapsedRealtime.getAsLong() + PENDING_REVISIT_MS : 0;
                    if (r.valid()) {
                        count(shell, FpsProbeStats.Event.COUNTER_VALID);
                        if (r.fps > 0 && cacheShell == shell) {
                            RecentPackage known = recentPackage();
                            known.counterPreferredAt = now;
                            if (!known.layer.isEmpty() && now - known.seenAt >= WARM_LAYER_MS)
                                known.layer = "";
                        }
                    }
                    if (r.pending) count(shell, FpsProbeStats.Event.COUNTER_PENDING);
                    break;

                case M_LATENCY:
                    r = bySurfaceFlingerLatency(shell, now, false, pass);
                    break;

                case M_TIMESTATS:
                    // Only a recent actual miss plus current idle evidence can
                    // defer this optional query. A live/pending TimeStats source,
                    // recording, or failed counter always retains discovery.
                    if (!frameCaptureActive && pass.idleCounterRecheck
                            && pass.validIdleCounter && pass.sparseLatencySeen
                            && !timeStatsWorking && lastAliveMs[M_TIMESTATS] == 0
                            && lastUnavailableTimeStatsAt >= 0
                            && now >= lastUnavailableTimeStatsAt
                            && now - lastUnavailableTimeStatsAt < IDLE_TIMESTATS_RETRY_MS) {
                        count(shell, FpsProbeStats.Event.TIMESTATS_IDLE_DEFER);
                        return NONE;
                    }
                    // TimeStats accepts only app-owned SurfaceView layers.
                    // If a fresh, nonempty list from this pass proves none
                    // exist, a second list + dump cannot help this pass.
                    if (pass.loaded && pass.layers != null && !pass.layers.trim().isEmpty()
                            && !pass.layers.contains(ExperimentalLatencyTransport.ERROR_PREFIX)
                            && !pass.layers.toLowerCase(java.util.Locale.ROOT).contains("permission denial")
                            && !hasTimeStatsLayer(pass.layers, pkg)) {
                        count(shell, FpsProbeStats.Event.TIMESTATS_NO_LAYER);
                        r = NONE;
                        break;
                    }
                    count(shell, FpsProbeStats.Event.TIMESTATS);
                    r = byTimeStats(shell, pass);
                    lastUnavailableTimeStatsAt = r == NONE ? elapsedRealtime.getAsLong() : -1;
                    statsPendingUntil = r.pending ? elapsedRealtime.getAsLong() + PENDING_REVISIT_MS : 0;
                    if (r.valid()) count(shell, FpsProbeStats.Event.TIMESTATS_VALID);
                    break;

                default:
                    r = NONE;
                    break;
            }

        } catch (Exception e) {
            return NONE; // service not ready: don't touch misses/retryAt
        }

        if (!shell.probeCurrent()) return NONE;
        if (r == NONE) {
            misses[method]++;

            long[] steps;
            if (method == M_BLAST || method == M_LATENCY) {
                steps = CHEAP_RETRY_MS;
            } else {
                boolean workedRecently = lastAliveMs[method] != 0
                        && now - lastAliveMs[method] < RECENT_OK_MS;
                steps = (workedRecently || startupRecovering(now)) ? FAST_RETRY_MS : SLOW_RETRY_MS;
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

        SfCounterReading reading = shell.surfaceFlingerCounter(pkg);
        now = elapsedRealtime.getAsLong();
        if (reading == null) return NONE;
        long totalFrames = reading.frames;
        if (!reading.layer.equals(lastSfLayer)) {
            lastSfLayer = reading.layer;
            lastSfTime = 0;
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
            Shell shell, long now, boolean blastOnly, DiscoveryPass pass) throws Exception {

        String selectedLayer;
        String source;
        String out = null;
        boolean refreshedLayer;
        long lookupRetry = startupRecovering(now) ? STARTUP_LOOKUP_MS : LOOKUP_RETRY_MS;

        if (blastOnly) {
            if (blastLayerName.isEmpty()) {
                // Nothing found yet: retry slowly instead of on every probe.
                refreshedLayer = blastLookupFailMs == 0 && startupRecovering(now) || now - blastLookupFailMs >= lookupRetry;
            } else {
                refreshedLayer = now - blastLayerCheckMs >= LAYER_CACHE_MS;
            }
            if (refreshedLayer) {
                LayerLatencySnapshot snapshot = discoverLayer(shell, pass, true);
                blastLayerName = snapshot.layerName;
                out = snapshot.latencyDump;
                blastLayerCheckMs = now;
                if (blastLayerName.isEmpty()) {
                    blastLookupFailMs = now;
                }
            }

            selectedLayer = blastLayerName;
            source = "BLAST SF latency";
        } else {
            if (otherLayerName.isEmpty()) {
                refreshedLayer = otherLookupFailMs == 0 && startupRecovering(now) || now - otherLookupFailMs >= lookupRetry;
            } else {
                refreshedLayer = now - otherLayerCheckMs >= LAYER_CACHE_MS;
            }
            if (refreshedLayer) {
                LayerLatencySnapshot snapshot = discoverLayer(shell, pass, false);
                otherLayerName = snapshot.layerName;
                out = snapshot.latencyDump;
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

        if (out == null && !frameCaptureActive && shell.preferSharedLayerDiscovery()
                && selectedLayer.equals(pass.rejectedLayer)) {
            count(shell, FpsProbeStats.Event.SAME_PASS_LAYER_SKIP);
            return NONE;
        }
        if (out == null) {
            out = selectedLayer.equals(pass.warmLayer)
                    ? pass.warmDump : shell.surfaceFlingerLatency(selectedLayer);
        }

        if (out == null || out.isEmpty()
                || out.contains("permission")
                || out.contains("does not exist")
                || out.contains(ExperimentalLatencyTransport.ERROR_PREFIX)) {

            if (blastOnly) {
                blastLayerName = "";
            } else {
                otherLayerName = "";
            }

            return NONE;
        }

        latencyBuffer.parse(out);
        double refreshPeriodMs = latencyBuffer.refreshPeriodMs;
        long[] presents = latencyBuffer.values;
        int presentCount = latencyBuffer.size;
        if (presentCount < 2) {
            if (pass.idleCounterRecheck && presentCount == 0
                    && ExperimentalLatencyTransport.zeroPresentationHeader(out, latencyBuffer) >= 0)
                pass.sparseLatencySeen = true;
            if (shell.preferSharedLayerDiscovery()) pass.rejectedLayer = selectedLayer;
            return refreshedLayer ? NONE : dropLayer(blastOnly);
        }
        long latest = presents[presentCount - 1];

        // Ignore stale or future timestamps.
        long age = nanoTime.getAsLong() - latest;
        if (age < 0 || age > 1_000_000_000L) {
            // Idle, or the layer was swapped. Re-check the layer at most once per second.
            long due = now - LAYER_CACHE_MS + 1000;
            if (blastOnly) blastLayerCheckMs = Math.min(blastLayerCheckMs, due);
            else           otherLayerCheckMs = Math.min(otherLayerCheckMs, due);
            return new Result(0, source, false);
        }

        return resultFromPresentations(shell, now, selectedLayer, source, blastOnly, true);
    }

    private Result tryRenderingChild(Shell shell, long now, boolean cached) {
        if (!shell.probeCurrent()) return NONE;
        try {
            if (!cached && now < renderingChildRetryAt) {
                if (renderingWindow.isEmpty()) return NONE;
                Result result = readRenderingChild(shell, now, renderingWindow);
                if (result.valid() && result.fps > 0) return result;
                renderingWindow = "";
                return NONE;
            }
            // Refresh display membership on the existing bounded discovery cadence.
            renderingWindow = "";
            if (cached && childCounter.active() && now - renderingChildCheckedAt < 5000) {
                Result verified = readChildCounters(shell, now, null, null, null);
                if (verified != null) return verified;
                // Counter transport unavailable: retain the established latency fallback.
                childCounter.reset();
            }
            if (cached && now - renderingChildCheckedAt < 5000) {
                Result result = readRenderingChild(shell, now, renderingChild);
                if (result.valid()) return result;
                renderingChild = "";
                renderingChildRetryAt = 0;
                return NONE;
            }
            childLastDiscoveryAt = now;
            if (!cached) renderingChildRetryAt = now + (childSeenInForeground ? 2000 : 5000);
            String hierarchy = shell.renderingHierarchy();
            java.util.List<String> candidates = RenderingChildLayers.candidates(hierarchy, pkg);
            boolean hadRenderingHierarchy = !candidates.isEmpty();
            String compact = null;
            java.util.Set<String> visible = java.util.Collections.emptySet();
            if (shell.displayScoped()) {
                // The global hierarchy proves ancestry, not display membership.
                // Require the exact buffer-backed layer in scoped composition.
                java.util.Set<String> scoped = new java.util.HashSet<>(
                        java.util.Arrays.asList(shell.surfaceFlingerLayers().split("\n")));
                visible = scoped;
                candidates.removeIf(layer -> !scoped.contains(layer));
            } else if (!candidates.isEmpty()) {
                // Feed apps can retain detached child surfaces in the global list.
                // Prefer only currently composed buffers when the phone dump
                // proves one stack; preserve legacy behavior if unavailable.
                try {
                    compact = shell.renderingChildComposition();
                    if (!DisplayComposition.failed(compact) && !compact.isEmpty()) {
                        java.util.Set<String> composed = new java.util.HashSet<>(
                                java.util.Arrays.asList(DisplayComposition.layers(compact).split("\n")));
                        visible = composed;
                        candidates.removeIf(layer -> !composed.contains(layer));
                    }
                } catch (InterruptedException interrupted) { throw interrupted; }
                catch (Exception | LinkageError ignored) { compact = null; }
            }
            if (!shell.probeCurrent()) return NONE;
            if (candidates.isEmpty() && (!hadRenderingHierarchy || visible.isEmpty())) {
                // No proven rendering descendants: avoid repeated hierarchy
                // dumps on ordinary idle apps. A foreground change resets this.
                renderingChild = "";
                childCounter.reset();
                renderingChildRetryAt = now + (childSeenInForeground ? 2000 : 15000);
                return NONE;
            }
            childSeenInForeground = true;
            // Only ambiguous, display-verified multi-child rendering needs buffer
            // verification. Normal FPS methods and single-child latency are unchanged.
            if (candidates.size() > 1) {
                Result verified = readChildCounters(shell, now, candidates, compact,
                        RenderingChildLayers.underlayPairs(hierarchy, candidates));
                if (verified != null) {
                    renderingChildCheckedAt = now;
                    return verified;
                }
            }
            childCounter.reset();
            if (cached && candidates.contains(renderingChild)) {
                Result result = readRenderingChild(shell, now, renderingChild);
                if (result.valid()) {
                    renderingChildCheckedAt = now;
                    return result;
                }
            }
            renderingChild = "";
            renderingChildRetryAt = now + 2000;
            int attempts = 0;
            for (String layer : candidates) {
                if (++attempts > 3 || !shell.probeCurrent()) break;
                Result result = readRenderingChild(shell, now, layer);
                if (result.valid()) {
                    renderingChild = layer;
                    renderingChildShell = shell;
                    renderingChildCheckedAt = now;
                    quietUntil = 0;
                    // Optional platform logging must never invalidate a measured
                    // result (including local JVM tests with stub Android APIs).
                    try {
                        Log.i("OnyxBinderFPS", "Rendering child selected: pkg=" + pkg + " layer=" + layer);
                    } catch (RuntimeException | LinkageError ignored) {}
                    return result;
                }
            }
            // An embedded SurfaceView may remain composed while the app window
            // renders its own UI. Only after every established child source
            // fails, try a package-owned, display-verified VRI buffer. Do not
            // promote it into the child cache: normal/child sources keep priority.
            int windows = 0;
            for (String layer : visible) {
                if (!layer.startsWith("VRI-" + pkg + "/")) continue;
                if (++windows > 2 || !shell.probeCurrent()) break;
                Result result = readRenderingChild(shell, now, layer);
                if (result.valid() && result.fps > 0) {
                    renderingWindow = layer;
                    quietUntil = 0;
                    try {
                        Log.i("OnyxBinderFPS", "Rendering window recovery: pkg=" + pkg + " layer=" + layer);
                    } catch (RuntimeException | LinkageError ignored) {}
                    return result;
                }
            }
        } catch (Exception | LinkageError failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
        }
        renderingChild = "";
        renderingWindow = "";
        return NONE;
    }

    // Null means the scoped counter format is unavailable, not an idle result.
    private Result readChildCounters(Shell shell, long now, List<String> candidates, String compact,
                                     java.util.Map<String, String> underlayPairs) throws Exception {
        if (candidates == null && !childCounter.due(now)) return childCounter.result();
        String snapshot = compact;
        if (snapshot == null) {
            try {
                snapshot = shell.renderingChildComposition();
            } catch (InterruptedException interrupted) { throw interrupted; }
            catch (Exception | LinkageError unavailable) { return null; }
        }
        if (!shell.probeCurrent()) return NONE;
        long finished = elapsedRealtime.getAsLong();
        Result result = childCounter.sample(snapshot, candidates, renderingChild, finished, maxDisplayFps, underlayPairs);
        if (result == null) return null;
        if (result.valid() && result.fps == 0) {
            // All verified children stopped. Give normal foreground detection
            // a chance to recover rather than pinning an inactive child.
            renderingChild = "";
            renderingChildRetryAt = now + 1000;
            childCounter.reset();
            return NONE;
        }
        String previousChild = renderingChild;
        renderingChild = childCounter.selected();
        renderingChildShell = shell;
        if (result.pending || !renderingChild.equals(previousChild)) {
            try {
                Log.i("OnyxBinderFPS", "Child counter: pkg=" + pkg + " scoped="
                        + shell.displayScoped() + " layer=" + renderingChild + " fps=" + result.fps);
            } catch (RuntimeException | LinkageError ignored) {}
        }
        quietUntil = 0;
        return result;
    }

    private Result readRenderingChild(Shell shell, long now, String layer) throws Exception {
        String raw = shell.surfaceFlingerLatency(layer);
        if (!shell.probeCurrent() || raw == null || raw.isEmpty()
                || raw.contains(ExperimentalLatencyTransport.ERROR_PREFIX)) return NONE;
        latencyBuffer.parse(raw);
        if (latencyBuffer.size < 2 || latencyBuffer.refreshPeriodMs <= 0) return NONE;
        long age = nanoTime.getAsLong() - latencyBuffer.values[latencyBuffer.size - 1];
        if (age < 0 || age > 1_000_000_000L) return NONE;
        return resultFromPresentations(shell, now, layer, "SF latency", false, false);
    }

    // Both normal and descendant latency use identical pacing/capture semantics.
    private Result resultFromPresentations(Shell shell, long now, String selectedLayer,
                                           String source, boolean blastOnly, boolean remember) {
        double refreshPeriodMs = latencyBuffer.refreshPeriodMs;
        long[] presents = latencyBuffer.values;
        int presentCount = latencyBuffer.size;
        long latest = presents[presentCount - 1];
        long windowStart = latest - 500_000_000L;

        int windowIndex = 0;
        int endIndex = presentCount - 1;
        while (windowIndex < endIndex && presents[windowIndex] < windowStart) windowIndex++;
        // Low frame rate: fall back to the last two frames.
        windowIndex = Math.min(windowIndex, endIndex - 1);

        long first = presents[windowIndex];
        long last = presents[endIndex];

        if (last <= first) {
            return NONE;
        }

        int frameIntervals = endIndex - windowIndex;
        double fps = frameIntervals * 1.0e9 / (last - first);

        if (fps <= 0 || fps > 360) {
            return NONE;
        }

        // A different surface within the SAME package must not inherit the
        // previous presentation cursor. Do not clear SurfaceFlinger's buffer.
        if (!captureLayer.isEmpty() && !captureLayer.equals(selectedLayer)) {
            peakCursor.reset();
            lastCapturedPresentationNs = 0;
            frameCaptureBaselinePending = frameCaptureActive;
            frameCaptureStartNs = Long.MAX_VALUE;
        }
        captureLayer = selectedLayer;
        CapturedIntervals captured = collectNewFrameIntervals(presents, presentCount);
        if (remember && cacheShell == shell && shell.preferSharedLayerDiscovery()) {
            RecentPackage recent = recentPackage();
            recent.layer = selectedLayer;
            recent.blast = blastOnly;
            recent.seenAt = now;
            recent.latest = latest;
        }

        // Faster-reacting FPS: only the newest 500 ms, if there are enough frames.
// The pacing stats below still use the full one-second window.
        double shownFps = fps;
        long fastStart = last - 250_000_000L;
        int fastCount = 0;
        long fastFirst = 0;

        for (int i = windowIndex; i <= endIndex; i++) {
            long timestamp = presents[i];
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
            for (int i = windowIndex + 1; i <= endIndex; i++) {
                double ms = (presents[i] - presents[i - 1]) / 1_000_000.0;
                if (ms >= FramePacingSummaryCalculator.MIN_VALID_INTERVAL_MS
                        && ms <= FramePacingSummaryCalculator.RECORDING_GAP_THRESHOLD_MS) {
                    total += ms;
                    count++;
                }
            }
            if (count > 0) averageFrameTime = total / count;
        } else if (pacingMode == 2) {
            FramePacingSummaryCalculator.Result livePacing =
                    liveWindow.calculate(presents, windowIndex, endIndex, refreshPeriodMs);
            averageFrameTime = livePacing.averageFrameTimeMs;
            standardDeviation = livePacing.standardDeviationMs;
            stutterCount = livePacing.hitchCount;
        }

        Result result = new Result(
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
        if (peakTarget != null) {
            result.graph = peakTarget;
            result.peakMs = peakCursor.read(peakTarget, presents, presentCount);
            result.peakCount = peakCursor.count;
            result.peakDurationNs = peakCursor.durationNs;
            result.peakGap = peakCursor.gap;
        }
        return result;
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
    private static final double[] EMPTY_INTERVALS = new double[0];

    private static final class CapturedIntervals {
        static final CapturedIntervals EMPTY = new CapturedIntervals(EMPTY_INTERVALS, 0);
        final double[] intervals;
        final int droppedGapCount;

        CapturedIntervals(double[] intervals, int droppedGapCount) {
            this.intervals = intervals;
            this.droppedGapCount = droppedGapCount;
        }
    }

    private CapturedIntervals collectNewFrameIntervals(long[] presents, int presentCount) {
        if (!frameCaptureActive || presentCount == 0) {
            return CapturedIntervals.EMPTY;
        }

        long latest = presents[presentCount - 1];
        int previousIndex;
        int droppedGaps = 0;

        if (frameCaptureBaselinePending || lastCapturedPresentationNs == 0) {
            if (frameCaptureStartNs == Long.MAX_VALUE) {
                previousIndex = presentCount - 1;
            } else {
                previousIndex = 0;
                while (previousIndex < presentCount
                        && presents[previousIndex] < frameCaptureStartNs) {
                    previousIndex++;
                }
                if (previousIndex >= presentCount) {
                    lastCapturedPresentationNs = latest;
                    frameCaptureBaselinePending = false;
                    return CapturedIntervals.EMPTY;
                }
            }
            lastCapturedPresentationNs = presents[previousIndex];
            frameCaptureBaselinePending = false;
        } else {
            previousIndex = java.util.Arrays.binarySearch(
                    presents, 0, presentCount, lastCapturedPresentationNs);
            if (previousIndex < 0) {
                // Rolling buffer overwrote our cursor or reset: record a capture gap.
                droppedGaps = 1;
                int insertionPoint = -previousIndex - 1;
                if (insertionPoint >= presentCount) {
                    lastCapturedPresentationNs = latest;
                    return new CapturedIntervals(EMPTY_INTERVALS, droppedGaps);
                }
                previousIndex = insertionPoint;
            }
        }

        int maxCount = Math.max(0, presentCount - previousIndex - 1);
        double[] intervals = maxCount == 0 ? EMPTY_INTERVALS : new double[maxCount];
        int count = 0;
        for (int i = previousIndex + 1; i < presentCount; i++) {
            long deltaNs = presents[i] - presents[i - 1];
            double intervalMs = deltaNs / 1_000_000.0;
            if (deltaNs > 0 && Double.isFinite(intervalMs)
                    && intervalMs >= FramePacingSummaryCalculator.MIN_VALID_INTERVAL_MS) {
                intervals[count++] = intervalMs;
            }
        }
        if (count == 0) {
            intervals = EMPTY_INTERVALS;
        } else if (count < intervals.length) {
            intervals = java.util.Arrays.copyOf(intervals, count);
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

    // A single detect() pass can try BLAST and non-BLAST. Never retain a
    // raw layer list across polls, packages or worker/transport lifetimes.
    private static final class DiscoveryPass {
        final Shell shell;
        String warmLayer, warmDump, rejectedLayer;
        private boolean loaded;
        boolean idleCounterRecheck, sparseLatencySeen, validIdleCounter;
        private String layers;
        private long layersAt = -1;
        private final java.util.function.LongSupplier clock;
        DiscoveryPass(Shell shell, java.util.function.LongSupplier clock) {
            this.shell = shell;
            this.clock = clock;
        }
        boolean freshLayers(long now) {
            return loaded && layersAt >= 0 && now >= layersAt && now - layersAt <= 250
                    && layers != null && !layers.trim().isEmpty()
                    && !layers.contains(ExperimentalLatencyTransport.ERROR_PREFIX)
                    && !layers.toLowerCase(java.util.Locale.ROOT).contains("permission denial");
        }
        String layers() throws Exception {
            if (!loaded) {
                count(shell, FpsProbeStats.Event.LIST);
                layers = shell.surfaceFlingerLayers();
                layersAt = clock.getAsLong();
                loaded = true;
            }
            return layers;
        }
    }

    private LayerLatencySnapshot discoverLayer(Shell shell, DiscoveryPass pass,
                                               boolean blastOnly) throws Exception {
        if (shell.preferSharedLayerDiscovery()) {
            String layers = null;
            try { layers = pass.layers(); }
            catch (Exception ignored) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
            }
            if (layers != null && !layers.trim().isEmpty()
                    && !layers.contains(ExperimentalLatencyTransport.ERROR_PREFIX)
                    && !layers.contains("Permission Denial")) {
                // Let the existing verified transport read the selected layer.
                // Both latency methods use the same list, even on a BLAST miss.
                String layer = selectBatchedLayer(layers, blastOnly);
                // Preserve the established separate-lookup fallback when the
                // batch ranking yields nothing, without rereading the list.
                if (layer.isEmpty()) layer = findLayer(layers, blastOnly);
                return new LayerLatencySnapshot(layer, null);
            }
        }
        if (shell.displayScoped())
            return new LayerLatencySnapshot(findLayer(pass.layers(), blastOnly), null);
        count(shell, FpsProbeStats.Event.BATCH);
        LayerLatencySnapshot snapshot = readLayerLatencySnapshot(shell, pkg, blastOnly);
        if (snapshot != null) return snapshot;
        return new LayerLatencySnapshot(findLayer(pass.layers(), blastOnly), null);
    }

    // Mirror the existing awk batch ranking, including VRI- names that
    // do not contain a slash. Keep the legacy Java fallback unchanged.
    private String selectBatchedLayer(String out, boolean blastOnly) {
        String surface = "", vri = "", window = "";
        for (String raw : out.split("\n")) {
            if (!raw.contains(pkg)) continue;
            boolean sv = raw.contains("SurfaceView");
            boolean blast = raw.contains("BLAST");
            String line = raw.trim();
            int start = line.indexOf('{');
            int end = line.indexOf(" parentId=");
            if (start >= 0 && end > start) line = line.substring(start + 1, end);
            if (blastOnly) {
                if (sv && blast) return line;
            } else if (sv) {
                if (!blast && surface.isEmpty()) surface = line;
            } else if (line.startsWith("VRI-")) {
                if (vri.isEmpty()) vri = line;
            } else if (window.isEmpty() && line.contains("/")
                    && !line.contains("Background") && !line.contains("Task")
                    && !line.contains("Splash") && !line.contains("leash")
                    && !line.contains("Bounds") && !line.contains("InputSink")) {
                window = line;
            }
        }
        return !surface.isEmpty() ? surface : !vri.isEmpty() ? vri : window;
    }

    private String findLayer(String out, boolean blastOnly) {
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


    private static boolean hasTimeStatsLayer(String layers, String pkg) {
        for (String line : layers.split("\n"))
            if (line.contains("SurfaceView") && line.contains(pkg)) return true;
        return false;
    }

    private Result byTimeStats(Shell shell, DiscoveryPass pass) throws Exception {

        // The default snapshot otherwise issues a second list request.
        // Reuse only a fresh, successful list from this exact pass; retain
        // the ordinary snapshot during capture and for non-opted-in transports.
        String snapshot;
        if (shell.fastStartupRecovery() && !frameCaptureActive && livePacingMode == 0
                && pass.freshLayers(elapsedRealtime.getAsLong()) && shell.probeCurrent()) {
            count(shell, FpsProbeStats.Event.TIMESTATS_LIST_REUSE);
            snapshot = "__ONYX_LAYERS__\n" + pass.layers
                    + "\n__ONYX_TIMESTATS__\n" + shell.surfaceFlingerTimeStatsDump();
        } else {
            snapshot = shell.surfaceFlingerTimeStatsSnapshot();
        }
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
