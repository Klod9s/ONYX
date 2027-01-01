package com.onyx.perfmonitor;

import android.content.Context;
import android.os.BatteryManager;
import android.content.pm.PackageManager;
import rikka.shizuku.Shizuku;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/**
 * Context-independent owner for the live metric sampling state.
 * The Activity and foreground overlay service can each own an instance;
 * only one should sample at a time.
 */
final class MonitoringEngine {
    private final Context context;
    private final android.content.SharedPreferences appSettings;
    private final HardwarePathProfileManager hardwareProfiles;
    private int profileGeneration = -1;
    // Only report profile selection transitions; never log each sample or sensor path.
    private final MetricProfileRoute profileRoute = new MetricProfileRoute();
    private final ProfiledMetricsScript.Cache profiledScripts = new ProfiledMetricsScript.Cache();
    private final BatteryCurrent batteryCurrent;
    private volatile IOnyxUserService shizukuService;
    private volatile long shizukuServiceEpoch;
    // Lazily instantiated only when the user opts into the Android 11+ test mode.
    private volatile WirelessAdbBackend wadb;
    private final GpuPathRecovery gpuFreqRecovery = new GpuPathRecovery();
    private final GpuPathRecovery gpuLoadRecovery = new GpuPathRecovery();
    private long wadbForegroundLogAt = -1;
    private int wadbForegroundFlags = -1;
    private Object wadbForegroundToken;
    // Accessed only under foregroundLookupLock.
    private OverlayMetricsStore.DisplayScope wadbForegroundScope;
    // A display change is a discontinuity, not an interval between games.
    // Guarded by the engine monitor; consumed only by an accepted recording sample.
    private boolean displayCaptureGap;
    private final ExperimentalForegroundTransport wadbDirectForeground =
            new ExperimentalForegroundTransport(message -> logBinderForeground("WADB", message));
    private final ExperimentalForegroundTransport wadbStructuredForeground =
            new ExperimentalForegroundTransport(message -> logBinderForeground("WADB", message),
                    ExperimentalForegroundTransport.SHIZUKU_TASK_RECHECK_MS,
                    "structured Binder", "previous lookup");
    private static final String[] WADB_FREQ_PATHS = {
            "/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq", "/sys/class/kgsl/kgsl-3d0/gpuclk",
            "/sys/class/kgsl/kgsl-3d0/clock_mhz", "/sys/kernel/gpu/gpu_clock",
            GpuFrequency.MALI, GpuFrequency.XCLIPSE, StockSensorExtras.MTK_FREQ,
            GpuFrequency.MTK_STATUS, GpuFrequency.MTK_THERMAL, GpuFrequency.MTK_LEGACY,
            GpuFrequency.GED_PROC, GpuFrequency.GED_PROC_ALT, GpuFrequency.POWERVR,
            GpuFrequency.TEGRA, GpuFrequency.OMAP
    };
    private static final String[] WADB_LOAD_PATHS = {
            "/sys/class/kgsl/kgsl-3d0/gpu_busy_percentage", "/sys/class/kgsl/kgsl-3d0/gpubusy",
            "/sys/kernel/gpu/gpu_busy", "/sys/kernel/ged/hal/gpu_utilization",
            "/sys/class/misc/mali0/device/utilisation", "/sys/class/misc/mali0/device/utilization",
            "/sys/class/misc/mali0/device/devfreq/load",
            "/sys/devices/platform/17000000.sgpu/devfreq/17000000.sgpu/load"
    };
    private final FpsDetector fpsDetector = new FpsDetector();
    private volatile boolean frameCaptureRequested;
    private volatile long frameCaptureEpoch;
    private Object lastWadbSampleToken;
    private final WirelessAdbRecoveryPolicy.RecordingGap wadbRecordingGap =
            new WirelessAdbRecoveryPolicy.RecordingGap();
    private volatile boolean frameCaptureActive;
    private volatile boolean frameCaptureStopRequested;
    private volatile long frameCaptureStartNs = Long.MAX_VALUE;
    private volatile long startElapsedMs = android.os.SystemClock.elapsedRealtime();
    private final CpuUsageTracker cpuUsageTracker = new CpuUsageTracker();
    private volatile String cachedForegroundPackage = "";
    private volatile OverlayMetricsStore.DisplayScope foregroundScope = OverlayMetricsStore.displayScope();
    // Only accessed under foregroundLookupLock.
    private OverlayMetricsStore.DisplayScope lastQueryScope;

    private synchronized void syncForegroundScope(OverlayMetricsStore.DisplayScope scope) {
        if (foregroundScope == scope) return;
        ++eagerModeGeneration;
        eagerForeground.reset();
        cachedForegroundPackage = "";
        lastForegroundCheckMs = 0;
        lastRegularForegroundCheckMs = 0;
        lastProfileLookupAttemptMs = 0;
        lastHiddenRecoveryMs = -1;
        if (frameCaptureActive) {
            ++frameCaptureEpoch;
            frameCaptureStartNs = Long.MAX_VALUE;
            frameCaptureRequested = true;
            displayCaptureGap = true;
        }
        setFpsPackage("");
        clearLiveFps();
        synchronized (pendingFrames) { pendingFrames.clear(); }
        foregroundScope = scope;
        notifyAll();
    }
    private volatile long lastForegroundCheckMs = 0;
    private volatile long lastRegularForegroundCheckMs = 0;
    private volatile boolean timingEnabled;
    private final PerformanceTimings timings = new PerformanceTimings();
    private final P9Profile sampleProfile = new P9Profile();

    boolean profilingEnabled() { return timingEnabled; }

    private long perfStart() {
        return timingEnabled ? android.os.SystemClock.elapsedRealtimeNanos() : 0;
    }

    private void perfEnd(String tag, String stage, long start) {
        if (start != 0 && timingEnabled)
            timings.record(tag, stage, android.os.SystemClock.elapsedRealtimeNanos() - start);
    }

    private String timedRead(String tag, String stage, ExperimentalForegroundTransport.Read read)
            throws Exception {
        long start = perfStart();
        try { return read.get(); }
        finally { perfEnd(tag, stage, start); }
    }
    private final java.util.concurrent.locks.ReentrantLock foregroundLookupLock =
            new java.util.concurrent.locks.ReentrantLock();
    private long lastForegroundAttemptMs;
    private String lastForegroundAttemptMode = "";
    private long fullWindowFallbackUntilMs;
    private final EagerForegroundWorker eagerForeground = new EagerForegroundWorker();
    private final HydraForegroundObserver hydraForeground;
    // Only the foreground lookup lane may change ownership. Other readers use
    // the volatile lease solely to decide whether to enter that lane.
    private volatile HydraLease hydraLease;
    private volatile long hydraRetryAt;
    private long hydraLocalQueriesAtHandoff;
    private static final class HydraLease {
        final String mode;
        final Object transport;
        final OverlayMetricsStore.DisplayScope scope;
        final int owner;
        final SharedForegroundObservation observation;
        HydraLease(String mode,Object transport,OverlayMetricsStore.DisplayScope scope,int owner,
                   SharedForegroundObservation observation){
            this.mode=mode;this.transport=transport;this.scope=scope;this.owner=owner;this.observation=observation;
        }
        boolean matches(String mode,Object transport,OverlayMetricsStore.DisplayScope scope,int owner){
            return this.mode.equals(mode)&&this.transport==transport&&this.scope==scope&&this.owner==owner;
        }
    }
    private interface SuspendForeground { boolean run() throws Exception; }
    private volatile int eagerOwnerGeneration;
    private volatile long eagerLastSampleMs;
    private volatile boolean eagerOverlayActive;
    private volatile boolean eagerNeedsForeground;
    private volatile long eagerModeGeneration;
    // A fresh Binder identity for each sampling ownership period. A delayed
    // release can never remove a replacement subscription from either engine.
    private volatile ShizukuEventOwner shizukuEventOwner;
    private final class ShizukuEventOwner {
        final IOnyxUserService service;
        final int generation;
        final IOnyxTaskChangeCallback callback;
        ShizukuEventOwner(IOnyxUserService service, int generation) {
            this.service = service;
            this.generation = generation;
            callback = new IOnyxTaskChangeCallback.Stub() {
                @Override public void onTaskChanged() {
                    if (shizukuEventOwner == ShizukuEventOwner.this
                            && shizukuService == service
                            && OverlayMetricsStore.isCurrentGeneration(generation))
                        requestEagerRefresh("SHIZUKU", null, service);
                }
            };
        }
    }
    private final ExperimentalForegroundTransport rootForegroundTransport =
            new ExperimentalForegroundTransport(message -> logBinderForeground("ROOT", message));
    private final ExperimentalForegroundTransport shizukuForegroundTransport =
            new ExperimentalForegroundTransport(message -> logBinderForeground("SHIZUKU", message));
    private final ExperimentalForegroundTransport rootStructuredForeground =
            new ExperimentalForegroundTransport(message -> logBinderForeground("ROOT", message),
                    ExperimentalForegroundTransport.ROOT_TASK_RECHECK_MS, "structured Binder", "previous lookup");
    private final ExperimentalForegroundTransport shizukuStructuredForeground =
            new ExperimentalForegroundTransport(message -> logBinderForeground("SHIZUKU", message),
                    ExperimentalForegroundTransport.SHIZUKU_TASK_RECHECK_MS, "structured Binder", "previous lookup");
    private long lastProfileLookupAttemptMs;
    private long lastHiddenRecoveryMs = -1;
    private String profileLookupMode = "";
    private String profileForeground = "";
    private boolean profileLookupRequired;
    // Root-only: GPU sysfs discovery (devfreq scan) is throttled while nothing has
    // ever been found, instead of forking a shell per devfreq node every sample.
    private long lastGpuScanMs = 0;
    static final long ACTIVE_FOREGROUND_REFRESH_MS = 1000;
    private static final java.util.regex.Pattern COMPONENT_PATTERN =
            java.util.regex.Pattern.compile(
                    "([A-Za-z0-9_]+(?:\\.[A-Za-z0-9_]+)+)/[A-Za-z0-9_.$]+");
    // Root helper (app_process running ShizukuShellService's reader as uid 0).
    private volatile boolean rootHelperReady = false;
    private volatile RootShell rootHelperShell;
    private final Object rootHelperLifecycle = new Object();
    private long rootHelperEpoch;
    private volatile long rootHelperRetryAtMs = 0;
    private volatile int rootHelperFailures = 0;
    private final java.util.concurrent.atomic.AtomicBoolean rootHelperStarting =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private boolean gpuLoadEverFound = false;
    // Root-only timing, logged as a rolling average (tag OnyxRootPerf).
    private int perfCount = 0;
    private long perfFgMs = 0;
    private long perfMetricsMs = 0;
    private long perfTotalMs = 0;
    // Shizuku-only timing, logged as a rolling average (tag OnyxShizukuPerf).
    private int szPerfCount = 0;
    private long szPerfMetricsMs = 0;
    private long szPerfFgMs = 0;
    private long szPerfTotalMs = 0;
    private String cachedGpuFreqPath = "";
    private String cachedGpuLoadPath = "";
    private String cachedMaliPath = "";
    // Only the serialized sampler mutates these acquisition caches.
    private double cachedCpuTempC = -1, cachedGpuTempC = -1, cachedSocTempC = -1;
    private long thermalAttemptAt = -1, capacityAt = -1, legacyTempAt = -1, ramAt = -1;
    private int cachedSysfsCapacity = -1, observedBatteryLevel = -1;
    private double cachedLegacyTemp = -1, cachedRamPercent = -1, cachedRamGb = -1;
    private String lastBatteryTemperatureSource;
    private final BatteryTemperature.ShellCache rootBatteryShell = new BatteryTemperature.ShellCache();
    // Owned by the same serialized acquisition path as the RAM cache.
    private android.app.ActivityManager ramManager;
    private android.app.ActivityManager.MemoryInfo ramInfo;
    private int slowOwner = -1;
    private boolean slowReadsEnabled;
    private BatteryStateCache.State sampleBatteryState;
    private final ThermalStatusCache.Source thermalStatusSource;
    private final SensorGlitchFilter socTempFilter = new SensorGlitchFilter();
    // Current-now remains a calibrated, independently timed property query.
    private static final long BATTERY_CACHE_MS = 2000;
    // BATTERY_PROPERTY_CURRENT_NOW cache. The converted mA value is cached, not
    // the raw one: BatteryCurrent.toMilliamps() learns the sign from every call,
    // so feeding it the same raw reading repeatedly would cast duplicate votes.
    // The "unsupported" state is cached too, so it stays unavailable.
    private boolean currentCacheValid = false;
    private final BatteryCalibrationBurst batteryCalibrationBurst = new BatteryCalibrationBurst();
    private int cachedApiUnitPreference = BatteryCurrent.AUTO;
    private boolean cachedCurrentIsValid = false;
    private double cachedCurrentMa = -1;
    private boolean cachedCurrentUnplugged = false;
    private long lastCurrentReadMs = 0;
    private int cachedCurrentFlow;
    private long lastCalibrationCounterMs = -1;
    private long cachedCalibrationCounter = Long.MIN_VALUE;
    // Metrics something needs right now (set at the start of every sample()).
    private volatile MetricMask activeMask = MetricMask.ALL;
    private static final String SENTINEL_KEY_SUFFIX = "_zones";
    private final SensorGlitchFilter cpuTempFilter;
    private final SensorGlitchFilter gpuTempFilter;
    private HardwarePathProfile specProfile;
    private final java.util.LinkedHashMap<Integer, String> specVariants =
            new java.util.LinkedHashMap<>(16, 0.75f, true);
    private static final ProfiledMetricsReader.Files NO_FILES = new ProfiledMetricsReader.Files() {
        @Override public String firstLine(String path) { return ""; }
        @Override public String whole(String path) { return ""; }
    };
    private long lastThermalReadMs = 0;
    private static final long THERMAL_CACHE_MS = 5000;
    private boolean maliSearchCompleted = false;
    private final ShizukuGpuDiscovery shizukuGpuDiscovery = new ShizukuGpuDiscovery();
    private static final RootAccessProbeState rootAccess = new RootAccessProbeState();
    private static final java.util.concurrent.atomic.AtomicBoolean rootProbeInProgress =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    private volatile String cachedMonitoringMode = "";
    private long lastModeCheckMs = 0;
    private volatile String lastSamplingMode = "";
    private volatile long lastCoolingReadMs = 0;
    private static final long COOLING_CACHE_MS = 2000;
    private volatile ThermalCoolingReader.Reading lastCoolingReading;

    private double phoneMaxDisplayFps;

    MonitoringEngine(Context context) {
        this.context = context.getApplicationContext();
        this.hydraForeground = new HydraForegroundObserver(this.context,this::requestHydraRefresh);
        this.thermalStatusSource = ThermalStatusReader.source(this.context);
        this.appSettings = this.context.getSharedPreferences("app_settings", Context.MODE_PRIVATE);
        this.hardwareProfiles = HardwarePathProfileManager.get(this.context);
        this.batteryCurrent = BatteryCurrent.shared(this.context);
        this.cpuTempFilter = new SensorGlitchFilter(loadSentinels("cpu"));
        this.gpuTempFilter = new SensorGlitchFilter(loadSentinels("gpu"));
        try {
            android.hardware.display.DisplayManager dm =
                    this.context.getSystemService(android.hardware.display.DisplayManager.class);
            android.view.Display d = dm.getDisplay(android.view.Display.DEFAULT_DISPLAY);
            float max = 0;
            for (android.view.Display.Mode m : d.getSupportedModes()) {
                max = Math.max(max, m.getRefreshRate());
            }
            phoneMaxDisplayFps = max;
            if (max > 0) fpsDetector.setMaxDisplayFps(max);
        } catch (Exception ignored) {
        }
    }

    /**
     * The saved hardware path profile for an access mode, or null to keep the
     * built-in discovery. Cheap: an in-memory lookup, no file access. When a
     * scan or reset changed the profiles, the GPU paths found under the old
     * settings are forgotten so the right source is used from the next sample.
     */
    private HardwarePathProfile profileFor(String mode) {
        if (!"ROOT".equals(mode) && !"SHIZUKU".equals(mode) && !"WADB".equals(mode)) return null;
        int generation = hardwareProfiles.generation();
        if (generation != profileGeneration) {
            boolean wasInitialized = profileGeneration != -1;
            profileGeneration = generation;
            cachedGpuFreqPath = "";
            cachedGpuLoadPath = "";
            cachedMaliPath = "";
            maliSearchCompleted = false;
            gpuFreqRecovery.reset();
            gpuLoadRecovery.reset();
            lastCoolingReading = null;
            lastCoolingReadMs = 0;
            if (wasInitialized) {
                cpuTempFilter.reset();
                gpuTempFilter.reset();
                socTempFilter.reset();
                clearSlowSysfs();
                persistLearnedSentinels();
            }
        }
        HardwarePathProfile active = hardwareProfiles.active(mode);
        if (profileRoute.changed(mode, generation, active)) {
            android.util.Log.i("OnyxMetricRoute", "mode=" + mode
                    + " route=" + (active == null ? "legacy (no usable saved profile)" : "profiled")
                    + " generation=" + generation);
        }
        return active;
    }

    /**
     * The access mode the sampler is using right now (ROOT, SHIZUKU or ANDROID).
     * Uses the last sampled mode, because mode detection answers ANDROID until
     * the background root check has finished, which would mislabel an early scan.
     */
    String currentMonitoringMode() {
        String sampled = cachedMonitoringMode;
        return (sampled == null || sampled.isEmpty()) ? detectMonitoringMode() : sampled;
    }

    synchronized void setShizukuService(IOnyxUserService service) {
        if (shizukuService != service) {
            releaseShizukuEvents(true);
            shizukuGpuDiscovery.reset();
            shizukuServiceEpoch++;
            if ("SHIZUKU".equals(lastSamplingMode)) {
                clearLiveFps();
                synchronized (pendingFrames) { pendingFrames.clear(); }
            }
        }
        this.shizukuService = service;
    }

    private synchronized void clearShizukuServiceIfCurrent(IOnyxUserService service) {
        if (shizukuService == service) setShizukuService(null);
    }

    boolean hasLiveShizukuService() {
        IOnyxUserService svc = shizukuService;
        return svc != null && svc.asBinder().pingBinder();
    }

    // A setup probe must not request root or start a new privileged helper.
    static boolean calibrationRootReady() { return rootAccess.hasRoot(); }

    String getMonitoringMode() {
        return cachedMonitoringMode.isEmpty() ? "ANDROID" : cachedMonitoringMode;
    }

    void resetCpuBaseline() {
        cpuUsageTracker.reset();
    }

    long resetSessionClock() {
        startElapsedMs = android.os.SystemClock.elapsedRealtime();
        lastCoolingReading = null;
        lastCoolingReadMs = 0;
        return startElapsedMs;
    }

    synchronized void beginFrameCapture() {
        displayCaptureGap = false;
        ++frameCaptureEpoch;
        synchronized (wadbRecordingGap) { wadbRecordingGap.reset(); }
        if ("WADB".equals(lastSamplingMode)) {
            synchronized (pendingFrames) { pendingFrames.clear(); }
        }
        frameCaptureStopRequested = false;
        frameCaptureStartNs = System.nanoTime();
        frameCaptureRequested = true;
        frameCaptureActive = true;
    }

    synchronized void endFrameCapture() {
        displayCaptureGap = false;
        ++frameCaptureEpoch;
        if ("WADB".equals(lastSamplingMode)) {
            synchronized (pendingFrames) { pendingFrames.clear(); }
        }
        frameCaptureActive = false;
        frameCaptureRequested = false;
        frameCaptureStopRequested = true;
        frameCaptureStartNs = Long.MAX_VALUE;
    }

    void resetMonitoringModeCheck() {
        rootAccess.reset();
        lastModeCheckMs = 0;
        cachedMonitoringMode = "";
    }

    void onShizukuDisconnected() {
        rootAccess.onShizukuDisconnected(android.os.SystemClock.elapsedRealtime());
        // The next active sample starts the non-blocking probe. Do not start
        // privileged processes from a binder callback or an inactive engine.
    }

    void resetBaselines() {
        resetCpuBaseline();
        fpsDetector.reset();
    }

    // ---- Fast FPS loop (Shizuku and root) ----
    private volatile FpsDetector.Result latestFps = null;
    // Optional service-owned invalidation; never perform rendering on the FPS worker.
    private volatile Runnable liveFpsListener;

    void setLiveFpsListener(Runnable listener) { liveFpsListener = listener; }

    private void notifyLiveFpsChanged(FpsDetector.Result previous, FpsDetector.Result next) {
        Runnable listener = liveFpsListener;
        if (listener == null || previous == next) return;
        if (previous != null && next != null
                && Math.round(previous.fps) == Math.round(next.fps)
                && Math.round(previous.averageFrameTimeMs * 10) == Math.round(next.averageFrameTimeMs * 10)
                && java.util.Objects.equals(previous.source, next.source)) return;
        try { listener.run(); } catch (RuntimeException ignored) { }
    }
    private void clearLiveFps() {
        FpsDetector.Result previous = latestFps;
        latestFps = null;
        latestFpsAtMs = 0;
        notifyLiveFpsChanged(previous, null);
    }
    private volatile long latestFpsAtMs = 0;
    private volatile String fpsPackage = "";
    private volatile long fpsPackageChangedAtMs = -1;
    private volatile long fpsPackageEpoch;
    private volatile boolean fpsRunning = false;
    private volatile long fpsGeneration = 0;
    private volatile long lastEnsureMs = 0;
    private Thread fpsThread;
    private final FpsDemandState fpsDemand = new FpsDemandState();
    private final ScreenSamplingState screenSampling = new ScreenSamplingState();
    // Only the serialized sampling worker advances this baseline marker.
    private ScreenSamplingState.Snapshot screenBaseline = screenSampling.snapshot();
    // Accessed only while holding foregroundLookupLock.
    private ScreenSamplingState.Snapshot foregroundScreen = screenSampling.snapshot();
    private volatile long wakeForegroundUntilMs;
    private volatile long lastWakeForegroundAttemptMs = -1;

    ScreenSamplingState.Snapshot screenSampleToken() { return screenSampling.snapshot(); }
    boolean acceptsScreenSample(ScreenSamplingState.Snapshot token) {
        return screenSampling.accepts(token);
    }

    synchronized void setScreenSuspended(boolean suspended) {
        if (!screenSampling.update(suspended)) return;
        shizukuGpuDiscovery.reset();
        ++eagerModeGeneration;
        eagerForeground.reset();
        eagerNeedsForeground = false;
        eagerLastSampleMs = 0;
        setFpsDemandLocked(false, android.os.SystemClock.elapsedRealtime());
        if (suspended) {
            hydraForeground.setWanted(false);
            BatteryStateCache.release(this);
            ThermalStatusReader.release(this);
            if (android.os.Build.VERSION.SDK_INT >= 30 && wadb != null) wadb.suspend();
            clearLiveFps();
            wakeForegroundUntilMs = 0;
        } else {
            wakeForegroundUntilMs = android.os.SystemClock.elapsedRealtime() + 10_000;
            lastWakeForegroundAttemptMs = -1;
        }
        if (appSettings
                .getBoolean(PerformanceTimings.PREF, false))
            android.util.Log.d("OnyxScreenSampling", lastSamplingMode
                    + (suspended ? " engine suspended" : " engine resumed"));
    }

    boolean isScreenSuspended() { return screenSampling.snapshot().suspended; }

    private void resetAfterScreenIdle(ScreenSamplingState.Snapshot screen) {
        if (screenBaseline == screen) return;
        // Called on the sampling executor, never from the screen receiver.
        resetCpuBaseline();
        fpsDetector.resetAfterIdle();
        synchronized (this) {
            setFpsPackage("");
            cachedForegroundPackage = "";
            lastForegroundCheckMs = 0;
            lastRegularForegroundCheckMs = 0;
            clearLiveFps();
            synchronized (pendingFrames) { pendingFrames.clear(); }
        }
        lastProfileLookupAttemptMs = 0;
        lastHiddenRecoveryMs = -1;
        lastCoolingReading = null;
        lastCoolingReadMs = 0;
        clearSlowSysfs();
        ramAt = -1;
        currentCacheValid = false;
        batteryCurrent.resetUnitEvidence();
        batteryCalibrationBurst.reset();
        lastCalibrationCounterMs = -1;
        screenBaseline = screen;
    }
    // Written/read under the engine monitor. The base excludes overlay metrics,
    // so an auto-hidden overlay cannot suspend a Monitor or recording consumer.
    private MetricMask fpsBaseMask = MetricMask.NONE;
    private int fpsDemandOwner;
    private String fpsDemandMode = "";
    private boolean fpsDemandProfiles;
    private long lastFpsDemandSampleMs;

    private void setFpsDemandLocked(boolean needed, long now) {
        if (!fpsDemand.update(needed, now)) return;
        if (needed && fpsRunning) lastEnsureMs = now;
        if (!needed) {
            clearLiveFps();
            synchronized (pendingFrames) { pendingFrames.clear(); }
        }
        if (timingEnabled) android.util.Log.d("OnyxFpsDemand", lastSamplingMode
                + (needed ? " resume" : " suspend")
                + " workerAlive=" + fpsRunning);
        notifyAll();
    }

    private synchronized void updateFpsDemandForSample(MetricMask base, MetricMask effective,
            boolean profiles, String resolvedPackage, String observedPackage, String mode, int owner,
            ScreenSamplingState.Snapshot screen) {
        if (!screenSampling.accepts(screen)) return;
        if (owner != 0 && !OverlayMetricsStore.isCurrentGeneration(owner)) return;
        long now = android.os.SystemClock.elapsedRealtime();
        fpsBaseMask = base;
        fpsDemandProfiles = profiles;
        fpsDemandMode = mode;
        fpsDemandOwner = owner;
        lastFpsDemandSampleMs = now;
        // A foreground callback may have published a newer package while the
        // sampling worker was resolving the original profile.
        String latest = profiles ? OverlayProfileStore.lastConfirmedPackage() : "";
        MetricMask current = profiles && owner != 0
                && !latest.equals(observedPackage) && !latest.equals(resolvedPackage)
                ? base.or(MetricMask.fromOverlaySettings(OverlayProfileStore.resolve(context, latest)))
                : effective;
        fpsDetector.setLivePacingMode(current.has(MetricMask.FRAME_PACING) ? 2
                : current.has(MetricMask.FRAME_TIME_AVERAGE) ? 1 : 0);
        boolean privileged = "ROOT".equals(mode) || "SHIZUKU".equals(mode) || "WADB".equals(mode);
        setFpsDemandLocked(privileged && current.needsFrameData(), now);
    }

    private synchronized void updateFpsDemandForForeground(String mode, int owner) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (isScreenSuspended() || !fpsDemandProfiles || owner == 0 || owner != fpsDemandOwner
                || !mode.equals(fpsDemandMode) || !mode.equals(lastSamplingMode)
                || !OverlayMetricsStore.isCurrentGeneration(owner)
                || now - lastFpsDemandSampleMs > FpsDemandState.SAMPLE_LEASE_MS) return;
        MetricMask current = fpsBaseMask.or(MetricMask.fromOverlaySettings(
                OverlayProfileStore.resolve(context, OverlayProfileStore.lastConfirmedPackage())));
        fpsDetector.setLivePacingMode(current.has(MetricMask.FRAME_PACING) ? 2
                : current.has(MetricMask.FRAME_TIME_AVERAGE) ? 1 : 0);
        setFpsDemandLocked(current.needsFrameData(), now);
        if (current.needsFrameData()) {
            // Do not start a worker from a foreground callback. A parked
            // worker wakes now; if retired, the next sample starts it.
            if (fpsRunning && !cachedForegroundPackage.isEmpty())
                setFpsPackage(cachedForegroundPackage);
        }
    }

    private synchronized void waitForFpsPoll(long generation, FpsDemandState.Snapshot demand,
            long delay) throws InterruptedException {
        if (isFpsWorkerCurrent(fpsRunning, generation, fpsGeneration)
                && fpsDemand.accepts(demand)) wait(delay);
    }

    // Share the package publisher's monitor so a transition during a probe
    // cannot be lost just before the worker goes to sleep.
    private synchronized void waitForFpsPoll(long generation, FpsDemandState.Snapshot demand,
            long delay, long packageEpoch) throws InterruptedException {
        if (packageEpoch == fpsPackageEpoch) waitForFpsPoll(generation, demand, delay);
    }


    static final class PendingFrameBuffer {
        final SessionData.DoubleList intervals = new SessionData.DoubleList();
        double refreshPeriodMs = -1;
        boolean mixedRefreshPeriods = false;
        int droppedGaps = 0;

        void add(java.util.List<Double> batch, double batchRefreshMs, int batchDroppedGaps) {
            droppedGaps += batchDroppedGaps;
            if (batch == null || batch.isEmpty()) return;

            boolean hadIntervals = !intervals.isEmpty();
            if (batch instanceof SessionData.FixedDoubleList) {
                double[] raw = ((SessionData.FixedDoubleList) batch).rawArray();
                intervals.addAllFrom(raw, raw.length);
            } else if (batch instanceof SessionData.DoubleList) {
                intervals.addAllFrom((SessionData.DoubleList) batch);
            } else {
                intervals.ensureCapacity(intervals.size() + batch.size());
                for (int i = 0, n = batch.size(); i < n; i++) {
                    Double v = batch.get(i);
                    intervals.addDouble(v == null ? Double.NaN : v);
                }
            }
            if (intervals.size() > 20000) {
                intervals.trimLeading(intervals.size() - 20000);
                droppedGaps++;
            }
            boolean hasValidRefresh = Double.isFinite(batchRefreshMs) && batchRefreshMs > 0;
            if (hasValidRefresh) {
                if (!hadIntervals) {
                    refreshPeriodMs = batchRefreshMs;
                } else if (refreshPeriodMs <= 0
                        || Math.abs(refreshPeriodMs - batchRefreshMs) > 0.05) {
                    mixedRefreshPeriods = true;
                }
            } else if (refreshPeriodMs > 0) {
                mixedRefreshPeriods = true;
            }
        }

        void clear() {
            intervals.clear();
            refreshPeriodMs = -1;
            mixedRefreshPeriods = false;
            droppedGaps = 0;
        }
    }

    private final PendingFrameBuffer pendingFrames = new PendingFrameBuffer();

    private synchronized void setFpsPackage(String packageName) {
        String next = packageName == null ? "" : packageName;
        if (!fpsPackage.equals(next)) {
            fpsPackageChangedAtMs = android.os.SystemClock.elapsedRealtime();
            fpsPackage = next;
            fpsPackageEpoch++;
            // Wake the FPS worker on a confirmed package change in every access mode.
            notifyAll();
            clearLiveFps();
            synchronized (pendingFrames) {
                pendingFrames.clear();
            }
        }
    }

    private boolean counterForegroundTransition(String pkg) {
        long changedAt = fpsPackageChangedAtMs;
        long now = android.os.SystemClock.elapsedRealtime();
        return !pkg.equals(fpsPackage)
                || (changedAt >= 0 && now >= changedAt
                    && now - changedAt < ExperimentalCounterTransport.TRANSITION_GRACE_MS);
    }

    static boolean isFpsProbeCurrent(
            String probedPackage, String currentPackage,
            String probedMode, String currentMode) {
        return probedPackage != null && probedPackage.equals(currentPackage)
                && probedMode != null && probedMode.equals(currentMode);
    }


    static boolean isFpsProbeCurrent(String probedPackage, String currentPackage,
            String probedMode, String currentMode, long probedEpoch, long currentEpoch) {
        return probedEpoch == currentEpoch
                && isFpsProbeCurrent(probedPackage, currentPackage, probedMode, currentMode);
    }

    // Shared cadence across Root, Shizuku and WADB. A pending counter needs
    // two real readings; keep the short follow-up outside frame capture.
    static long fpsPollDelayMs(boolean idle, boolean capturing, boolean captureRequested,
                               boolean pendingCounter) {
        if (pendingCounter && !capturing && !captureRequested) return 250L;
        return idle && !capturing ? 900L : 450L;
    }

    private synchronized void ensureFpsLoop() {
        if (isScreenSuspended() || !fpsDemand.snapshot().needed || (fpsDemandOwner != 0
                && !OverlayMetricsStore.isCurrentGeneration(fpsDemandOwner))) return;
        lastEnsureMs = android.os.SystemClock.elapsedRealtime();
        if (fpsRunning && fpsThread != null && fpsThread.isAlive()) return;
        fpsRunning = true;
        final long generation = ++fpsGeneration;
        final long initialPackageEpoch = fpsPackageEpoch;
        fpsThread = new Thread(() -> {
            long reportedPackageEpoch = initialPackageEpoch;
            int consecutiveErrors = 0;
            FpsDetector.Shell rootShellAdapter = rootFpsShell(fpsRootShell, generation);
            FpsDetector.Shell shizukuShellAdapter = null;
            FpsDetector.Shell wadbShellAdapter = null;
            Object wadbAdapterToken = null;
            OverlayMetricsStore.DisplayScope wadbAdapterScope = null;
            long wadbResultLogAt = -1;
            IOnyxUserService adapterService = null;
            long adapterServiceEpoch = -1;
            FpsDemandState.Snapshot previousProbeDemand = null;
            long previousProbePackageEpoch = -1;
            String previousProbePackage = null;
            FpsDemandState.Snapshot parkedDemand = null;
            OverlayMetricsStore.DisplayScope previousScope = null;
            FpsDetector.Shell scopedShell = null, scopedBase = null;
            while (isFpsWorkerCurrent(fpsRunning, generation, fpsGeneration)) {
                FpsDemandState.Snapshot probeDemand = fpsDemand.snapshot();
                int probeOwner = 0;
                long probePackageEpoch = fpsPackageEpoch;
                try {
                    synchronized (MonitoringEngine.this) {
                        if (!isFpsWorkerCurrent(fpsRunning, generation, fpsGeneration)) return;
                        probeDemand = fpsDemand.snapshot();
                        probeOwner = fpsDemandOwner;
                        long now = android.os.SystemClock.elapsedRealtime();
                        long lease = probeDemand.needed ? lastEnsureMs : lastFpsDemandSampleMs;
                        if ((fpsDemandOwner != 0 && !OverlayMetricsStore.isCurrentGeneration(fpsDemandOwner))
                                || FpsDemandState.expired(probeDemand, lease, now)) {
                            fpsRunning = false;
                            clearLiveFps();
                            if (timingEnabled && !probeDemand.needed)
                                android.util.Log.d("OnyxFpsDemand", lastSamplingMode + " idle worker retired");
                            else if (timingEnabled && "SHIZUKU".equals(lastSamplingMode))
                                android.util.Log.d("OnyxFpsDemand", "SHIZUKU worker lease retired ageMs="
                                        + (now - lease) + " owner=" + fpsDemandOwner);
                            return;
                        }
                        if (!probeDemand.needed) {
                            // No SF or foreground I/O in this lane while parked.
                            // The sampling worker and eager task listener still
                            // own foreground detection and hidden recovery.
                            if (parkedDemand != probeDemand) {
                                parkedDemand = probeDemand;
                                if (timingEnabled) android.util.Log.d("OnyxFpsDemand",
                                        lastSamplingMode + " worker parked generation=" + generation);
                            }
                            MonitoringEngine.this.wait(FpsDemandState.parkedWaitMs(probeDemand, lease, now));
                            continue;
                        }
                        if (frameCaptureRequested) {
                            MonitoringEngine.this.wait(50);
                            continue;
                        }
                    }

                    String loopMode = lastSamplingMode;
                    if ("ROOT".equals(loopMode)) {
                        // Foreground lookup (dumpsys window) also runs here, off the
                        // sampling thread, on this loop's own su shell.
                        refreshForegroundRootIfDue(fpsRootShell, generation, loopMode);
                    } else if ("SHIZUKU".equals(loopMode)) {
                        // Same off-thread refresh for Shizuku: the dumpsys round
                        // trip costs ~46 ms and belongs here, not in sample().
                        IOnyxUserService svc = shizukuService;
                        if (svc != null) refreshForegroundShizukuIfDue(svc, generation, loopMode);
                    } else if ("WADB".equals(loopMode) && android.os.Build.VERSION.SDK_INT >= 30) {
                        refreshWadbForeground(ACTIVE_FOREGROUND_REFRESH_MS, generation);
                    }
                    if (!isFpsWorkerCurrent(fpsRunning, generation, fpsGeneration)) return;
                    if (!fpsDemand.accepts(probeDemand)) continue;
                    OverlayMetricsStore.DisplayScope probeScope = foregroundScope;
                    if (probeScope != OverlayMetricsStore.displayScope()) {
                        waitForFpsPoll(generation, probeDemand, 100);
                        continue;
                    }
                    final String pkg;
                    synchronized (MonitoringEngine.this) {
                        pkg = fpsPackage;
                        probePackageEpoch = fpsPackageEpoch;
                    }
                    FpsDetector.Shell loopShell = null;
                    if (!pkg.isEmpty()) {
                        if ("SHIZUKU".equals(loopMode)) {
                            synchronized (MonitoringEngine.this) {
                                IOnyxUserService svc = shizukuService;
                                long epoch = shizukuServiceEpoch;
                                if (svc != adapterService || epoch != adapterServiceEpoch) {
                                    adapterService = svc;
                                    adapterServiceEpoch = epoch;
                                    shizukuShellAdapter = svc == null ? null : shizukuFpsShell(svc, generation);
                                }
                                loopShell = shizukuShellAdapter;
                            }
                        } else if ("ROOT".equals(loopMode)) {
                            loopShell = rootShellAdapter;
                        } else if ("WADB".equals(loopMode) && android.os.Build.VERSION.SDK_INT >= 30
                                && wadb != null && wadb.ready()) {
                            Object token = wadb.readyToken();
                            if (token != null) {
                                if (wadbShellAdapter == null || wadbAdapterToken != token
                                        || wadbAdapterScope != probeScope) {
                                    wadbShellAdapter = wadbFpsShell(generation, token, probeScope);
                                    wadbAdapterToken = token;
                                    wadbAdapterScope = probeScope;
                                }
                                loopShell = wadbShellAdapter;
                            }
                        }
                    }
                    if ("WADB".equals(loopMode) && timingEnabled && loopShell == null) {
                        long now = android.os.SystemClock.elapsedRealtime();
                        if (wadbResultLogAt < 0 || now - wadbResultLogAt >= 3000) {
                            wadbResultLogAt = now;
                            android.util.Log.d("OnyxWadbFps", "no adapter pkg=" + (pkg.isEmpty() ? "(empty)" : pkg)
                                    + " scope=" + probeScope.id + " owner=" + probeOwner);
                        }
                    }
                    boolean fastCounterFollowUp = false;
                    if (loopShell != null) {
                        if (previousScope != probeScope || scopedBase != loopShell) {
                            scopedBase = loopShell;
                            scopedShell = probeScope.id < 0 ? loopShell
                                    : displayFpsShell(loopShell, probeScope.id, loopMode, adapterService);
                            previousScope = probeScope;
                            synchronized (fpsDetector) {
                                fpsDetector.reset();
                                fpsDetector.setMaxDisplayFps(probeScope.id > 0 ? 0 : phoneMaxDisplayFps);
                            }
                        }
                        loopShell = scopedShell;
                        FpsDetector.Result r;
                        SurfaceResolutionSession resolution = OverlayMetricsStore.surfaceSession;
                        String surfaceLayer = "";
                        long captureEpoch;
                        synchronized (fpsDetector) {
                            captureEpoch = frameCaptureEpoch;
                            if (!isFpsWorkerCurrent(fpsRunning, generation, fpsGeneration)) return;
                            if (!fpsDemand.accepts(probeDemand) || frameCaptureRequested) continue;
                            if ((previousProbeDemand != null && previousProbeDemand != probeDemand)
                                    || (pkg.equals(previousProbePackage)
                                        && previousProbePackageEpoch != probePackageEpoch))
                                fpsDetector.resetAfterIdle();
                            previousProbeDemand = probeDemand;
                            previousProbePackage = pkg;
                            previousProbePackageEpoch = probePackageEpoch;
                            long fpsStart = perfStart();
                            boolean profileCapture = frameCaptureActive;
                            FpsProbeStats probeStats = loopShell.probeStats();
                            if (probeStats != null) probeStats.begin(timingEnabled);
                            try {
                                fpsDetector.setPeakTarget(OverlayMetricsStore.graph);
                                r = fpsDetector.detect(loopShell, pkg);
                                if (resolution != null)
                                    surfaceLayer = fpsDetector.surfaceLayer(r);
                            }
                            finally {
                                perfEnd("OnyxFpsPerf", loopMode + "/detect", fpsStart);
                                if (fpsStart != 0)
                                    perfEnd("OnyxFpsPerf", loopMode + "/detect/"
                                            + (profileCapture ? "capture" : "live"), fpsStart);
                                if (probeStats != null) {
                                    String report = probeStats.end();
                                    if (report != null) android.util.Log.d("OnyxFpsProbes",
                                            loopMode + " " + report);
                                }
                            }
                        }
                        fastCounterFollowUp = !frameCaptureActive && !frameCaptureRequested
                                && r.pending && "SF Counter".equals(r.source);
                        long now = android.os.SystemClock.elapsedRealtime();
                        if ("WADB".equals(loopMode) && timingEnabled
                                && (wadbResultLogAt < 0 || now - wadbResultLogAt >= 3000)) {
                            wadbResultLogAt = now;
                            android.util.Log.d("OnyxWadbFps", "result pkg=" + pkg + " source=" + r.source
                                    + " fps=" + r.fps + " valid=" + r.valid() + " pending=" + r.pending
                                    + " intervals=" + r.frameIntervalsMs.size() + " gaps=" + r.droppedGapCount
                                    + " capturing=" + frameCaptureActive);
                        }
                        synchronized (MonitoringEngine.this) {
                            if (isFpsWorkerCurrent(fpsRunning, generation, fpsGeneration)
                                    && fpsDemand.accepts(probeDemand)
                                    && probeScope == OverlayMetricsStore.displayScope()
                                    && probeOwner == fpsDemandOwner
                                    && (probeOwner == 0
                                        || OverlayMetricsStore.isCurrentGeneration(probeOwner))
                                    && isFpsProbeCurrent(
                                    pkg, fpsPackage, loopMode, lastSamplingMode,
                                    probePackageEpoch, fpsPackageEpoch)
                                    && (!"SHIZUKU".equals(loopMode)
                                        || acceptsShizukuProbe(adapterService, shizukuService,
                                                adapterServiceEpoch, shizukuServiceEpoch))
                                    && (!"WADB".equals(loopMode)
                                        || (android.os.Build.VERSION.SDK_INT >= 30 && wadb != null
                                            && wadbAdapterToken != null && wadbAdapterToken == wadb.readyToken()
                                            && loopShell.probeCurrent()))) {
                                if (r.valid()) {
                                    if ((!r.frameIntervalsMs.isEmpty() || r.droppedGapCount > 0)
                                            && acceptsWadbCapture(frameCaptureActive, frameCaptureRequested,
                                                captureEpoch, frameCaptureEpoch)) {
                                        synchronized (pendingFrames) {
                                            pendingFrames.add(
                                                    r.frameIntervalsMs,
                                                    r.frameRefreshPeriodMs,
                                                    r.droppedGapCount);
                                        }
                                    }
                                    FpsDetector.Result previous = latestFps;
                                    if (resolution != null) resolution.rememberLayer(r, surfaceLayer);
                                    latestFps = r;
                                    latestFpsAtMs = now;
                                    OverlayMetricsStore.publishPeak(probeOwner, probeScope, pkg, r);
                                    notifyLiveFpsChanged(previous, r);
                                    // Only the first accepted result of a new package epoch is
                                    // a transition timing. Do not re-log old ages on reacquisition
                                    // or when a worker starts for an already-known package.
                                    if (reportedPackageEpoch != probePackageEpoch) {
                                        reportedPackageEpoch = probePackageEpoch;
                                        if (timingEnabled && fpsPackageChangedAtMs >= 0) {
                                            android.util.Log.d("OnyxFpsResponse", loopMode + " pkg=" + pkg
                                                    + " firstValidMs=" + Math.max(0L, now - fpsPackageChangedAtMs)
                                                    + " source=" + r.source + " fps=" + r.fps);
                                        }
                                    }
                                } else if (isEstimate(latestFps)
                                        || now - latestFpsAtMs > 1500) {
                                    clearLiveFps();
                                }
                            }
                        }
                    }
                    consecutiveErrors = 0;
                    // Slow down only idle live monitoring, not frame capture.
                    FpsDetector.Result last = latestFps;
                    long sleepMs = fpsPollDelayMs(last != null && last.fps == 0,
                            frameCaptureActive, frameCaptureRequested, fastCounterFollowUp);
                    int interval = fpsInterval;
                    if (interval > 0 && !fastCounterFollowUp && (last == null || last.fps != 0)) {
                        // A rolling timestamp buffer can wrap at high refresh rates.
                        sleepMs = frameCaptureActive || frameCaptureRequested || OverlayMetricsStore.graph != null
                                ? Math.min(interval, 500) : interval;
                    }
                    // No old-package sleep after a foreground transition, including A -> B -> A.
                    waitForFpsPoll(generation, probeDemand, sleepMs, probePackageEpoch);
                } catch (InterruptedException e) {
                    return;
                } catch (Exception ignored) {
                    consecutiveErrors++;
                    long backoffMs = Math.min(3000L, 300L * consecutiveErrors);
                    try {
                        waitForFpsPoll(generation, probeDemand, backoffMs, probePackageEpoch);
                    } catch (InterruptedException ie) {
                        return;
                    }
                }
            }
        }, "OnyxFpsLoop");
        fpsThread.setDaemon(true);
        fpsThread.start();
    }

    static boolean acceptsShizukuProbe(Object probed, Object current, long started, long epoch) {
        return probed != null && probed == current && started == epoch;
    }

    static boolean acceptsWadbCapture(boolean active, boolean requested, long started, long current) {
        return active && !requested && started == current;
    }

    static boolean isFpsWorkerCurrent(boolean running, long worker, long current) {
        return running && worker == current;
    }

    synchronized void stopFpsLoop() {
        eagerOwnerGeneration = 0;
        eagerForeground.reset();
        fpsRunning = false;
        ++fpsGeneration;
        fpsDemandOwner = 0;
        fpsDemandProfiles = false;
        fpsDemand.update(false, android.os.SystemClock.elapsedRealtime());
        notifyAll();
        clearLiveFps();
        if (fpsThread != null) fpsThread.interrupt();
    }

    private static boolean isEstimate(FpsDetector.Result result) {
        return result != null && result.estimated();
    }

    FpsDetector.Result getLatestFps() {
        FpsDetector.Result r = latestFps;
        if ("WADB".equals(lastSamplingMode) && android.os.Build.VERSION.SDK_INT >= 30
                && (wadb == null || !wadb.ready())) return null;
        if (foregroundScope == OverlayMetricsStore.displayScope() && r != null && r.valid()
                && android.os.SystemClock.elapsedRealtime() - latestFpsAtMs < Math.max(1500, fpsInterval + 500)) {
            return r;
        }
        return null;
    }
    private void drainFramesInto(Sample sample, FpsDetector.Result latest) {
        boolean hadIntervals;
        double batchRefreshMs;
        boolean mixed;
        int gaps;
        synchronized (pendingFrames) {
            hadIntervals = !pendingFrames.intervals.isEmpty();
            // The sample owns its list; copy directly while the producer is locked.
            if (hadIntervals) sample.frameIntervalsMs.addAllFrom(pendingFrames.intervals);
            batchRefreshMs = pendingFrames.refreshPeriodMs;
            mixed = pendingFrames.mixedRefreshPeriods;
            gaps = pendingFrames.droppedGaps;
            pendingFrames.clear();
        }
        sample.droppedFrameGaps = gaps;
        if (hadIntervals) {
            // Use the refresh period captured with these intervals, not a later
            // fallback tick. Mark unavailable (-1) if VRR switched mid-sample.
            sample.frameRefreshPeriodMs = mixed ? -1 : batchRefreshMs;
        } else {
            sample.frameRefreshPeriodMs = (latest != null && latest.valid())
                    ? latest.frameRefreshPeriodMs : -1;
        }
    }

    /** Only the engine's single sampling worker applies detector capture transitions. */
    void applyFrameCaptureForSample(boolean recording) {
        boolean doStopCapture = false;
        boolean doStartCapture = false;
        long captureStartNs = Long.MAX_VALUE;
        long captureStartEpoch = 0;
        synchronized (this) {
            if (frameCaptureStopRequested) {
                doStopCapture = true;
                frameCaptureStopRequested = false;
            }
            if (recording && frameCaptureRequested) {
                doStartCapture = true;
                captureStartNs = frameCaptureStartNs;
                captureStartEpoch = frameCaptureEpoch;
            } else if (!recording && !frameCaptureRequested && frameCaptureActive) {
                doStopCapture = true;
                frameCaptureActive = false;
            }
        }
        if (doStopCapture) {
            fpsDetector.endFrameCapture();
        }
        if (doStartCapture) {
            fpsDetector.beginFrameCapture(captureStartNs);
            boolean stopSuperseded = false;
            synchronized (this) {
                if (frameCaptureEpoch == captureStartEpoch) {
                    frameCaptureRequested = false;
                } else if (!frameCaptureActive && frameCaptureStopRequested) {
                    // Only stop if an endFrameCapture superseded us, never a newer recording.
                    frameCaptureStopRequested = false;
                    stopSuperseded = true;
                }
                notifyAll();
            }
            if (stopSuperseded) {
                fpsDetector.endFrameCapture();
            }
        }
    }

    /** Reads everything (capability checks, tests). */
    Sample sample(boolean recording) {
        return sample(recording, MetricMask.ALL);
    }

    /**
     * Reads only the metrics in {@code mask}. Anything outside it is not read
     * (no sysfs access, Binder call, dumpsys or FPS polling) and comes back as -1.
     */
    Sample sample(boolean recording, MetricMask mask) {
        return sample(recording, mask, false);
    }

    /** Resolve the active profile before reading metrics, using the same foreground cache. */
    Sample sample(boolean recording, MetricMask mask, boolean overlayActive) {
        return sample(recording, mask, overlayActive, 0);
    }

    private final OverlayPolling polling = new OverlayPolling();
    private Sample baseReading;
    private int overrideBits, heldBits;
    private volatile int fpsInterval;

    int nextSampleDelay() { return polling.delayMs; }

    Sample sampleLive(boolean recording, MetricMask base, boolean overlay, int owner, int baseMs, long start) {
        int selected = overlay && appSettings.getBoolean(OverlayPolling.ENABLED, false)
                ? appSettings.getInt(OverlayPolling.METRICS, 0) & OverlayPolling.ALLOWED : 0;
        int period = selected == 0 ? 500 : OverlayPolling.interval(appSettings.getInt(OverlayPolling.INTERVAL, 500));
        String target = OverlayProfileStore.lastConfirmedPackage();
        int demand = selected == 0 ? 0 : MetricMask.fromOverlaySettings(
                OverlayProfileStore.resolve(context, target)).bits;
        fpsInterval = (selected & MetricMask.FPS) != 0 && (demand & (MetricMask.FPS
                | MetricMask.FRAME_TIME_AVERAGE)) != 0 ? period : 0;
        ScreenSamplingState.Snapshot screen = screenSampling.snapshot();
        boolean full = polling.plan(start, baseMs, owner, target, OverlayMetricsStore.displayScope(),
                screen, recording, selected, period, demand);
        overrideBits = selected & demand & OverlayPolling.HARDWARE;
        if (baseReading == null || !baseReading.accessMode.equals(lastSamplingMode)
                || "WADB".equals(lastSamplingMode)
                && (android.os.Build.VERSION.SDK_INT < 30 || wadb == null || wadb.readyToken() != lastWadbSampleToken)) {
            full = true;
            baseReading = null;
        }
        if (!full && baseReading != null && overrideBits != 0)
            return polling.customDue ? sampleIntermediate(owner, screen) : null;
        heldBits = polling.customDue || baseReading == null ? 0 : overrideBits & ~base.bits;
        try {
            Sample value = sample(recording, base, overlay, owner);
            baseReading = overrideBits != 0 && value != null && value.accessMode.equals(lastSamplingMode)
                    ? value : null;
            if (overrideBits != 0 && baseReading == null) {
                polling.reset();
                polling.delayMs = baseMs;
            }
            return value;
        } finally {
            heldBits = 0;
        }
    }

    private Sample sampleIntermediate(int owner, ScreenSamplingState.Snapshot screen) {
        if (screen.suspended || !OverlayMetricsStore.isCurrentGeneration(owner)) return null;
        MetricMask original = activeMask;
        try {
            activeMask = new MetricMask(overrideBits & original.bits);
            Sample fresh;
            if (!activeMask.needsSysfsMetrics()) fresh = new Sample();
            else if ("ROOT".equals(lastSamplingMode)) {
                fresh = rootHelperReady ? readRootHelperSample(false) : null;
                if (fresh == null) {
                    HardwarePathProfile profile = profileFor("ROOT");
                    fresh = profile == null ? readSample(false) : readRootProfiledShell(false, profile);
                }
            } else if ("SHIZUKU".equals(lastSamplingMode)) fresh = readShizukuSample(false, owner, screen);
            else if ("WADB".equals(lastSamplingMode) && android.os.Build.VERSION.SDK_INT >= 30)
                fresh = readWadbSample(false, owner, screen);
            else fresh = readAndroidSample(false);
            if (fresh == null || !screenSampling.accepts(screen)
                    || !OverlayMetricsStore.isCurrentGeneration(owner)
                    || baseReading.displayScope != OverlayMetricsStore.displayScope()) return null;
            if (activeMask.has(MetricMask.RAM)) readRamUsage(fresh);
            Sample out = new Sample();
            SessionDataPreferences.copyForSession(baseReading, MetricMask.ALL, out, false);
            out.currentValid = baseReading.currentValid;
            out.batteryStatus = baseReading.batteryStatus;
            out.batteryUnplugged = baseReading.batteryUnplugged;
            out.cpuCoolingState = baseReading.cpuCoolingState;
            out.gpuCoolingState = baseReading.gpuCoolingState;
            out.cpuCoolingMaxState = baseReading.cpuCoolingMaxState;
            out.gpuCoolingMaxState = baseReading.gpuCoolingMaxState;
            out.ramUsedGb = baseReading.ramUsedGb;
            out.estimatedFps = baseReading.estimatedFps;
            if (original.needsFrameData()) applyLiveFps(out, getLatestFps());
            out.displayScope = baseReading.displayScope;
            out.overlayUpdateOnly = true;
            OverlayPolling.copyMetrics(fresh, out, activeMask.bits);
            return out;
        } finally {
            activeMask = original;
        }
    }

    Sample sample(boolean recording, MetricMask mask, boolean overlayActive, int ownerGeneration) {
        idleTaskSignal = null;
        ScreenSamplingState.Snapshot screen = screenSampling.snapshot();
        if (screen.suspended) return null;
        resetAfterScreenIdle(screen);
        if (!screenSampling.accepts(screen)) return null;
        boolean diagnostic = appSettings
                .getBoolean(PerformanceTimings.PREF, false);
        if (timingEnabled != diagnostic) {
            timings.clear();
            sampleProfile.clear();
            timingEnabled = diagnostic;
        }
        P9Profile.Stamp profileStart = P9Profile.mark(diagnostic);
        final OverlayMetricsStore.DisplayScope sampleScope = OverlayMetricsStore.displayScope();
        syncForegroundScope(sampleScope);
        if (mask == null) mask = MetricMask.ALL;
        String mode;
        // Explicit opt-in for WADB monitoring, including recording.
        // Default Root/Shizuku priority is unchanged when this option is off.
        Object wadbSampleToken = null;
        final boolean wadbSelected = android.os.Build.VERSION.SDK_INT >= 30
                && WirelessAdbBackend.selectedForDisplay(context);
        final DeviceCapabilityCheck.LiveCheck capabilityCheck = wadbSelected && ownerGeneration != 0
                ? DeviceCapabilityCheck.activeLive(android.os.SystemClock.elapsedRealtime()) : null;
        if (capabilityCheck != null) mask = MetricMask.ALL;
        if (android.os.Build.VERSION.SDK_INT >= 30 && wadbSelected) {
            if (wadb == null) wadb = new WirelessAdbBackend(context);
            wadb.setProfiling(diagnostic);
            if (wadb.ensure(ownerGeneration)) wadbSampleToken = wadb.readyToken();
            mode = wadbSampleToken != null ? "WADB" : "ANDROID";
            cachedMonitoringMode = mode;
            closeRootShell();
        } else {
            if (android.os.Build.VERSION.SDK_INT >= 30 && wadb != null) wadb.stop();
            mode = detectMonitoringMode();
        }
        // CPU and FPS baselines must not cross mode or helper identity changes.
        boolean wadbChanged = lastWadbSampleToken != wadbSampleToken;
        lastWadbSampleToken = wadbSampleToken;
        if (!mode.equals(lastSamplingMode) || wadbChanged) {
            batteryCalibrationBurst.reset();
            // BatteryManager identity is independent of privileged transport.
            shizukuGpuDiscovery.reset();
            gpuFreqRecovery.reset();
            gpuLoadRecovery.reset();
            batteryCurrent.resetSysfsUnits();
            if ("WADB".equals(mode) || "WADB".equals(lastSamplingMode)) {
                cachedGpuFreqPath = cachedGpuLoadPath = cachedMaliPath = "";
                maliSearchCompleted = false;
                lastGpuScanMs = 0;
                cpuTempFilter.reset();
                gpuTempFilter.reset();
            }
            stopFpsLoop();
            resetBaselines();
            clearSlowSysfs();
            socTempFilter.reset();
            // Publish the new mode before clearing so an in-flight old-mode
            // probe cannot repopulate the cache after invalidation.
            if (timingEnabled && directBinderFpsEnabled()) {
                android.util.Log.i("OnyxBinderFPS", "engine="
                        + Integer.toHexString(System.identityHashCode(this))
                        + " mode " + lastSamplingMode + " -> " + mode);
            }
            synchronized (this) {
                eagerModeGeneration++;
                eagerForeground.reset();
                String previousMode = lastSamplingMode;
                lastSamplingMode = mode;
                if ("SHIZUKU".equals(previousMode)) releaseShizukuEvents(false);
                cachedForegroundPackage = "";
                lastForegroundCheckMs = 0;
                lastRegularForegroundCheckMs = 0;
            }
            lastForegroundCheckMs = 0;
            clearLiveFps();
            lastCoolingReading = null;
            lastCoolingReadMs = 0;
            synchronized (pendingFrames) {
                pendingFrames.clear();
            }
        }

        if (!screenSampling.accepts(screen)) return null;
        MetricMask baseMask = mask;
        SurfaceResolutionSession surface = overlayActive && ownerGeneration != 0
                ? OverlayMetricsStore.surfaceSession : null;
        profileLookupRequired = overlayActive && OverlayProfileStore.hasProfiles(context);
        boolean lookup = profileLookupRequired || surface != null;
        eagerOwnerGeneration = ownerGeneration;
        eagerLastSampleMs = android.os.SystemClock.elapsedRealtime();
        eagerOverlayActive = overlayActive;
        eagerNeedsForeground = lookup || recording || mask.needsFrameData();
        // Start the existing asynchronous helper before a potentially slow
        // initial profile lookup, rather than serializing startup behind it.
        if ("ROOT".equals(mode) && !rootHelperReady) maybeStartRootHelper(ownerGeneration);
        // RES alone needs focus tracking, but never starts the FPS worker.
        profileForeground = profileLookupRequired || (surface != null && !(fpsRunning && fpsDemand.snapshot().needed))
                ? foregroundForOverlayProfiles(mode) : "";
        String observedPackage = profileLookupRequired
                ? OverlayProfileStore.lastConfirmedPackage() : "";
        String resolvedPackage = observedPackage;
        if (profileLookupRequired && OverlayProfileStore.validPackage(profileForeground)
                && !"com.android.systemui".equals(profileForeground))
            resolvedPackage = profileForeground;
        if (overlayActive) {
            OverlayProfileStore.Config config = profileLookupRequired
                    ? OverlayProfileStore.resolve(context, resolvedPackage)
                    : OverlayProfileStore.global(context);
            mask = mask.or(MetricMask.fromOverlaySettings(config));
        }
        // Initial calibration uses existing active sampling ownership. Never
        // publish hidden calibration-only readings into an overlay or session.
        final MetricMask outputMask = mask;
        final boolean calibrationProbe = ownerGeneration != 0
                && batteryCalibrationBurst.due(android.os.SystemClock.elapsedRealtime(),
                        !batteryCurrent.apiUnitConfirmed()
                        || (!"ANDROID".equals(mode) && !batteryCurrent.sysfsUnitConfirmed()));
        if (calibrationProbe && !mask.needsBatteryCurrent())
            mask = mask.or(new MetricMask(MetricMask.BATTERY_CURRENT));
        if (!mask.needsCoolingSysfs() || !activeMask.needsCoolingSysfs()) {
            lastCoolingReading = null;
            lastCoolingReadMs = 0;
        }
        boolean throttle = !recording && ownerGeneration != 0 && capabilityCheck == null;
        if (slowOwner != ownerGeneration || slowReadsEnabled != throttle) {
            slowOwner = ownerGeneration;
            slowReadsEnabled = throttle;
            clearSlowSysfs();
            ramAt = -1;
        }
        int changedBits = mask.bits ^ activeMask.bits;
        if ((changedBits & SamplingCadence.TEMPERATURE_BITS) != 0) clearThermalCache();
        if ((changedBits & SamplingCadence.CAPACITY_BITS) != 0) capacityAt = -1;
        if ((changedBits & MetricMask.BATTERY_TEMP) != 0) {
            legacyTempAt = -1;
            cachedLegacyTemp = -1;
            lastBatteryTemperatureSource = null;
        }
        if ((changedBits & MetricMask.RAM) != 0) ramAt = -1;
        if (capabilityCheck != null || baseReading == null || !mode.equals(baseReading.accessMode) || wadbChanged
                || !resolvedPackage.equals(OverlayProfileStore.lastConfirmedPackage())) heldBits = 0;
        activeMask = heldBits == 0 ? mask : new MetricMask(mask.bits & ~heldBits);
        if (recording || mask.needsBatterySysfs() || mask.has(MetricMask.BATTERY_TEMP)) {
            sampleBatteryState = BatteryStateCache.read(context, this, ownerGeneration,
                    recording && (mask.needsBatteryCurrent() || mask.needsBatteryVoltage()),
                    mask.needsBatteryCurrent() || mask.needsBatteryVoltage(),
                    android.os.SystemClock.elapsedRealtime());
            int observed = sampleBatteryState == null ? -1 : sampleBatteryState.level;
            if (observed != observedBatteryLevel) capacityAt = -1;
            observedBatteryLevel = observed;
        } else {
            sampleBatteryState = null;
            if (ownerGeneration != 0) BatteryStateCache.release(this);
        }
        if (ownerGeneration != 0 && !mask.has(MetricMask.THERMAL))
            ThermalStatusReader.release(this);
        updateFpsDemandForSample(baseMask, mask, profileLookupRequired,
                resolvedPackage, observedPackage, mode, ownerGeneration, screen);
        eagerNeedsForeground = lookup || recording || mask.needsFrameData();
        hydraForeground.setWanted(ownerGeneration!=0 && OverlayMetricsStore.isCurrentGeneration(ownerGeneration)
                && eagerNeedsForeground && sampleScope.id<=0 && !"ANDROID".equals(mode));
        applyFrameCaptureForSample(recording);

        if (!screenSampling.accepts(screen)) {
            BatteryStateCache.release(this);
            ThermalStatusReader.release(this);
            return null;
        }
        Sample sample;
        P9Profile.Stamp profilePrepared = P9Profile.mark(diagnostic);

        if ("ROOT".equals(mode)) {
            sample = null;
            if (rootHelperReady) {
                sample = readRootHelperSample(recording);
            }
            // Helper not up yet (or it failed): the shell-script reader still works.
            if (sample == null) {
                HardwarePathProfile rootProfile = profileFor("ROOT");
                if (rootProfile != null) sample = readRootProfiledShell(recording, rootProfile);
                if (sample == null) sample = readSample(recording);
            }
        } else if ("SHIZUKU".equals(mode)) {
            sample = readShizukuSample(recording, ownerGeneration, screen);
        } else if ("WADB".equals(mode) && android.os.Build.VERSION.SDK_INT >= 30) {
            sample = readWadbSample(recording, ownerGeneration, screen);
        } else {
            sample = readAndroidSample(recording);
        }

        // A failure during a WADB read must not publish a row labelled as
        // privileged or reuse partially collected sysfs/frame data.
        if ("WADB".equals(mode) && (android.os.Build.VERSION.SDK_INT < 30
                || wadb == null || wadb.readyToken() != wadbSampleToken)) {
            cachedMonitoringMode = "ANDROID";
            mode = "ANDROID";
            sample = readAndroidSample(recording);
        }

        // Legacy root can use sysfs exclusively. Ensure the independent API
        // learner also gets a sample, reusing the normal current cache.
        if (calibrationProbe && !batteryCurrent.apiUnitConfirmed()
                && screenSampling.accepts(screen)
                && OverlayMetricsStore.isCurrentGeneration(ownerGeneration))
            readAndroidSample(false);

        P9Profile.Stamp profileRead = P9Profile.mark(diagnostic);
        if (sample != null && screenSampling.accepts(screen)
                && sampleScope == OverlayMetricsStore.displayScope()
                && (ownerGeneration == 0 || OverlayMetricsStore.isCurrentGeneration(ownerGeneration))) {
            boolean gap;
            synchronized (wadbRecordingGap) {
                gap = wadbRecordingGap.observe(recording, wadbSelected,
                        "WADB".equals(mode) && android.os.Build.VERSION.SDK_INT >= 30
                                ? WirelessAdbBackend.physicalTransport(wadbSampleToken) : null);
            }
            if (gap && mask.has(MetricMask.FRAME_PACING)) {
                sample.droppedFrameGaps++;
                if (timingEnabled) android.util.Log.i("OnyxWadb", "Recording transport discontinuity marked");
            }
        }

        if (sample != null) {
            boolean thermalLeaseValid = screenSampling.accepts(screen)
                    && sampleScope == OverlayMetricsStore.displayScope();
            sample.thermalStatus = mask.has(MetricMask.THERMAL)
                    ? ThermalStatusReader.read(thermalStatusSource, this,
                        thermalLeaseValid ? ownerGeneration : 0, android.os.SystemClock.elapsedRealtime())
                    : ThermalStatusReader.UNAVAILABLE;
            sample.ramUsagePercent = -1;
            sample.ramUsedGb = -1;
            if (activeMask.has(MetricMask.RAM)) readRamUsage(sample);
            if (heldBits != 0 && baseReading != null && mode.equals(baseReading.accessMode))
                OverlayPolling.copyMetrics(baseReading, sample, heldBits & outputMask.bits);
            if (mask.has(MetricMask.SOC_TEMP) && sample.socTemperatureC <= 0) {
                sample.socTemperatureC = Math.max(sample.cpuTemperatureC, sample.gpuTemperatureC);
                sample.socTemperatureEstimated = sample.socTemperatureC > 0;
            }
            applyMask(sample, outputMask);
        }

        if (sample != null) {
            sample.displayScope = sampleScope;
            if (sample.accessMode.isEmpty()) sample.accessMode = mode;
        }
        boolean validScope = screenSampling.accepts(screen) && sampleScope == OverlayMetricsStore.displayScope();
        if (capabilityCheck != null && validScope && OverlayMetricsStore.isCurrentGeneration(ownerGeneration)
                && capabilityCheck == DeviceCapabilityCheck.activeLive(android.os.SystemClock.elapsedRealtime())
                && android.os.Build.VERSION.SDK_INT >= 30
                && wadb != null && wadbSampleToken != null && wadb.readyToken() == wadbSampleToken)
            capabilityCheck.accept(sample, mode);
        if (screenSampling.snapshot().suspended) {
            BatteryStateCache.release(this);
            ThermalStatusReader.release(this);
        }
        if (profileStart != null && timingEnabled && validScope && sample != null) {
            P9Profile.Stamp profileEnd = P9Profile.mark(true);
            String stage = mode + (recording ? "/record/" : "/live/");
            sampleProfile.record(stage + "prepare", profileStart, profilePrepared);
            sampleProfile.record(stage + "read", profilePrepared, profileRead);
            sampleProfile.record(stage + "finish", profileRead, profileEnd);
            sampleProfile.record(stage + "sample", profileStart, profileEnd);
        }
        if (validScope && recording && sample != null && outputMask.has(MetricMask.FRAME_PACING)) {
            synchronized (this) {
                if (sampleScope == OverlayMetricsStore.displayScope() && displayCaptureGap
                        && frameCaptureActive && (ownerGeneration == 0
                        || OverlayMetricsStore.isCurrentGeneration(ownerGeneration))) {
                    sample.droppedFrameGaps++;
                    displayCaptureGap = false;
                }
            }
        }
        if (surface != null && validScope && surface == OverlayMetricsStore.surfaceSession
                && OverlayMetricsStore.isCurrentGeneration(ownerGeneration)) {
            observeSurface(surface, sampleScope, ownerGeneration, mode);
        }
        return validScope ? sample : null;
    }

    private void observeSurface(SurfaceResolutionSession session, OverlayMetricsStore.DisplayScope scope,
                                int owner, String mode) {
        ForegroundProfileState.Snapshot fg = OverlayProfileStore.foregroundSnapshot();
        // Hydra can renew the observation without republishing an unchanged profile.
        long age = android.os.SystemClock.elapsedRealtime() - lastForegroundCheckMs;
        String pkg = fg.timestamp > 0 && age >= 0 && age <= 3000
                && fg.pkg.equals(cachedForegroundPackage) && ForegroundLookupPolicy.realApp(fg.pkg)
                && !fg.pkg.equals(context.getPackageName())
                && session.display == Math.max(0, scope.id) ? fg.pkg : "";
        Object token = localForegroundTransport(mode);
        int layer = pkg.equals(fpsPackage) ? session.layerFor(getLatestFps()) : -1;
        session.observe(pkg, fg.changedAt, owner, mode, token, layer, command -> {
            java.util.function.BooleanSupplier current = () -> {
                ForegroundProfileState.Snapshot live = OverlayProfileStore.foregroundSnapshot();
                return session == OverlayMetricsStore.surfaceSession && !isScreenSuspended()
                        && scope == OverlayMetricsStore.displayScope() && OverlayMetricsStore.isCurrentGeneration(owner)
                        && mode.equals(lastSamplingMode) && token == localForegroundTransport(mode)
                        && live.timestamp > 0 && fg.changedAt == live.changedAt && pkg.equals(live.pkg);
            };
            if (!current.getAsBoolean()) return null;
            String result;
            if ("ROOT".equals(mode)) result = ((RootShell) token).exec(command);
            else if ("SHIZUKU".equals(mode)) result = ((IOnyxUserService) token).getSurfaceResolution(command);
            else if ("WADB".equals(mode) && android.os.Build.VERSION.SDK_INT >= 30 && wadb != null)
                result = wadb.read(token, current, channel -> channel.surfaceResolution(command));
            else return null;
            return current.getAsBoolean() && result != null ? result.trim() : null;
        });
    }

    /**
     * Profiles must keep detecting app changes even when FPS is disabled or the
     * overlay is hidden. Reuse a fresh FPS-loop result; otherwise refresh on the
     * sampling worker at most once per active foreground interval. Resolution-only overlays also use this path.
     */
    private String foregroundForOverlayProfiles(String mode) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (!mode.equals(profileLookupMode)) {
            profileLookupMode = mode;
            lastProfileLookupAttemptMs = 0;
            lastHiddenRecoveryMs = -1;
        }
        if ("WADB".equals(mode) && android.os.Build.VERSION.SDK_INT >= 30) {
            refreshWadbForeground(ACTIVE_FOREGROUND_REFRESH_MS, -1);
            String shared=activeHydraPackage();if(!shared.isEmpty())return shared;
            return android.os.SystemClock.elapsedRealtime() - lastForegroundCheckMs <= 5000
                    && ForegroundLookupPolicy.realApp(cachedForegroundPackage)
                    ? cachedForegroundPackage : "";
        }
        if (!"ROOT".equals(mode) && !"SHIZUKU".equals(mode)) return "";
        // The metrics acquisition still pings the service and handles RemoteException.
        // Avoid an extra synchronous Binder transaction solely for profile lookup.
        if ("SHIZUKU".equals(mode)) {
            IOnyxUserService service = shizukuService;
            if (service == null || !service.asBinder().isBinderAlive()) return "";
        }
        // Independently verify hidden profiles even if a missed event makes
        // the privileged task cache appear fresh.
        boolean hidden = OverlayProfileStore.resolveForeground(context,
                OverlayProfileStore.currentPackage()).hidden;
        if (ForegroundLookupPolicy.hiddenRecoveryDue(hidden, lastHiddenRecoveryMs, now)) {
            refreshForeground(mode, mainRootShell, shizukuService, ACTIVE_FOREGROUND_REFRESH_MS, -1,
                    false, 0, 0, true);
        } else if (foregroundDue(now, ACTIVE_FOREGROUND_REFRESH_MS)
                && (lastProfileLookupAttemptMs == 0
                    || now - lastProfileLookupAttemptMs >= ACTIVE_FOREGROUND_REFRESH_MS)) {
            lastProfileLookupAttemptMs = now;
            refreshForeground(mode, mainRootShell, shizukuService, ACTIVE_FOREGROUND_REFRESH_MS, -1);
        }
        String shared=activeHydraPackage();if(!shared.isEmpty())return shared;
        return android.os.SystemClock.elapsedRealtime() - lastForegroundCheckMs <= 5000
                && OverlayProfileStore.validPackage(cachedForegroundPackage)
                ? cachedForegroundPackage : "";
    }

    /** True when the foreground package is needed (FPS source or the CSV app column). */
    private boolean needsApp(boolean recording) {
        return recording || activeMask.needsFrameData();
    }

    /**
     * Safety net: whatever a cache or a legacy discovery reader returned for a
     * metric nobody asked for is reported as unavailable, never as a stale value.
     */
    static void applyMask(Sample s, MetricMask m) {
        if (!m.has(MetricMask.FPS)) {
            s.fps = -1;
            s.estimatedFps = -1;
            s.fpsSource = "none";
        }
        if (!m.has(MetricMask.FRAME_PACING | MetricMask.FRAME_TIME_AVERAGE))
            s.averageFrameTimeMs = -1;
        if (!m.has(MetricMask.FRAME_PACING)) {
            s.frameTimeStdDevMs = -1;
            s.stutterCount = -1;
            s.frameRefreshPeriodMs = -1;
            s.frameIntervalsMs.clear();
            s.droppedFrameGaps = 0;
        }
        if (!m.needsBatteryCurrent()) { s.currentMa = -1; s.currentValid = false; }
        if (!m.needsBatteryVoltage()) s.voltage = -1;
        if (!m.has(MetricMask.BATTERY_POWER)) { s.power = -1; s.powerValid = false; }
        if (!m.needsBatteryLevel()) s.battery = -1;
        if (!m.has(MetricMask.BATTERY_TEMP)) s.temperatureC = -1;
        if (!m.has(MetricMask.CPU_USAGE)) java.util.Arrays.fill(s.cpu, -1);
        if (!m.has(MetricMask.CPU_FREQUENCY)) java.util.Arrays.fill(s.cpuFreqMHz, -1);
        if (!m.has(MetricMask.CPU_TEMP)) s.cpuTemperatureC = -1;
        if (!m.has(MetricMask.GPU_USAGE)) s.gpuLoadPercent = -1;
        if (!m.has(MetricMask.GPU_FREQUENCY)) s.gpuFreqMHz = -1;
        if (!m.has(MetricMask.GPU_TEMP)) s.gpuTemperatureC = -1;
        if (!m.has(MetricMask.SOC_TEMP)) { s.socTemperatureC = -1; s.socTemperatureEstimated = false; }
        if (!m.has(MetricMask.THERMAL)) {
            s.thermalStatus = ThermalStatusReader.UNAVAILABLE;
            s.coolingDeviceActive = ThermalCoolingReader.UNAVAILABLE;
            s.cpuCoolingState = ThermalCoolingReader.UNAVAILABLE;
            s.cpuCoolingMaxState = ThermalCoolingReader.UNAVAILABLE;
            s.gpuCoolingState = ThermalCoolingReader.UNAVAILABLE;
            s.gpuCoolingMaxState = ThermalCoolingReader.UNAVAILABLE;
        }
    }

    /**
     * Stuck zones saved by earlier sessions, as "zonePath=milliCelsius". The
     * first version stored bare temperatures under "cpu"/"gpu"; those are not
     * zone-specific, so they are left unread under the old keys and dropped.
     */
    private java.util.Set<String> loadSentinels(String kind) {
        java.util.Set<String> out = new java.util.HashSet<>();
        try {
            android.content.SharedPreferences prefs = context
                    .getSharedPreferences("sensor_glitch", Context.MODE_PRIVATE);
            java.util.Set<String> saved = prefs.getStringSet(kind + SENTINEL_KEY_SUFFIX, null);
            if (saved != null) out.addAll(saved);
            if (prefs.contains(kind)) prefs.edit().remove(kind).apply();
        } catch (RuntimeException ignored) {
        }
        return out;
    }

    /** Remembers stuck-sensor values so the next session ignores them from sample one. */
    private void persistLearnedSentinels() {
        persistSentinels("cpu", cpuTempFilter);
        persistSentinels("gpu", gpuTempFilter);
    }

    private void persistSentinels(String kind, SensorGlitchFilter filter) {
        if (!filter.takeChanged()) return;
        java.util.Set<String> values = filter.sentinels();
        try {
            context.getSharedPreferences("sensor_glitch", Context.MODE_PRIVATE)
                    .edit().putStringSet(kind + SENTINEL_KEY_SUFFIX, values).apply();
        } catch (RuntimeException ignored) {
        }
    }

    /** Keep recurring read-mask variants so slow deadlines do not churn profile encodings. */
    private synchronized String specFor(HardwarePathProfile profile, MetricMask mask) {
        if (profile != specProfile) {
            specVariants.clear();
            profiledScripts.clear();
            specProfile = profile;
        }
        String cached = specVariants.get(mask.bits);
        if (cached == null) {
            cached = ProfiledReadSpec.encode(profile, mask);
            if (specVariants.size() >= 16) specVariants.remove(specVariants.keySet().iterator().next());
            specVariants.put(mask.bits, cached);
        }
        return cached;
    }

    private void clearThermalCache() {
        thermalAttemptAt = -1;
        lastThermalReadMs = 0;
        cachedCpuTempC = cachedGpuTempC = cachedSocTempC = -1;
    }

    private void clearSlowSysfs() {
        clearThermalCache();
        capacityAt = legacyTempAt = -1;
        cachedSysfsCapacity = -1;
        cachedLegacyTemp = -1;
        lastBatteryTemperatureSource = null;
        rootBatteryShell.clear();
    }

    private MetricMask sysfsReadMask(MetricMask mask) {
        long now = android.os.SystemClock.elapsedRealtime();
        return SamplingCadence.readMask(mask, slowReadsEnabled, now,
                thermalAttemptAt, capacityAt, legacyTempAt)
                .forCoolingRead(lastCoolingReading != null, lastCoolingReadMs, now, COOLING_CACHE_MS);
    }

    /** Reply for "nothing to read": same format as a real one, no IPC and no file access. */
    // Empty reply still has the full protocol markers. It is immutable and can
    // be reused; do not construct a fresh profile or response for FPS-only ticks.
    private static final String EMPTY_PROFILED_REPLY =
            ProfiledMetricsReader.read(ProfiledReadSpec.parse(ProfiledReadSpec.EMPTY), NO_FILES, CpuTopology.MAX_CORES);

    private static String emptyProfiledReply() {
        return EMPTY_PROFILED_REPLY;
    }

    private void readRamUsage(Sample sample) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (slowReadsEnabled && (overrideBits & MetricMask.RAM) == 0
                && !SamplingCadence.due(now, ramAt, SamplingCadence.RAM_MS)) {
            sample.ramUsagePercent = cachedRamPercent;
            sample.ramUsedGb = cachedRamGb;
            return;
        }
        try {
            if (ramManager == null) {
                ramManager = (android.app.ActivityManager) context.getSystemService(
                        Context.ACTIVITY_SERVICE);
            }
            if (ramManager == null) return;
            if (ramInfo == null) ramInfo = new android.app.ActivityManager.MemoryInfo();
            android.app.ActivityManager.MemoryInfo memoryInfo = ramInfo;
            // Do not accept fields left over from a previous acquisition.
            memoryInfo.totalMem = 0;
            memoryInfo.availMem = -1;
            ramManager.getMemoryInfo(memoryInfo);

            if (memoryInfo.totalMem <= 0 || memoryInfo.availMem < 0) return;

            double used = Math.max(0,
                    memoryInfo.totalMem - Math.min(memoryInfo.availMem, memoryInfo.totalMem));
            sample.ramUsagePercent = Math.max(0, Math.min(100, used * 100.0 / memoryInfo.totalMem));
            sample.ramUsedGb = used / (1024.0 * 1024 * 1024);
        } catch (RuntimeException ignored) { /* unavailable */ }
        finally {
            ramAt = android.os.SystemClock.elapsedRealtime();
            cachedRamPercent = sample.ramUsagePercent;
            cachedRamGb = sample.ramUsedGb;
        }
    }


    private String readMetricsShellRoot(MetricMask mask) {
        boolean scanGpu = false;
        if (mask.needsGpuSysfs()) {
            long scanNow = android.os.SystemClock.elapsedRealtime();
            scanGpu = gpuLoadEverFound || !cachedGpuFreqPath.isEmpty()
                    || lastGpuScanMs == 0 || scanNow - lastGpuScanMs >= 30_000;
            if (scanGpu) lastGpuScanMs = scanNow;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        boolean pollCooling = mask.needsCoolingSysfs()
                && (lastCoolingReading == null || now - lastCoolingReadMs >= COOLING_CACHE_MS);
        return rootCommand(buildRootLegacyScript(
                mask, cachedGpuFreqPath, cachedGpuLoadPath, cachedMaliPath,
                !maliSearchCompleted, scanGpu, pollCooling,
                mask.has(MetricMask.BATTERY_TEMP) ? rootBatteryShell.plan(now) : ""));
    }

    static String buildRootLegacyScript(MetricMask mask,
                                        String cachedGpuFreqPath,
                                        String cachedGpuLoadPath,
                                        String cachedMaliPath,
                                        boolean searchMali,
                                        boolean scanGpu) {
        return buildRootLegacyScript(
                mask, cachedGpuFreqPath, cachedGpuLoadPath, cachedMaliPath,
                searchMali, scanGpu, true);
    }

    static String buildRootLegacyScript(MetricMask mask,
                                        String cachedGpuFreqPath,
                                        String cachedGpuLoadPath,
                                        String cachedMaliPath,
                                        boolean searchMali,
                                        boolean scanGpu,
                                        boolean pollCooling) {
        return buildRootLegacyScript(mask, cachedGpuFreqPath, cachedGpuLoadPath, cachedMaliPath,
                searchMali, scanGpu, pollCooling, "*");
    }

    static String buildRootLegacyScript(MetricMask mask,
                                        String cachedGpuFreqPath,
                                        String cachedGpuLoadPath,
                                        String cachedMaliPath,
                                        boolean searchMali,
                                        boolean scanGpu,
                                        boolean pollCooling,
                                        String batteryZonePlan) {
        if (mask == null) mask = MetricMask.ALL;
        String scanGpuTest = scanGpu ? "[ 1 = 1 ]" : "[ 1 = 0 ]";
        StringBuilder script = new StringBuilder(4096);

        script.append("rd() { R=; [ -r \"$1\" ] && { IFS= read -r R < \"$1\"; } 2>/dev/null; }; ");

        script.append("echo __TEMP__; ");
        if (mask.has(MetricMask.BATTERY_TEMP)) {
            BatteryTemperature.appendShellValue(script, batteryZonePlan);
        }

        script.append("echo __BAT__; ");
        if (mask.needsBatterySysfs()) {
            boolean needCur = mask.needsBatteryCurrent();
            boolean needVol = mask.needsBatteryVoltage();
            boolean needCap = mask.needsBatteryLevel();
            BatteryReadPolicy.appendLegacyShell(script, needCur, needVol, needCap, true);
            script.append("echo \"$CURRENT $VOLTAGE $CAPACITY\"; ");
        }

        script.append("echo __CPU__; ");
        if (mask.needsCpuUsage()) {
            script.append("cat /proc/stat; ");
        }

        script.append("echo __CPU_FREQ__; ");
        if (mask.needsCpuFrequency()) {
            script.append("for i in ").append(CpuTopology.coreIndexList()).append("; do ")
                    .append("F=/sys/devices/system/cpu/cpu$i/cpufreq/scaling_cur_freq; V=; ")
                    .append("rd \"$F\"; V=$R; ")
                    .append("case \"$V\" in \"\"|*[!0-9]*) V=;; esac; ")
                    .append("if [ -z \"$V\" ] || [ \"$V\" -le 0 ] 2>/dev/null; then ")
                    .append(" F=/sys/devices/system/cpu/cpu$i/cpufreq/cpuinfo_cur_freq; V=; ")
                    .append(" rd \"$F\"; V=$R; ")
                    .append(" case \"$V\" in \"\"|*[!0-9]*) V=;; esac; ")
                    .append("fi; ")
                    .append("if [ -z \"$V\" ] || [ \"$V\" -le 0 ] 2>/dev/null; then ")
                    .append(" for P in /sys/devices/system/cpu/cpufreq/policy*; do [ -d \"$P\" ] || continue; ")
                    .append("  RC=; IFS= read -r RC < \"$P/related_cpus\" 2>/dev/null; ")
                    .append("  case \" $RC \" in *\" $i \"*) ;; *) continue;; esac; ")
                    .append("  for N in scaling_cur_freq cpuinfo_cur_freq; do V=; rd \"$P/$N\"; V=$R; ")
                    .append("   case \"$V\" in \"\"|*[!0-9]*) V=;; esac; ")
                    .append("   if [ -n \"$V\" ] && [ \"$V\" -gt 0 ] 2>/dev/null; then break; fi; done; ")
                    .append("  if [ -n \"$V\" ] && [ \"$V\" -gt 0 ] 2>/dev/null; then break; fi; done; fi; ")
                    .append("if [ -n \"$V\" ] && [ \"$V\" -gt 0 ] 2>/dev/null; then echo \"$V\"; else echo -1; fi; ")
                    .append("done; ");
        }

        if (mask.needsGpuSysfs()) {
            script.append("CACHED_MALI='").append(validateSysfsPath(cachedMaliPath)).append("'; ")
                    .append("MALI_PATH=\"$CACHED_MALI\"; MALI_RETRY=0; ")
                    .append("if [ -n \"$MALI_PATH\" ] && [ ! -d \"$MALI_PATH\" ]; then MALI_PATH=''; MALI_RETRY=1; fi; ")
                    .append("if [ -z \"$MALI_PATH\" ] && { ")
                    .append(searchMali ? "[ 1 = 1 ]" : "[ 1 = 0 ]")
                    .append(" || [ \"$MALI_RETRY\" = 1 ]; }; then ")
                    .append(" if [ -d /sys/class/misc/mali0/device ]; then MALI_PATH='/sys/class/misc/mali0/device'; ")
                    .append(" else MALI_PATH=$(find /sys/devices/platform -maxdepth 8 -name '*.mali' -type d 2>/dev/null | head -n 1); fi; fi; ");
        }

        if (mask.needsGpuFrequency()) {
            script.append(GpuFrequency.shellReader()).append("CACHED_FREQ='").append(validateSysfsPath(cachedGpuFreqPath)).append("'; ")
                    .append("GPU_FREQ=-1; FOUND_FREQ='none'; ")
                    .append("if [ -r /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq ]; then rd /sys/class/kgsl/kgsl-3d0/devfreq/cur_freq; GPU_FREQ=$R; FOUND_FREQ='/sys/class/kgsl/kgsl-3d0/devfreq/cur_freq'; ")
                    .append("elif [ -r /sys/class/kgsl/kgsl-3d0/gpuclk ]; then rd /sys/class/kgsl/kgsl-3d0/gpuclk; GPU_FREQ=$R; FOUND_FREQ='/sys/class/kgsl/kgsl-3d0/gpuclk'; ")
                    .append("elif [ -r /sys/class/kgsl/kgsl-3d0/clock_mhz ]; then rd /sys/class/kgsl/kgsl-3d0/clock_mhz; GPU_FREQ=$R; FOUND_FREQ='/sys/class/kgsl/kgsl-3d0/clock_mhz'; ")
                    .append("elif [ -n \"$CACHED_FREQ\" ] && [ -r \"$CACHED_FREQ\" ]; then gf_read \"$CACHED_FREQ\"; GPU_FREQ=$R; FOUND_FREQ=\"$CACHED_FREQ\"; [ -n \"$R\" ] || FOUND_FREQ=none; ")
                    .append("elif [ -n \"$MALI_PATH\" ]; then ")
                    .append(" for F in \"$MALI_PATH\"/devfreq/cur_freq \"$MALI_PATH\"/devfreq/*/cur_freq; do ")
                    .append("  if [ -r \"$F\" ]; then rd \"$F\"; GPU_FREQ=$R; FOUND_FREQ=\"$F\"; break; fi; done; ")
                    .append(" if [ \"$FOUND_FREQ\" = 'none' ] && [ -r \"$MALI_PATH/device/clock\" ]; then rd \"$MALI_PATH/device/clock\"; GPU_FREQ=$R; FOUND_FREQ=\"$MALI_PATH/device/clock\"; ")
                    .append(" elif [ \"$FOUND_FREQ\" = 'none' ] && [ -r \"$MALI_PATH/clock\" ]; then rd \"$MALI_PATH/clock\"; GPU_FREQ=$R; FOUND_FREQ=\"$MALI_PATH/clock\"; fi; fi; ")
                    .append("if [ \"$FOUND_FREQ\" = 'none' ] && ").append(scanGpuTest).append("; then ")
                    .append(" for D in /sys/class/devfreq/*; do ")
                    .append("  [ -d \"$D\" ] || continue; N=${D##*/}; ")
                    .append("  if [ -r \"$D/name\" ]; then IFS= read -r N < \"$D/name\"; fi; ")
                    .append("  N=$(printf '%s' \"$N\" | tr '[:upper:]' '[:lower:]'); ")
                    .append("  case \"$N\" in ").append(GpuDevfreqMatcher.shellCasePatterns()).append(") ;; *) continue;; esac; ")
                    .append("  if [ -r \"$D/cur_freq\" ]; then rd \"$D/cur_freq\"; GPU_FREQ=$R; FOUND_FREQ=\"$D/cur_freq\"; break; fi; done; fi; ")
                    .append("if [ \"$FOUND_FREQ\" = 'none' ] && ").append(searchMali ? "[ 1 = 1 ]" : "[ 1 = 0 ]").append("; then ")
                    .append(" for F in $(find /sys/devices -maxdepth 8 -type f \\( -path '*/devfreq/cur_freq' -o -path '*/devfreq/*/cur_freq' \\) -print 2>/dev/null); do ")
                    .append("  [ -r \"$F\" ] || continue; D=${F%/cur_freq}; N=${D##*/}; ")
                    .append("  if [ \"$N\" = 'devfreq' ]; then P=${D%/devfreq}; N=${P##*/}; fi; ")
                    .append("  if [ -r \"$D/name\" ]; then IFS= read -r N < \"$D/name\"; fi; ")
                    .append("  N=$(printf '%s' \"$N\" | tr '[:upper:]' '[:lower:]'); ")
                    .append("  case \"$N\" in *busmon*) continue;; esac; ")
                    .append("  case \"$N\" in ").append(GpuDevfreqMatcher.shellCasePatterns()).append(") ;; *) continue;; esac; ")
                    .append("  rd \"$F\"; GPU_FREQ=$R; FOUND_FREQ=\"$F\"; break; done; fi; ")
                    .append("if [ \"$FOUND_FREQ\" = 'none' ]; then for F in ").append(GpuFrequency.fallbackPaths()).append("; do ")
                    .append(" if [ -r \"$F\" ]; then gf_read \"$F\"; [ -n \"$R\" ] && { GPU_FREQ=$R; FOUND_FREQ=\"$F\"; break; }; fi; done; fi; ")
                    .append("echo __GPU_FREQ_BLOCK__; echo \"$GPU_FREQ\"; echo \"$FOUND_FREQ\"; ");
        } else {
            script.append("echo __GPU_FREQ_BLOCK__; ");
        }

        if (mask.needsGpuUsage()) {
            script.append("CACHED_LOAD='").append(validateSysfsPath(cachedGpuLoadPath)).append("'; ")
                    .append("GPU_LOAD_CANDIDATES=''; ")
                    .append("add_gpu_load_candidate() { F=\"$1\"; [ -r \"$F\" ] || return; rd \"$F\"; V=$R; [ -n \"$V\" ] || return; ")
                    .append(" if [ -n \"$GPU_LOAD_CANDIDATES\" ]; then GPU_LOAD_CANDIDATES=\"${GPU_LOAD_CANDIDATES}\n\"; fi; ")
                    .append(" GPU_LOAD_CANDIDATES=\"${GPU_LOAD_CANDIDATES}${V} ${F}\"; }; ")
                    .append("add_gpu_load_candidate /sys/class/kgsl/kgsl-3d0/gpu_busy_percentage; ")
                    .append("add_gpu_load_candidate /sys/class/kgsl/kgsl-3d0/gpubusy; ")
                    .append("for F in /sys/devices/platform/soc/*/kgsl/kgsl-3d0/gpubusy; do add_gpu_load_candidate \"$F\"; done; ")
                    .append("if [ -n \"$CACHED_LOAD\" ]; then add_gpu_load_candidate \"$CACHED_LOAD\"; fi; ")
                    .append("if [ -n \"$MALI_PATH\" ]; then ")
                    .append(" for F in \"$MALI_PATH\"/devfreq/load \"$MALI_PATH\"/devfreq/*/load \"$MALI_PATH\"/devfreq/utilisation \"$MALI_PATH\"/devfreq/*/utilisation \"$MALI_PATH\"/devfreq/utilization \"$MALI_PATH\"/devfreq/*/utilization \"$MALI_PATH\"/device/utilisation \"$MALI_PATH\"/device/utilization; do ")
                    .append("  add_gpu_load_candidate \"$F\"; done; fi; ")
                    .append("if [ -z \"$CACHED_LOAD\" ] && ").append(scanGpuTest).append("; then for D in /sys/class/devfreq/*; do ")
                    .append(" [ -d \"$D\" ] || continue; N=${D##*/}; ")
                    .append(" if [ -r \"$D/name\" ]; then IFS= read -r N < \"$D/name\"; fi; ")
                    .append(" N=$(printf '%s' \"$N\" | tr '[:upper:]' '[:lower:]'); ")
                    .append(" case \"$N\" in *busmon*) continue;; esac; ")
                    .append(" case \"$N\" in ").append(GpuDevfreqMatcher.shellCasePatterns()).append(") ;; *) continue;; esac; ")
                    .append(" for F in \"$D/load\" \"$D/utilisation\" \"$D/utilization\"; do add_gpu_load_candidate \"$F\"; done; done; fi; ")
                    .append("add_gpu_load_candidate /sys/kernel/gpu/gpu_busy; add_gpu_load_candidate /sys/kernel/ged/hal/gpu_utilization; ")
                    .append("echo __GPU_LOAD_BLOCK__; printf '%s\\n' \"$GPU_LOAD_CANDIDATES\"; ");
        } else {
            script.append("echo __GPU_LOAD_BLOCK__; ");
        }

        script.append("echo __THERMAL_BLOCK__; ");
        if (mask.needsThermalSysfs()) {
            String scanRead = " V=; IFS= read -r V < \"$Z/temp\" 2>/dev/null; echo \"$K $V $Z/temp\"; ";
            String cacheSkip = "";
            if (!mask.needsCpuTemp()) {
                scanRead = " if [ \"$K\" != \"CPU\" ]; then" + scanRead + "fi; ";
                cacheSkip = " [ \"$K\" = \"CPU\" ] && { HIT=1; continue; }; ";
            } else if (!mask.needsGpuTemp()) {
                scanRead = " if [ \"$K\" != \"GPU\" ]; then" + scanRead + "fi; ";
                cacheSkip = " [ \"$K\" = \"GPU\" ] && { HIT=1; continue; }; ";
            }
            if (!mask.has(MetricMask.SOC_TEMP)) {
                scanRead = " if [ \"$K\" != \"SOC\" ]; then " + scanRead + "fi; ";
                cacheSkip += " [ \"$K\" = \"SOC\" ] && { HIT=1; continue; }; ";
            }
            script.append("CACHE=/data/local/tmp/onyx_thermal_cache_v2; ")
                    .append("set -- /sys/class/thermal/thermal_zone*; ZONES=$#; ")
                    .append("scan_zones() { ")
                    .append(" : > \"$CACHE\"; echo \"$ZONES\" >> \"$CACHE\"; ")
                    .append(" for Z in /sys/class/thermal/thermal_zone*; do ")
                    .append("  T=; IFS= read -r T < \"$Z/type\" 2>/dev/null; ")
                    .append("  case \"$(printf '%s' \"$T\" | tr '[:upper:]' '[:lower:]')\" in ")
                    .append("   ").append(SensorCandidateRegistry.nonDieShellCasePatterns()).append(") continue;; ")
                    .append("   ").append(SensorCandidateRegistry.socShellCasePatterns()).append(") K=SOC;; ")
                    .append("   *cpu*) K=CPU;; *gpu*) K=GPU;; ")
                    .append("   *kryo*|*cortex*|*big*|*little*|*cluster*) K=CPU;; ")
                    .append("   ").append(GpuDevfreqMatcher.shellCasePatterns()).append(") K=GPU;; *) continue;; esac; ")
                    .append("  N=${Z##*thermal_zone}; echo \"$K $N\" >> \"$CACHE\"; ")
                    .append(scanRead)
                    .append(" done; }; ")
                    .append("CACHED=; [ -s \"$CACHE\" ] && { IFS= read -r CACHED < \"$CACHE\"; }; ")
                    .append("if [ -n \"$CACHED\" ] && [ \"$CACHED\" = \"$ZONES\" ]; then ")
                    .append(" HIT=0; while IFS= read -r K N; do ")
                    .append("  [ -z \"$N\" ] && continue; ")
                    .append(cacheSkip)
                    .append("  V=; IFS= read -r V < /sys/class/thermal/thermal_zone$N/temp 2>/dev/null; ")
                    .append("  if [ -n \"$V\" ]; then echo \"$K $V /sys/class/thermal/thermal_zone$N/temp\"; HIT=1; fi; done < \"$CACHE\"; ")
                    .append(" [ \"$HIT\" = 0 ] && { rm -f \"$CACHE\"; scan_zones; }; ")
                    .append("else scan_zones; fi; ");
        }

        script.append("echo __COOLING_BLOCK__; ");
        if (mask.needsCoolingSysfs()) {
            if (pollCooling) {
                script.append("for C in /sys/class/thermal/cooling_device*; do ")
                        .append(" [ -d \"$C\" ] || continue; T=; IFS= read -r T < \"$C/type\" 2>/dev/null; ")
                        .append(" case \"$T\" in *cpu*|*gpu*|*cpufreq*|*devfreq*) ;; *) continue;; esac; ")
                        .append(" S=; M=; IFS= read -r S < \"$C/cur_state\" 2>/dev/null; IFS= read -r M < \"$C/max_state\" 2>/dev/null; ")
                        .append(" echo \"$T $S $M\"; done; ");
            } else {
                script.append("echo __SKIP__; ");
            }
        }

        script.append("echo __MALI_BLOCK__; ");
        if (mask.needsGpuSysfs()) {
            script.append("[ -n \"$MALI_PATH\" ] && echo \"$MALI_PATH\" || echo none; ");
        }
        script.append("echo __END__; ");
        return script.toString();
    }

    /** Zero-fork metrics: the root helper reads sysfs in-process. Null = use the script. */
    private Sample readRootHelperSample(boolean recording) {
        long tStart = android.os.SystemClock.elapsedRealtime();
        String app = needsApp(recording) ? getForegroundAppRoot() : null;
        long tFg = android.os.SystemClock.elapsedRealtime();

        Sample sample = readAndroidSample(recording);
        if (sample == null) return null;

        MetricMask mask = activeMask;
        RootShell helper = rootHelperShell;
        HardwarePathProfile profile = profileFor("ROOT");
        MetricMask readMask = sysfsReadMask(mask);
        String profileSpec = profile != null ? specFor(profile, readMask) : null;
        boolean nothingToRead = profile != null
                ? ProfiledReadSpec.EMPTY.equals(profileSpec)
                : !readMask.needsSysfsMetrics();
        // No request construction (including the legacy path strings) on a no-read tick.
        String freqOutput;
        if (nothingToRead) {
            freqOutput = emptyProfiledReply();
        } else if (helper == null) {
            freqOutput = null;
        } else {
            String request = profile != null
                    ? "P\t" + profileSpec
                    : "M\t" + cachedGpuFreqPath + "\t" + cachedGpuLoadPath + "\t"
                    + cachedMaliPath + "\t" + (maliSearchCompleted ? "0" : "1")
                    + "\t" + readMask.bits;
            freqOutput = helper.exec(request);
        }
        if (freqOutput == null || !freqOutput.contains("__END__")) {
            rootHelperFailed(helper, "no/short reply");
            return null;
        }
        long tMetrics = android.os.SystemClock.elapsedRealtime();

        try {
            java.util.Arrays.fill(sample.cpu, -1);
            java.util.Arrays.fill(sample.cpuFreqMHz, -1);
            sample.gpuFreqMHz = -1;
            sample.gpuLoadPercent = -1;
            applySysfsMetrics(freqOutput, sample, readMask);
        } catch (Exception e) {
            rootHelperFailed(helper, "parse error");
            return null;
        }

        sample.app = (app == null || app.isEmpty()) ? "Unknown" : app;
        applyCachedRootFps(sample);
        recordRootPerf(tStart, tFg, tMetrics, true);
        return sample;
    }

    private boolean rootStartAllowed(int owner) {
        return !isScreenSuspended() && "ROOT".equals(lastSamplingMode) && "ROOT".equals(cachedMonitoringMode)
                && (owner == 0 || OverlayMetricsStore.isCurrentGeneration(owner));
    }

    private void maybeStartRootHelper(int owner) {
        if (rootHelperReady || rootHelperFailures >= 3 || !rootStartAllowed(owner)) return;
        if (android.os.SystemClock.elapsedRealtime() < rootHelperRetryAtMs) return;
        if (!rootHelperStarting.compareAndSet(false, true)) return;

        final String apk = context.getPackageCodePath();
        if (apk == null || !apk.matches("[A-Za-z0-9_./=~+-]+")) {
            rootHelperRetryAtMs = 0;
            rootHelperFailures = 3;
            rootHelperStarting.set(false);
            return;
        }
        final long epoch;
        synchronized (rootHelperLifecycle) { epoch = rootHelperEpoch; }

        Thread starter = new Thread(() -> {
            RootShell h = null;
            try {
                int ownerPid = android.os.Process.myPid();
                long ownerStart = HelperProcessIdentity.readStartTime(ownerPid);
                if (ownerStart < 0) {
                    // Never launch an unguarded privileged process.
                    synchronized (rootHelperLifecycle) {
                        if (epoch == rootHelperEpoch) {
                            rootHelperFailures++;
                            rootHelperRetryAtMs = android.os.SystemClock.elapsedRealtime() + 60_000;
                        }
                    }
                    android.util.Log.w("OnyxHelperLifecycle", "Cannot identify Root helper owner");
                    return;
                }
                h = new RootShell("OnyxRootHelperReader",
                        new String[]{"su", "-c", "CLASSPATH='" + apk
                                + "' exec app_process /system/bin"
                                + " --nice-name=onyx_root_helper "
                                + RootMetricsHelper.class.getName() + " " + ownerPid + " " + ownerStart}, 4_000);
                final RootShell candidate = h;
                h.taskChanged = () -> requestEagerRefresh("ROOT", candidate, null);
                h.timingEnabled = () -> timingEnabled;
                h.timings = timings;
                synchronized (rootHelperLifecycle) {
                    if (epoch != rootHelperEpoch || !rootStartAllowed(owner)) return;
                    rootHelperShell = h;
                }
                String pong = h.exec("PING");
                boolean accepted = false;
                synchronized (rootHelperLifecycle) {
                    if (epoch == rootHelperEpoch && rootHelperShell == h && rootStartAllowed(owner)
                            && pong != null && pong.contains("OK")) {
                        rootHelperFailures = 0;
                        rootHelperReady = true;
                        accepted = true;
                    }
                }
                if (accepted) {
                    android.util.Log.d("OnyxRootHelper", "root helper ready engine="
                            + Integer.toHexString(System.identityHashCode(this)));
                } else if (epoch == currentRootHelperEpoch() && rootStartAllowed(owner)) {
                    rootHelperFailed(h, "no PING reply");
                }
            } catch (Exception | LinkageError t) {
                if (epoch == currentRootHelperEpoch() && rootStartAllowed(owner))
                    rootHelperFailed(h, "start: " + t.getClass().getSimpleName());
            } finally {
                if (h != null && (!rootHelperReady || rootHelperShell != h || !rootStartAllowed(owner))) {
                    synchronized (rootHelperLifecycle) {
                        if (rootHelperShell == h) {
                            rootHelperShell = null;
                            rootHelperReady = false;
                        }
                    }
                    h.retire();
                }
                rootHelperStarting.set(false);
            }
        }, "OnyxRootHelperStart");
        starter.setDaemon(true);
        starter.start();
    }

    private long currentRootHelperEpoch() {
        synchronized (rootHelperLifecycle) { return rootHelperEpoch; }
    }

    private void rootHelperFailed(RootShell failed, String why) {
        synchronized (rootHelperLifecycle) {
            if (rootHelperShell != failed || failed == null) return;
            rootHelperReady = false;
            rootHelperShell = null;
            rootHelperEpoch++;
            rootHelperFailures++;
            rootHelperRetryAtMs = android.os.SystemClock.elapsedRealtime()
                    + ForegroundLookupPolicy.rootHelperRetryDelayMs(rootHelperFailures);
        }
        android.util.Log.w("OnyxRootHelper", "helper unavailable (" + why
                + "), attempt " + rootHelperFailures + "; using shell reader");
        retireHelperAsync(failed);
    }

    private void closeRootHelper() {
        RootShell h;
        synchronized (rootHelperLifecycle) {
            rootHelperEpoch++;
            rootHelperReady = false;
            h = rootHelperShell;
            rootHelperShell = null;
        }
        if (h != null) retireHelperAsync(h);
    }

    private void retireHelperAsync(RootShell h) {
        // Detach immediately: stale references cannot start a replacement process.
        h.retired = true;
        h.taskChanged = null;
        Thread cleanup = new Thread(() -> {
            h.retire();
            android.util.Log.d("OnyxRootHelper", "root helper closed engine="
                    + Integer.toHexString(System.identityHashCode(this)));
        }, "OnyxRootHelperClose");
        cleanup.setDaemon(true);
        cleanup.start();
    }

    void releaseWirelessAdb() {
        if (android.os.Build.VERSION.SDK_INT >= 30 && wadb != null) wadb.stop();
    }

    void stopOwnedSampling() {
        idleTaskSignal = null;
        hydraForeground.setWanted(false);
        BatteryStateCache.release(this);
        ThermalStatusReader.release(this);
        shizukuGpuDiscovery.reset();
        releaseWirelessAdb();
        synchronized (this) {
            stopFpsLoop();
            releaseShizukuEvents(true);
        }
        closeRootHelper();
    }

    /**
     * Root shell reader used when a hardware path profile exists but the root
     * helper is not running: reads only the saved nodes and answers in the same
     * format as the helper, so everything after it is shared.
     */
    private Sample readRootProfiledShell(boolean recording, HardwarePathProfile profile) {
        long tStart = android.os.SystemClock.elapsedRealtime();
        String app = needsApp(recording) ? getForegroundAppRoot() : null;
        long tFg = android.os.SystemClock.elapsedRealtime();

        Sample sample = readAndroidSample(recording);
        if (sample == null) return null;

        MetricMask mask = activeMask;
        MetricMask readMask = sysfsReadMask(mask);
        String spec = specFor(profile, readMask);
        String batteryZonePlan = readMask.has(MetricMask.BATTERY_TEMP)
                ? rootBatteryShell.plan(android.os.SystemClock.elapsedRealtime()) : "";
        String output = ProfiledReadSpec.EMPTY.equals(spec)
                ? emptyProfiledReply() : rootCommand(profiledScripts.get(spec, CpuTopology.coreCount(), batteryZonePlan));
        long tMetrics = android.os.SystemClock.elapsedRealtime();
        if (output == null || !output.contains("__END__")) return null;
        if (readMask.has(MetricMask.BATTERY_TEMP)) rootBatteryShell.accept(BatteryTemperature.replyValue(output));

        try {
            java.util.Arrays.fill(sample.cpu, -1);
            java.util.Arrays.fill(sample.cpuFreqMHz, -1);
            sample.gpuFreqMHz = -1;
            sample.gpuLoadPercent = -1;
            applySysfsMetrics(output, sample, readMask);
        } catch (Exception e) {
            return null;
        }

        sample.app = (app == null || app.isEmpty()) ? "Unknown" : app;
        applyCachedRootFps(sample);
        recordRootPerf(tStart, tFg, tMetrics, false);
        return sample;
    }

    private Sample readSample(boolean recording) {
        long tStart = android.os.SystemClock.elapsedRealtime();
        MetricMask mask = activeMask;
        String app = needsApp(recording) ? getForegroundAppRoot() : null;
        if (app == null || app.isEmpty()) app = "Unknown";
        long tFg = android.os.SystemClock.elapsedRealtime();

        if (!mask.needsRootShellMetrics()) {
            Sample sample = new Sample();
            sample.currentMa = -1;
            sample.voltage = -1;
            sample.power = -1;
            sample.powerValid = false;
            sample.temperatureC = -1;
            sample.battery = -1;
            sample.timeMs = Math.max(0, android.os.SystemClock.elapsedRealtime() - startElapsedMs);
            sample.app = app;
            java.util.Arrays.fill(sample.cpu, -1);
            java.util.Arrays.fill(sample.cpuFreqMHz, -1);
            sample.gpuFreqMHz = -1;
            sample.gpuLoadPercent = -1;
            applyCachedRootFps(sample);
            recordRootPerf(tStart, tFg, tFg, false);
            return sample;
        }

        MetricMask readMask = sysfsReadMask(mask);
        String output = readMask.needsRootShellMetrics() ? readMetricsShellRoot(readMask)
                : "__TEMP__\n__BAT__\n__CPU__\n__CPU_FREQ__\n__GPU_FREQ_BLOCK__\n"
                        + "__GPU_LOAD_BLOCK__\n__THERMAL_BLOCK__\n__COOLING_BLOCK__\n__MALI_BLOCK__\n__END__\n";
        long tMetrics = android.os.SystemClock.elapsedRealtime();
        if (output == null) return null;

        try {
            Sample sample = new Sample();
            sample.currentMa = -1;
            sample.voltage = -1;
            sample.power = -1;
            sample.powerValid = false;
            sample.temperatureC = -1;
            sample.battery = -1;
            sample.timeMs = Math.max(0, android.os.SystemClock.elapsedRealtime() - startElapsedMs);
            sample.app = app;

            applyCachedRootFps(sample);

            if (mask.has(MetricMask.BATTERY_TEMP)) {
                if (readMask.has(MetricMask.BATTERY_TEMP)) {
                    String tempRaw = between(output, "__TEMP__\n", "__BAT__").trim();
                    if (output.contains("__END__")) {
                        rootBatteryShell.accept(tempRaw);
                        updateBatteryTemperatureCache(tempRaw);
                    } else {
                        cachedLegacyTemp = -1;
                    }
                }
                sample.temperatureC = cachedLegacyTemp;
            }

            java.util.Arrays.fill(sample.cpu, -1);
            java.util.Arrays.fill(sample.cpuFreqMHz, -1);
            sample.gpuFreqMHz = -1;
            sample.gpuLoadPercent = -1;

            int batIndex = output.indexOf("__BAT__");
            if (mask.needsBatterySysfs() && batIndex >= 0) {
                String bat = between(output, "__BAT__\n", "__CPU__").trim();
                SysfsBatteryValues batteryValues = parseSysfsBatteryValues(bat);

                BatteryStateCache.State state = sampleBatteryState;
                boolean unplugged = state != null && state.unplugged;
                int status = state != null ? state.status : -1;

                sample.batteryUnplugged = unplugged;
                sample.batteryStatus = status;
                sample.charging = status == BatteryManager.BATTERY_STATUS_CHARGING
                        || status == BatteryManager.BATTERY_STATUS_FULL;
                sample.currentValid = mask.needsBatteryCurrent() && batteryValues.hasCurrent();
                if (mask.needsBatteryCurrent() && !sample.currentValid) batteryCurrent.resetSysfsUnits();
                sample.currentMa = sample.currentValid
                        ? batteryCurrent.toMilliampsFromSysfs(batteryValues.currentMicroamps, unplugged,
                                batteryFlow(status, unplugged), android.os.SystemClock.elapsedRealtime(),
                                batteryValues.hasVoltage() ? batteryValues.voltageMicrovolts / 1000000.0
                                        : state == null ? -1 : state.voltageMv / 1000.0,
                                this::calibrationChargeCounter)
                        : -1;
                if (!Double.isFinite(sample.currentMa)) {
                    sample.currentValid = false;
                    sample.currentMa = -1;
                }
                sample.voltage = mask.needsBatteryVoltage() && batteryValues.hasVoltage()
                        ? batteryValues.voltageMicrovolts / 1000000.0
                        : -1;
                setPowerWatts(sample, sample.currentMa, sample.voltage,
                        sample.currentValid && batteryValues.hasVoltage());
                if (readMask.needsBatteryLevel()) {
                    cachedSysfsCapacity = batteryValues.batteryPercent;
                    capacityAt = android.os.SystemClock.elapsedRealtime();
                }
                sample.battery = mask.needsBatteryLevel() ? cachedSysfsCapacity : -1;
            }

            // Fill only requested battery metrics that sysfs missed.
            boolean missingBattery =
                    (mask.needsBatteryCurrent() && (!sample.currentValid || sample.currentMa == 0
                            || (!batteryCurrent.sysfsUnitConfirmed() && Math.abs(sample.currentMa) < 20)))
                            || (mask.needsBatteryVoltage() && sample.voltage < 0)
                            || (mask.needsBatteryLevel() && sample.battery < 0)
                            || (mask.has(MetricMask.BATTERY_TEMP) && sample.temperatureC < 0);
            if (missingBattery) {
                Sample fallback = readAndroidSample(recording);
                if (fallback != null) {
                    if (mask.needsBatteryCurrent() && fallback.currentValid
                            && (!sample.currentValid || (sample.currentMa == 0 && fallback.currentMa != 0)
                            || preferApiForAmbiguousSysfs(batteryCurrent.sysfsUnitConfirmed(),
                                    sample.currentMa, fallback.currentMa))) {
                        sample.currentMa = fallback.currentMa;
                        sample.currentValid = true;
                    }
                    if (mask.needsBatteryVoltage() && sample.voltage < 0) {
                        sample.voltage = fallback.voltage;
                    }
                    if (mask.needsBatteryLevel() && sample.battery < 0) {
                        sample.battery = fallback.battery;
                    }
                    if (mask.has(MetricMask.BATTERY_TEMP) && sample.temperatureC < 0) {
                        sample.temperatureC = fallback.temperatureC;
                    }
                    if (!sample.charging) sample.charging = fallback.charging;
                    if (sample.batteryStatus < 0) sample.batteryStatus = fallback.batteryStatus;
                    sample.batteryUnplugged = fallback.batteryUnplugged;
                    setPowerWatts(sample, sample.currentMa, sample.voltage,
                            sample.currentValid);
                }
            }

            if (mask.needsCpuUsage()) {
                String cpu = between(output, "__CPU__\n", "__CPU_FREQ__");
                if (!cpu.isEmpty()) {
                    cpuUsageTracker.parseInto(cpu, sample.cpu);
                }
            }

            if (mask.needsCpuFrequency()) {
                String cpuFreqRaw = between(output, "__CPU_FREQ__\n", "__GPU_FREQ_BLOCK__").trim();
                parseCpuFrequencies(cpuFreqRaw, sample.cpuFreqMHz);
            }

            if (mask.needsGpuFrequency()) {
                String gpuFreqBlock = between(output, "__GPU_FREQ_BLOCK__\n", "__GPU_LOAD_BLOCK__").trim();
                String gpuFreqPath = gpuFrequencyPath(gpuFreqBlock);
                sample.gpuFreqMHz = parseGpuFrequencyMHz(gpuFreqBlock, gpuFreqPath);

                if (!gpuFreqPath.equals("none") && !gpuFreqPath.isEmpty()) {
                    cachedGpuFreqPath = validateSysfsPath(gpuFreqPath);
                }
            }

            if (mask.needsGpuUsage()) {
                String gpuLoadBlock = between(output, "__GPU_LOAD_BLOCK__\n", "__THERMAL_BLOCK__").trim();
                GpuLoadReading selectedGpuLoad = selectGpuLoad(gpuLoadBlock);
                sample.gpuLoadPercent = -1;

                if (selectedGpuLoad != null) {
                    String validatedPath = validateSysfsPath(selectedGpuLoad.path);
                    if (!validatedPath.isEmpty()) {
                        sample.gpuLoadPercent = selectedGpuLoad.percent;
                        cachedGpuLoadPath = validatedPath;
                        gpuLoadEverFound = true;
                    }
                }
            }

            if (mask.needsThermalSysfs()) {
                applyThermalReading(output, sample, readMask);
            }
            if (mask.needsCoolingSysfs()) {
                applyCoolingReadingCached(!readMask.needsCoolingSysfs() ? "__SKIP__" :
                        between(output, "__COOLING_BLOCK__\n", "__MALI_BLOCK__"), sample);
            }

            if (mask.needsGpuSysfs()) {
                String maliBlock = between(output, "__MALI_BLOCK__\n", "__END__").trim();
                if (!maliBlock.isEmpty()) {
                    cachedMaliPath = maliBlock.equals("none") ? "" : validateSysfsPath(maliBlock);
                }
                maliSearchCompleted = true;
            }

            recordRootPerf(tStart, tFg, tMetrics, false);
            return sample;
        } catch (Exception e) {
            return null;
        }
    }

    private void updateBatteryTemperatureCache(String value) {
        double celsius = BatteryTemperature.parseValue(value);
        cachedLegacyTemp = celsius;
        legacyTempAt = android.os.SystemClock.elapsedRealtime();
        if (timingEnabled) {
            String zone = BatteryTemperature.zoneOfValue(value);
            String source = celsius < 0 ? "Android battery broadcast fallback"
                    : zone.isEmpty() ? "sysfs" : zone;
            if (!source.equals(lastBatteryTemperatureSource)) {
                android.util.Log.d("OnyxBatteryTemp", "source=" + source + " mode=" + lastSamplingMode);
                lastBatteryTemperatureSource = source;
            }
        }
    }

    /** Parses the shared marker-delimited privileged metrics reply into the sample. */
    private void applySysfsMetrics(String freqOutput, Sample sample, MetricMask readMask) {
        MetricMask mask = activeMask;

        if (mask.has(MetricMask.BATTERY_TEMP)) {
            if (readMask.has(MetricMask.BATTERY_TEMP)) {
                updateBatteryTemperatureCache(BatteryTemperature.replyValue(freqOutput));
            }
            sample.temperatureC = BatteryTemperature.prefer(cachedLegacyTemp, sample.temperatureC);
        }

        if (readMask.needsBatteryLevel()) {
            cachedSysfsCapacity = -1;
            capacityAt = android.os.SystemClock.elapsedRealtime();
        }
        if (mask.needsBatterySysfs()) {
            String batteryBlock = between(
                    freqOutput, "__BATTERY_BLOCK__\n", "__PROC_STAT__"
            ).trim();
            if (!batteryBlock.isEmpty()) {
                SysfsBatteryValues batteryValues =
                        parseSysfsBatteryValues(batteryBlock);
                if (mask.needsBatteryCurrent() && !batteryValues.hasCurrent()) batteryCurrent.resetSysfsUnits();
                if (mask.needsBatteryCurrent() && batteryValues.hasCurrent()
                        && preferSysfsCurrent(sample.currentValid, batteryValues.currentMicroamps)) {
                    double sysfsMa = batteryCurrent.toMilliampsFromSysfs(
                            batteryValues.currentMicroamps, sample.batteryUnplugged,
                            batteryFlow(sample.batteryStatus, sample.batteryUnplugged),
                            android.os.SystemClock.elapsedRealtime(),
                            batteryValues.hasVoltage() ? batteryValues.voltageMicrovolts / 1000000.0 : sample.voltage,
                            this::calibrationChargeCounter);
                    if (Double.isFinite(sysfsMa) && (!sample.currentValid || !preferApiForAmbiguousSysfs(
                            batteryCurrent.sysfsUnitConfirmed(), sysfsMa, sample.currentMa))) {
                        sample.currentMa = sysfsMa;
                        sample.currentValid = true;
                    }
                }
                if (mask.needsBatteryVoltage() && batteryValues.hasVoltage()) {
                    sample.voltage = batteryValues.voltageMicrovolts / 1000000.0;
                }
                if (readMask.needsBatteryLevel()) {
                    cachedSysfsCapacity = batteryValues.batteryPercent;
                    capacityAt = android.os.SystemClock.elapsedRealtime();
                }
                setPowerWatts(sample, 
                        sample.currentMa, sample.voltage,
                        sample.currentValid);
            }
        }

        if (mask.needsBatteryLevel()) {
            if (cachedSysfsCapacity >= 0) sample.battery = cachedSysfsCapacity;
        }

        if (mask.needsCpuUsage()) {
            String cpuOutput = between(
                    freqOutput, "__PROC_STAT__\n", "__CPU_FREQ__"
            ).trim();
            if (!cpuOutput.isEmpty()) {
                cpuUsageTracker.parseInto(cpuOutput, sample.cpu);
            }
        }

        if (mask.needsCpuFrequency()) {
            String cpuFreqRaw = between(freqOutput, "__CPU_FREQ__\n", "__GPU_FREQ_BLOCK__").trim();
            parseCpuFrequencies(cpuFreqRaw, sample.cpuFreqMHz);
        }

        if (mask.needsGpuFrequency()) {
            String gpuFreqBlock = between(
                    freqOutput, "__GPU_FREQ_BLOCK__\n", "__GPU_LOAD_BLOCK__"
            ).trim();
            String gpuFreqPath = gpuFrequencyPath(gpuFreqBlock);
            sample.gpuFreqMHz = parseGpuFrequencyMHz(
                    gpuFreqBlock, gpuFreqPath);
            if (!gpuFreqPath.equals("none") && !gpuFreqPath.isEmpty()) {
                cachedGpuFreqPath = validateSysfsPath(gpuFreqPath);
            }
        }

        if (mask.needsGpuUsage()) {
            String gpuLoadBlock = between(
                    freqOutput, "__GPU_LOAD_BLOCK__\n", "__THERMAL_BLOCK__").trim();
            GpuLoadReading selectedGpuLoad = selectGpuLoad(gpuLoadBlock);

            sample.gpuLoadPercent = -1;

            if (selectedGpuLoad != null) {
                String validatedPath = validateSysfsPath(selectedGpuLoad.path);
                if (!validatedPath.isEmpty()) {
                    sample.gpuLoadPercent = selectedGpuLoad.percent;
                    cachedGpuLoadPath = validatedPath;
                }
            }
        }

        if (mask.needsThermalSysfs()) {
            applyThermalReading(freqOutput, sample, readMask);
        }
        if (mask.needsCoolingSysfs()) {
            applyCoolingReadingCached(!readMask.needsCoolingSysfs() ? "__SKIP__" :
                    between(freqOutput, "__COOLING_BLOCK__\n", "__MALI_BLOCK__"), sample);
        }

        if (mask.needsGpuSysfs()) {
            String maliBlock = between(freqOutput, "__MALI_BLOCK__\n", "__END__").trim();
            if (!maliBlock.isEmpty()) {
                cachedMaliPath = maliBlock.equals("none")
                        ? ""
                        : validateSysfsPath(maliBlock);
            }
            maliSearchCompleted = true;
        }
    }

    private WirelessAdbForegroundPolicy wadbForegroundPolicy(int owner) {
        return new WirelessAdbForegroundPolicy(
                appSettings.getBoolean(ExperimentalForegroundTransport.PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED),
                appSettings.getBoolean(StructuredForegroundQuery.PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED),
                appSettings.getBoolean(StructuredForegroundQuery.EVENT_PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED),
                appSettings.getBoolean(StructuredForegroundQuery.EAGER_PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED),
                android.os.Build.VERSION.SDK_INT, OverlayMetricsStore.isCurrentGeneration(owner));
    }

    @androidx.annotation.RequiresApi(30)
    private void requestWadbEager(Object token, OverlayMetricsStore.DisplayScope scope) {
        if (scope != foregroundScope || scope != OverlayMetricsStore.displayScope() || hydraPreferred()) return;
        final long epoch = eagerModeGeneration;
        final int owner = eagerOwnerGeneration;
        final long requested = android.os.SystemClock.elapsedRealtime();
        if (!eagerCurrent("WADB", epoch, owner)) return;
        eagerForeground.signal(() -> {
            if (scope != foregroundScope || scope != OverlayMetricsStore.displayScope()
                    || !eagerCurrent("WADB", epoch, owner)
                    || android.os.SystemClock.elapsedRealtime() - requested > 3000)
                return true;
            return refreshWadbForeground(0, -1, token, epoch, owner);
        });
    }

    @androidx.annotation.RequiresApi(30)
    private void refreshWadbForeground(long interval, long generation) {
        refreshWadbForeground(interval, generation, null, 0, 0);
    }

    @androidx.annotation.RequiresApi(30)
    private boolean refreshWadbForeground(long interval, long generation, Object eventToken,
                                          long epoch, int eventOwner) {
        WirelessAdbBackend backend = wadb;
        final Object token = backend == null ? null : backend.readyToken();
        final boolean eager = eventToken != null;
        if (token == null || (eager && token != eventToken)) return true;
        if (!foregroundLookupLock.tryLock()) return false;
        try {
            if (generation >= 0 && !isFpsWorkerCurrent(fpsRunning, generation, fpsGeneration)) return true;
            final int owner = eagerOwnerGeneration;
            final OverlayMetricsStore.DisplayScope scope = foregroundScope;
            final ScreenSamplingState.Snapshot screen = screenSampling.snapshot();
            if (screen.suspended || (owner != 0 && !OverlayMetricsStore.isCurrentGeneration(owner))
                    || (eager && !eagerCurrent("WADB", epoch, eventOwner))) return true;
            long now = android.os.SystemClock.elapsedRealtime();
            WirelessAdbForegroundPolicy policy = wadbForegroundPolicy(owner);
            final long lookupEpoch = eagerModeGeneration;
            // Safe to evaluate on the serial transport lane: no engine monitor
            // or foreground lock acquisition. Never cancel a running wire reply.
            final java.util.function.BooleanSupplier current = () ->
                    backend.readyToken() == token && screenSampling.accepts(screen)
                    && "WADB".equals(lastSamplingMode) && owner == eagerOwnerGeneration
                    && lookupEpoch == eagerModeGeneration
                    && scope == OverlayMetricsStore.displayScope()
                    && (owner == 0 || OverlayMetricsStore.isCurrentGeneration(owner))
                    && (generation < 0 || isFpsWorkerCurrent(fpsRunning, generation, fpsGeneration))
                    && policy.flags() == wadbForegroundPolicy(owner).flags()
                    && (!eager || eagerCurrent("WADB", epoch, eventOwner));
            if (!current.getAsBoolean()) return true;
            if(useHydraForeground("WADB",token,scope,owner,screen,()->{
                backend.taskNotifications(token,null);
                readWadbForegroundCurrent(backend,token,current,channel->{channel.configureForeground(false);return "";});
                wadbForegroundToken=null;wadbForegroundFlags=-1;wadbForegroundScope=null;
                return current.getAsBoolean();
            }))return true;
            boolean changedPolicy = wadbForegroundToken != token || wadbForegroundFlags != policy.flags()
                    || wadbForegroundScope != scope;
            // A missed event or a stale resumed task must not trap an overlay
            // in an auto-hidden profile, even with its FPS worker parked.
            boolean hiddenRecovery = !eager && eagerOverlayActive && profileLookupRequired
                    && ForegroundLookupPolicy.hiddenRecoveryDue(
                        OverlayProfileStore.resolveForeground(context, OverlayProfileStore.currentPackage()).hidden,
                        lastHiddenRecoveryMs, now);
            if (scope.id >= 0) {
                // Global task events are hints only. Every read and fallback
                // resolves the selected display; never accept phone focus here.
                if (eager && (changedPolicy || !policy.eager)) return true;
                if (changedPolicy) {
                    backend.taskNotifications(token, null);
                    readWadbForegroundCurrent(backend, token, current, channel -> {
                        channel.configureForeground(false);
                        channel.configureForeground(policy.events);
                        return "";
                    });
                    wadbForegroundScope = scope;
                    wadbForegroundToken = token;
                    wadbForegroundFlags = policy.flags();
                    wadbStructuredForeground.invalidate();
                    wadbDirectForeground.invalidate();
                } else if (!eager && !hiddenRecovery && !foregroundDue(now, interval)) {
                    backend.taskNotifications(token, policy.eager ? () -> requestWadbEager(token, scope) : null);
                    return true;
                } else if (!eager && lastForegroundAttemptMs > 0 && now - lastForegroundAttemptMs < 400) {
                    return true;
                }
                if (!eager) lastForegroundAttemptMs = now;
                if (hiddenRecovery) lastHiddenRecoveryMs = now;
                String pkg = "";
                if (hiddenRecovery && policy.direct)
                    pkg = readWadbForegroundCurrent(backend, token, current,
                            c -> c.displayForeground(scope.id, true));
                if (!ForegroundLookupPolicy.realApp(pkg) && policy.structured)
                    pkg = readWadbForegroundCurrent(backend, token, current,
                            c -> c.foregroundForDisplay(scope.id, policy,
                                    changedPolicy || eager || hiddenRecovery, eager));
                // Events do not run expensive window dumps. Regular safety
                // polling handles unsupported listeners and unknown focus.
                if (!eager && !ForegroundLookupPolicy.realApp(pkg))
                    pkg = readWadbForegroundCurrent(backend, token, current,
                            c -> c.displayForeground(scope.id, true));
                if (!current.getAsBoolean()) return true;
                backend.taskNotifications(token, policy.eager ? () -> requestWadbEager(token, scope) : null);
                hydraForeground.localRead(pkg,scope.id);
                if (!ForegroundLookupPolicy.realApp(pkg)) return true;
                boolean changed;
                synchronized (this) {
                    if (!current.getAsBoolean()) return true;
                    changed = !pkg.equals(cachedForegroundPackage);
                    cachedForegroundPackage = pkg;
                    lastForegroundCheckMs = android.os.SystemClock.elapsedRealtime();
                    if (!eager) lastRegularForegroundCheckMs = lastForegroundCheckMs;
                    setFpsPackage(pkg);
                }
                if (!eagerOverlayActive && (eager || changed || recordingRetryDue()) && current.getAsBoolean())
                    OverlayMetricsStore.recordingTask(owner, scope, pkg);
                if (eagerOverlayActive && owner != 0 && current.getAsBoolean()) {
                    OverlayMetricsStore.publishDisplayForeground(owner, scope, pkg);
                    if (changed) updateFpsDemandForForeground("WADB", owner);
                }
                if (timingEnabled && changed)
                    android.util.Log.i("OnyxBinderFG", "WADB display=" + scope.id + " pkg=" + pkg
                            + " source=" + (eager ? "scoped-event" : "scoped-regular"));
                return true;
            }
            if (eager && (changedPolicy || !policy.eager)) return true;
            if (!eager) {
                backend.taskNotifications(token, policy.eager ? () -> requestWadbEager(token, scope) : null);
                if (!changedPolicy && !hiddenRecovery && !foregroundDue(now, interval)) return true;
                if (!changedPolicy && lastForegroundAttemptMs > 0 && now - lastForegroundAttemptMs < 400)
                    return true;
            }
            if (changedPolicy) {
                backend.taskNotifications(token, null);
                final boolean scopeChanged = wadbForegroundScope != scope;
                readWadbForegroundCurrent(backend, token, current, channel -> {
                    if (scopeChanged) channel.configureForeground(false);
                    channel.configureForeground(policy.events);
                    return "";
                });
                wadbForegroundToken = token;
                wadbForegroundFlags = policy.flags();
                wadbForegroundScope = scope;
                wadbStructuredForeground.invalidate();
                wadbDirectForeground.invalidate();
                if (timingEnabled) android.util.Log.d("OnyxWadbFps", "foreground settings direct="
                        + policy.direct + " structured=" + policy.structured
                        + " events=" + policy.events + " eager=" + policy.eager);
            }
            lastForegroundAttemptMs = now;
            final String[] source = {eager ? "eager-event" : "structured"};
            final String[] freshTask = {""};
            final ExperimentalForegroundTransport.HandoffProof sharedProof =
                    eager ? null : backend.foregroundProofs(token, policy.flags());
            // No proof shortcut for a hidden overlay, compatibility toggles,
            // or ordinary steady-owner checks. A fresh task and fresh window
            // must agree during a new owner setup.
            final boolean handoffEligible = changedPolicy && policy.direct && policy.structured
                    && !hiddenRecovery
                    && !OverlayProfileStore.resolveForeground(context, OverlayProfileStore.currentPackage()).hidden;
            final ExperimentalForegroundTransport.HandoffProof windowProof = sharedProof == null
                    ? null : new ExperimentalForegroundTransport.HandoffProof() {
                @Override public boolean reuse(String candidate, long checkedAt) {
                    if (!current.getAsBoolean()) throw new ExperimentalForegroundTransport.Obsolete();
                    if (!handoffEligible || !ForegroundLookupPolicy.realApp(candidate)
                            || !candidate.equals(freshTask[0])
                            || backend.readyToken() != token
                            || policy.flags() != wadbForegroundPolicy(owner).flags()
                            || !screenSampling.accepts(screen)) return false;
                    boolean reused = sharedProof.reuse(candidate, android.os.SystemClock.elapsedRealtime());
                    if (reused && timingEnabled)
                        android.util.Log.d("OnyxWadbFps", "foreground handoff proof reused owner=" + owner
                                + " pkg=" + candidate);
                    return reused;
                }
                @Override public void verified(String candidate, long checkedAt) {
                    if (!current.getAsBoolean()) throw new ExperimentalForegroundTransport.Obsolete();
                    sharedProof.verified(candidate, checkedAt);
                }
                @Override public void invalidate() {
                    if (!current.getAsBoolean()) throw new ExperimentalForegroundTransport.Obsolete();
                    sharedProof.invalidate();
                }
            };
            ExperimentalForegroundTransport.Read legacy = () -> {
                source[0] = "legacy";
                return WirelessAdbForegroundPolicy.candidate(timedRead("OnyxFgPerf", "WADB/dumpsys",
                        () -> readWadbForegroundCurrent(backend, token, current, WirelessAdbHelperChannel::foregroundLegacy)));
            };
            ExperimentalForegroundTransport.Read direct = () -> {
                source[0] = "direct-window";
                return WirelessAdbForegroundPolicy.candidate(timedRead("OnyxFgPerf", "WADB/binder-dump",
                        () -> readWadbForegroundCurrent(backend, token, current, WirelessAdbHelperChannel::foregroundFallback)));
            };
            ExperimentalForegroundTransport.Read structured = () -> {
                source[0] = eager ? "eager-event" : "structured";
                String result = WirelessAdbForegroundPolicy.candidate(timedRead("OnyxFgPerf", "WADB/structured-roundtrip",
                        () -> readWadbForegroundCurrent(backend, token, current, c -> c.foreground(policy, changedPolicy || eager))));
                if (changedPolicy && !eager) freshTask[0] = result;
                return result;
            };
            ExperimentalForegroundTransport.Read fresh = () -> {
                source[0] = eager ? "eager-event-fresh" : "structured-fresh";
                String result = WirelessAdbForegroundPolicy.candidate(timedRead("OnyxFgPerf", "WADB/forced-task-roundtrip",
                        () -> readWadbForegroundCurrent(backend, token, current, c -> c.foreground(policy, true))));
                if (!eager) freshTask[0] = result;
                return result;
            };
            String pkg;
            if (hiddenRecovery) {
                if (sharedProof != null) sharedProof.invalidate();
                lastHiddenRecoveryMs = now;
                pkg = policy.recoverHidden(direct, fresh, legacy);
                if (timingEnabled) android.util.Log.d("OnyxOverlayVisibility",
                        "WADB hidden recovery: " + (ForegroundLookupPolicy.realApp(pkg) ? pkg : "unknown"));
                // Revalidate the cached task after an independent observation.
                if (ForegroundLookupPolicy.realApp(pkg) && !pkg.equals(cachedForegroundPackage))
                    wadbStructuredForeground.invalidate();
            } else if (eager) {
                pkg = wadbStructuredForeground.readEager(true, token, now, structured);
                if (!ForegroundLookupPolicy.realApp(pkg) && policy.direct
                        && OverlayProfileStore.resolveForeground(context, OverlayProfileStore.currentPackage()).hidden) {
                    pkg = wadbStructuredForeground.verifyFromEvent(token, now, fresh, direct);
                }
                // Never run expensive dumpsys on an event callback. Regular verification
                // remains responsible for fallback and recovery.
            } else {
                pkg = wadbStructuredForeground.read(policy.structured, token, now, structured, fresh,
                        () -> wadbDirectForeground.read(policy.direct, token, now, direct, direct, legacy,
                                windowProof));
            }
            if (!current.getAsBoolean()) throw new ExperimentalForegroundTransport.Obsolete();
            if (!eager) backend.taskNotifications(token,
                    policy.eager ? () -> requestWadbEager(token, scope) : null);
            if (timingEnabled && (wadbForegroundLogAt < 0 || now - wadbForegroundLogAt >= 3000
                    || (ForegroundLookupPolicy.realApp(pkg) && !pkg.equals(cachedForegroundPackage)))) {
                wadbForegroundLogAt = now;
                android.util.Log.d("OnyxWadbFps", "foreground source=" + source[0] + " pkg="
                        + (ForegroundLookupPolicy.realApp(pkg) ? pkg : "(unavailable)")
                        + " owner=" + owner + " scope=" + scope.id);
            }
            hydraForeground.localRead(pkg,scope.id);
            if (!ForegroundLookupPolicy.realApp(pkg)) return true;
            boolean changed;
            synchronized (this) {
                if (!current.getAsBoolean()) return true;
                changed = !pkg.equals(cachedForegroundPackage);
                cachedForegroundPackage = pkg;
                lastForegroundCheckMs = android.os.SystemClock.elapsedRealtime();
                if (!eager) lastRegularForegroundCheckMs = lastForegroundCheckMs;
                setFpsPackage(pkg);
            }
            if (!eagerOverlayActive && (eager || changed || recordingRetryDue()) && screenSampling.accepts(screen))
                OverlayMetricsStore.recordingTask(owner, scope, pkg);
            if (eagerOverlayActive && owner != 0 && screenSampling.accepts(screen)) {
                OverlayMetricsStore.publishDisplayForeground(owner, scope, pkg);
                if (changed) updateFpsDemandForForeground("WADB", owner);
            }
        } catch (ExperimentalForegroundTransport.Obsolete obsolete) {
            if (timingEnabled) android.util.Log.d("OnyxWadbFps", "foreground obsolete request skipped");
        } catch (Exception ignored) {
            if (ignored instanceof InterruptedException) Thread.currentThread().interrupt();
            else if (timingEnabled) android.util.Log.d("OnyxWadbFps", "foreground failure=" + ignored.getClass().getSimpleName());
        } finally { foregroundLookupLock.unlock(); }
        return true;
    }

    @androidx.annotation.RequiresApi(30)
    private String readWadbForegroundCurrent(WirelessAdbBackend backend, Object token,
            java.util.function.BooleanSupplier current, WirelessAdbBackend.Read<String> request)
            throws Exception {
        try {
            return backend.read(token, current, request);
        } catch (InterruptedException interrupted) {
            throw interrupted;
        } catch (Exception failure) {
            // Cancellation is outside the protocol request. Genuine wire
            // failures still retire the physical connection in the backend.
            if (failure instanceof ObsoleteFpsProbeException || !current.getAsBoolean())
                throw new ExperimentalForegroundTransport.Obsolete();
            throw failure;
        }
    }

    @androidx.annotation.RequiresApi(30)
    private Sample readWadbSample(boolean recording, int owner, ScreenSamplingState.Snapshot screen) {
        Sample sample = readAndroidSample(recording);
        if (sample == null) return null;
        WirelessAdbBackend backend = wadb;
        final Object token = lastWadbSampleToken;
        if (backend == null || token == null || backend.readyToken() != token) return sample;
        java.util.Arrays.fill(sample.cpu, -1);
        java.util.Arrays.fill(sample.cpuFreqMHz, -1);
        sample.gpuFreqMHz = sample.gpuLoadPercent = -1;
        try {
            MetricMask mask = activeMask;
            HardwarePathProfile profile = profileFor("WADB");
            MetricMask readMask = sysfsReadMask(mask);
            String oldFreq = cachedGpuFreqPath, oldLoad = cachedGpuLoadPath;
            final long now = android.os.SystemClock.elapsedRealtime();
            final WirelessAdbHelperChannel scan = profile == null
                    ? WirelessAdbBackend.scanChannel(context) : null;
            final boolean broadDiscovery = scan != null && scan.supportsGpuDiscovery();
            String raw;
            if (profile != null) {
                shizukuGpuDiscovery.reset();
                String spec = specFor(profile, readMask);
                raw = ProfiledReadSpec.EMPTY.equals(spec) ? emptyProfiledReply()
                        : backend.profiledMetrics(token, spec);
            } else {
                final int gpuBits = readMask.bits & (MetricMask.GPU_FREQUENCY | MetricMask.GPU_USAGE);
                if (broadDiscovery) {
                    final int scanProfile = profileGeneration;
                    final java.util.function.BooleanSupplier current = () ->
                            screenSampling.accepts(screen) && backend.readyToken() == token
                            && hardwareProfiles.generation() == scanProfile
                            && (owner == 0 || OverlayMetricsStore.isCurrentGeneration(owner))
                            && WirelessAdbBackend.scanChannel(context) == scan;
                    final int missingBefore = missingGpuBits(gpuBits, cachedGpuFreqPath, cachedGpuLoadPath);
                    if (owner == 0) {
                        // Explicit one-shot checks can use the bounded scan lane
                        // synchronously, but never steal a live owner's lease.
                        shizukuGpuDiscovery.reset();
                        if (missingBefore != 0 && current.getAsBoolean()
                                && (lastGpuScanMs == 0 || now - lastGpuScanMs >= 15000)) {
                            lastGpuScanMs = now;
                            try {
                                String discovered = WirelessAdbBackend.scanRead(context, scan,
                                        WadbOfflineMain.gpuScanCommand(missingBefore));
                                if (current.getAsBoolean()) applyGpuDiscovery(discovered, readMask);
                            } catch (InterruptedException interrupted) { throw interrupted; }
                            catch (Exception unavailable) { /* Optional discovery failure. */ }
                        }
                    } else {
                        // Same scoped, single-flight discovery policy as Shizuku.
                        // Results are hints; never publish the scan's old readings.
                        shizukuGpuDiscovery.scope(token, screen, owner, scanProfile, gpuBits);
                        String discovered = shizukuGpuDiscovery.take();
                        if (current.getAsBoolean()) {
                            applyGpuDiscovery(discovered, readMask);
                            int missing = missingGpuBits(gpuBits, cachedGpuFreqPath, cachedGpuLoadPath);
                            if (missing != missingBefore) shizukuGpuDiscovery.noteProgress();
                            if (missing != 0) {
                                final String command = WadbOfflineMain.gpuScanCommand(missing);
                                final boolean diagnostic = timingEnabled;
                                shizukuGpuDiscovery.start(now, () -> {
                                    if (!current.getAsBoolean()) return null;
                                    long started = android.os.SystemClock.elapsedRealtime();
                                    try {
                                        return WirelessAdbBackend.scanGpuDiscovery(
                                                context, scan, command, scanProfile);
                                    } finally {
                                        if (diagnostic) android.util.Log.d("OnyxWadbPerf",
                                                "GPU discovery off sampler durationMs="
                                                + (android.os.SystemClock.elapsedRealtime() - started));
                                    }
                                });
                            }
                        }
                    }
                    oldFreq = cachedGpuFreqPath;
                    oldLoad = cachedGpuLoadPath;
                } else {
                    // A retained older helper or legacy transport has no new
                    // discovery capability. Keep the bounded fallback working.
                    shizukuGpuDiscovery.reset();
                }
                final String freqPath = broadDiscovery ? cachedGpuFreqPath
                        : gpuFreqRecovery.candidate(now, readMask.needsGpuFrequency(), oldFreq, WADB_FREQ_PATHS);
                final String loadPath = broadDiscovery ? cachedGpuLoadPath
                        : gpuLoadRecovery.candidate(now, readMask.needsGpuUsage(), oldLoad, WADB_LOAD_PATHS);
                raw = readMask.needsSysfsMetrics()
                        ? backend.metrics(token, freqPath, loadPath, readMask.bits)
                        : emptyProfiledReply();
            }
            if (raw != null && raw.contains("__END__")) {
                applySysfsMetrics(raw, sample, readMask);
                if (profile == null) {
                    cachedGpuFreqPath = gpuFreqRecovery.afterRead(readMask.needsGpuFrequency(),
                            oldFreq, cachedGpuFreqPath, sample.gpuFreqMHz > 0);
                    cachedGpuLoadPath = gpuLoadRecovery.afterRead(readMask.needsGpuUsage(),
                            oldLoad, cachedGpuLoadPath, sample.gpuLoadPercent >= 0);
                    if (broadDiscovery && ((!oldFreq.isEmpty() && cachedGpuFreqPath.isEmpty())
                            || (!oldLoad.isEmpty() && cachedGpuLoadPath.isEmpty()))) {
                        WirelessAdbBackend.invalidateGpuDiscovery(scan);
                        if (owner != 0) shizukuGpuDiscovery.retrySoon();
                        else lastGpuScanMs = 0;
                    }
                }
            }
            if (needsApp(recording)) refreshWadbForeground(ACTIVE_FOREGROUND_REFRESH_MS, -1);
            if (backend.readyToken() != token) {
                clearFps(sample);
                return sample;
            }
            sample.app = cachedForegroundPackage.isEmpty() ? "Unknown" : cachedForegroundPackage;
            applyCachedRootFps(sample);
            if (recording && timingEnabled && sample.droppedFrameGaps > 0)
                android.util.Log.d("OnyxWadbFps", "recorded capture gaps=" + sample.droppedFrameGaps);
        } catch (Exception failure) {
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            clearFps(sample);
        }
        return sample;
    }

    @androidx.annotation.RequiresApi(30)
    private FpsDetector.Shell wadbFpsShell(long generation, Object token,
                                            OverlayMetricsStore.DisplayScope scope) {
        final WirelessAdbBackend backend = wadb;
        final FpsProbeStats stats = new FpsProbeStats();
        final ExperimentalLatencyTransport latency = new ExperimentalLatencyTransport(
                message -> logBinderFps("WADB", generation, message));
        latency.setStats(stats);
        final ExperimentalCounterTransport counter = new ExperimentalCounterTransport(
                android.os.SystemClock::elapsedRealtime, stats,
                message -> logBinderFps("WADB", generation, message));
        return new FpsDetector.Shell() {
            @Override public FpsProbeStats probeStats() { return stats; }
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public boolean fastStartupRecovery() { return true; }
            @Override public String gfxInfo(String pkg) throws Exception {
                return readCurrent(c -> c.gfxInfo(pkg));
            }
            @Override public String surfaceFlingerDump() { return ""; } // compact counter below
            @Override public String renderingHierarchy() throws Exception {
                return readCurrent(WirelessAdbHelperChannel::renderingHierarchy);
            }

            // Used only by the child-surface fallback on a single-display phone.
            // Multi-display adapters use their own verified composition snapshot.
            private int childStack = -1;
            private long childStackAt = -1;
            @Override public String renderingChildComposition() throws Exception {
                if (scope.id >= 0 || !probeCurrent()) return "";
                long now = android.os.SystemClock.elapsedRealtime();
                if (childStackAt < 0 || now - childStackAt >= (childStack < 0 ? 2000 : 10000)) {
                    childStackAt = now;
                    childStack = -1;
                    String value = readCurrent(c -> c.displayLayerStack(android.view.Display.DEFAULT_DISPLAY));
                    if (!probeCurrent() || !WadbDisplayCommand.validId(value)) return "";
                    childStack = Integer.parseInt(value);
                }
                if (childStack < 0 || !probeCurrent()) return "";
                final int stack = childStack;
                String value = readCurrent(c -> c.displayComposition(stack, directBinderFpsEnabled()));
                if (!probeCurrent()) return "";
                if (DisplayComposition.failed(value) || value.isEmpty()) {
                    childStack = -1;
                    childStackAt = android.os.SystemClock.elapsedRealtime();
                    return "";
                }
                return value;
            }
            private long lastLayerLog = -1, lastLatencyLog = -1;
            private String probePackage = "";
            private long probePackageEpoch;
            {
                if (scope.id < 0) {
                    WadbFpsProofCache.Access proofs = backend.fpsProofs(token, this::probeCurrent);
                    latency.setHandoffProofs(proofs);
                    counter.setHandoffProofs(proofs);
                }
            }
            @Override public void beginProbe(String pkg) {
                probePackage = pkg;
                probePackageEpoch = fpsPackageEpoch;
            }
            @Override public boolean probeCurrent() {
                return isFpsWorkerCurrent(fpsRunning, generation, fpsGeneration)
                        && "WADB".equals(lastSamplingMode)
                        && probePackage.equals(fpsPackage)
                        && probePackageEpoch == fpsPackageEpoch
                        && scope == foregroundScope && scope == OverlayMetricsStore.displayScope()
                        && backend.readyToken() == token;
            }
            private <T> T readCurrent(WirelessAdbBackend.Read<T> request) throws Exception {
                try {
                    return backend.read(token, this::probeCurrent, request);
                } catch (InterruptedException interrupted) {
                    throw interrupted;
                } catch (Exception failure) {
                    // A retired ticket can also surface as an IOException.
                    // The backend handles genuine protocol failures separately.
                    if (failure instanceof ObsoleteFpsProbeException || !probeCurrent()) {
                        stats.add(FpsProbeStats.Event.OBSOLETE_REQUEST);
                        throw new ObsoleteFpsProbeException();
                    }
                    throw failure;
                }
            }
            private void reportLayers(String source, String raw) {
                long now = android.os.SystemClock.elapsedRealtime();
                if (timingEnabled && (lastLayerLog < 0 || now - lastLayerLog >= 3000)) {
                    lastLayerLog = now;
                    int matches = 0, lines = 0;
                    if (raw != null && !raw.isEmpty()) {
                        for (String line : raw.split("\n")) {
                            lines++;
                            if (!probePackage.isEmpty() && line.contains(probePackage)) matches++;
                        }
                    }
                    android.util.Log.d("OnyxWadbFps", "layers source=" + source
                            + " pkg=" + probePackage + " count=" + lines + " matching=" + matches);
                }
            }
            @Override public String surfaceFlingerLayers() throws Exception {
                if (directBinderFpsEnabled()) {
                    String direct = readCurrent(WirelessAdbHelperChannel::layers);
                    if (direct != null && !direct.trim().isEmpty()
                            && !direct.contains(ExperimentalLatencyTransport.ERROR_PREFIX)
                            && !direct.toLowerCase(java.util.Locale.ROOT).contains("permission denial")) {
                        reportLayers("direct", direct);
                        return direct;
                    }
                }
                String legacy = readCurrent(WirelessAdbHelperChannel::legacyLayers);
                reportLayers("legacy", legacy);
                return legacy;
            }
            @Override public String surfaceFlingerLatency(String layer) throws Exception {
                latency.setRecordingEpoch(frameCaptureEpoch);
                String raw = latency.read(directBinderFpsEnabled(),
                        !frameCaptureActive && !frameCaptureRequested, layer,
                        () -> timedRead("OnyxFpsPerf", "WADB/binder-latency",
                                () -> readCurrent(c -> c.latency(layer))),
                        () -> timedRead("OnyxFpsPerf", "WADB/dumpsys-latency",
                                () -> readCurrent(c -> c.legacyLatency(layer))));
                long now = android.os.SystemClock.elapsedRealtime();
                if (timingEnabled && (lastLatencyLog < 0 || now - lastLatencyLog >= 3000)) {
                    lastLatencyLog = now;
                    LatencyTimestampBuffer buffer = new LatencyTimestampBuffer();
                    buffer.parse(raw == null ? "" : raw);
                    android.util.Log.d("OnyxWadbFps", "latency pkg=" + probePackage
                            + " chars=" + (raw == null ? 0 : raw.length())
                            + " presents=" + buffer.size + " refreshMs=" + buffer.refreshPeriodMs);
                }
                return raw;
            }
            @Override public SfCounterReading surfaceFlingerCounter(String pkg) throws Exception {
                return counter.read(directBinderFpsEnabled(), pkg,
                        () -> !frameCaptureActive && !frameCaptureRequested,
                        () -> counterForegroundTransition(pkg),
                        () -> SfCounterReading.decodeDirect(readCurrent(c -> c.counter(pkg)), pkg),
                        () -> SfCounterReading.decode(readCurrent(c -> c.legacyCounter(pkg)), pkg));
            }
            @Override public String surfaceFlingerTimeStatsDump() throws Exception {
                return readCurrent(WirelessAdbHelperChannel::timeStats);
            }
        };
    }

    // Import only validated path hints, never readings from an old scan.
    // The normal sample reads every value again from the current service.
    static int missingGpuBits(int requested, String freq, String load) {
        return requested & ((freq.isEmpty() ? MetricMask.GPU_FREQUENCY : 0)
                | (load.isEmpty() ? MetricMask.GPU_USAGE : 0));
    }

    private void applyGpuDiscovery(String reply, MetricMask mask) {
        if (reply == null || !reply.contains("__END__")) return;
        if (mask.needsGpuFrequency() && cachedGpuFreqPath.isEmpty()) {
            String block = between(reply, "__GPU_FREQ_BLOCK__\n", "__GPU_LOAD_BLOCK__").trim();
            String path = gpuFrequencyPath(block);
            if (!path.isEmpty() && parseGpuFrequencyMHz(block, path) > 0)
                cachedGpuFreqPath = validateSysfsPath(path);
        }
        if (mask.needsGpuUsage() && cachedGpuLoadPath.isEmpty()) {
            GpuLoadReading candidate = selectGpuLoad(
                    between(reply, "__GPU_LOAD_BLOCK__\n", "__THERMAL_BLOCK__"));
            if (candidate != null) cachedGpuLoadPath = validateSysfsPath(candidate.path);
        }
        if (cachedMaliPath.isEmpty())
            cachedMaliPath = validateSysfsPath(
                    between(reply, "__MALI_BLOCK__\n", "__END__").trim());
    }

    private Sample readShizukuSample(boolean recording, int owner,
                                     ScreenSamplingState.Snapshot screen) {
        long tStart = android.os.SystemClock.elapsedRealtime();
        Sample sample = readAndroidSample(recording);
        if (sample == null) return null;

        IOnyxUserService service = shizukuService;
        if (service == null || !service.asBinder().pingBinder()) {
            if (service != null) clearShizukuServiceIfCurrent(service);
            clearFps(sample);
            fpsDetector.reset();
            setFpsPackage("");
            clearLiveFps();
            sample.accessMode = "ANDROID";
            return sample;
        }

        try {
            long now = android.os.SystemClock.elapsedRealtime();

            try {
                java.util.Arrays.fill(sample.cpu, -1);
                java.util.Arrays.fill(sample.cpuFreqMHz, -1);
                sample.gpuFreqMHz = -1;
                sample.gpuLoadPercent = -1;

                MetricMask mask = activeMask;
                HardwarePathProfile profile = profileFor("SHIZUKU");
                MetricMask readMask = sysfsReadMask(mask);
                String shizukuSpec = profile != null ? specFor(profile, readMask) : null;
                String oldFreq = cachedGpuFreqPath, oldLoad = cachedGpuLoadPath;
                String freqOutput;
                if (profile != null) {
                    shizukuGpuDiscovery.reset();
                    freqOutput = ProfiledReadSpec.EMPTY.equals(shizukuSpec)
                            ? emptyProfiledReply()
                            : service.readMetricsProfiled(shizukuSpec);
                } else {
                    final int gpuBits = readMask.bits & (MetricMask.GPU_FREQUENCY | MetricMask.GPU_USAGE);
                    boolean discoverGpu = false;
                    if (owner == 0) {
                        // Explicit capability checks have no live sample lease.
                        shizukuGpuDiscovery.reset();
                        boolean missing = (mask.needsGpuFrequency() && cachedGpuFreqPath.isEmpty())
                                || (mask.needsGpuUsage() && cachedGpuLoadPath.isEmpty());
                        discoverGpu = gpuBits != 0 && (!maliSearchCompleted
                                || (missing && (lastGpuScanMs == 0 || now - lastGpuScanMs >= 15_000)));
                        if (discoverGpu && missing) lastGpuScanMs = now;
                    } else {
                        shizukuGpuDiscovery.scopePreservingRetry(service, screen, owner, profileGeneration, gpuBits);
                        String discovered = shizukuGpuDiscovery.take();
                        if (screenSampling.accepts(screen) && OverlayMetricsStore.isCurrentGeneration(owner)
                                && service == shizukuService && hardwareProfiles.generation() == profileGeneration) {
                            applyGpuDiscovery(discovered, readMask);
                            if ((!cachedGpuFreqPath.isEmpty() && oldFreq.isEmpty())
                                    || (!cachedGpuLoadPath.isEmpty() && oldLoad.isEmpty()))
                                shizukuGpuDiscovery.noteProgress();
                        }
                        final int searchBits = missingGpuBits(gpuBits, cachedGpuFreqPath, cachedGpuLoadPath);
                        if (searchBits != 0 && screenSampling.accepts(screen)
                                && OverlayMetricsStore.isCurrentGeneration(owner)
                                && service == shizukuService) {
                            final String freq = cachedGpuFreqPath, load = cachedGpuLoadPath, mali = cachedMaliPath;
                            final boolean diagnostic = timingEnabled;
                            shizukuGpuDiscovery.start(now, () -> {
                                long started = android.os.SystemClock.elapsedRealtime();
                                try {
                                    return service.readMetrics(freq, load, mali, true, searchBits);
                                } finally {
                                    if (diagnostic) android.util.Log.d("OnyxShizukuPerf",
                                            "GPU discovery off sampler durationMs="
                                            + (android.os.SystemClock.elapsedRealtime() - started));
                                }
                            });
                        }
                    }
                    oldFreq = cachedGpuFreqPath;
                    oldLoad = cachedGpuLoadPath;
                    freqOutput = !readMask.needsSysfsMetrics()
                            ? emptyProfiledReply()
                            : service.readMetrics(
                            cachedGpuFreqPath, cachedGpuLoadPath, cachedMaliPath,
                            discoverGpu, readMask.bits);
                }


                // A truncated response must not advance the slow-read cache or CPU baseline.
                if (freqOutput != null && freqOutput.contains("__END__")) {
                    applySysfsMetrics(freqOutput, sample, readMask);
                    if (profile == null) {
                        cachedGpuFreqPath = gpuFreqRecovery.afterRead(readMask.needsGpuFrequency(),
                                oldFreq, cachedGpuFreqPath, sample.gpuFreqMHz > 0);
                        cachedGpuLoadPath = gpuLoadRecovery.afterRead(readMask.needsGpuUsage(),
                                oldLoad, cachedGpuLoadPath, sample.gpuLoadPercent >= 0);
                        if ((!oldFreq.isEmpty() && cachedGpuFreqPath.isEmpty())
                                || (!oldLoad.isEmpty() && cachedGpuLoadPath.isEmpty())) {
                            if (owner != 0) shizukuGpuDiscovery.retrySoon();
                            else lastGpuScanMs = 0;
                        }
                    }
                }
            } catch (android.os.RemoteException dead) {
                clearShizukuServiceIfCurrent(service);
                clearFps(sample);
                fpsDetector.reset();
                setFpsPackage("");
                clearLiveFps();
                sample.accessMode = "ANDROID";
                return sample;
            } catch (Exception ignored) {
                // Keep metrics unavailable if the command fails
            }
            long tMetrics = android.os.SystemClock.elapsedRealtime();
            if (timingEnabled && tMetrics - tStart >= 1000)
                android.util.Log.w("OnyxShizukuPerf", "slow live metrics durationMs=" + (tMetrics - tStart));

            // Foreground package: normally kept fresh by the FPS loop, so the
            // sampling thread does not pay a dumpsys round trip (~46 ms). Only
            // look it up here on the first sample, or if the cache went stale.
            if (needsApp(recording) && foregroundDue(now, 5000)) {
                refreshForeground("SHIZUKU", null, service, 5000, -1);
            }

            long tFg = android.os.SystemClock.elapsedRealtime();
            recordShizukuPerf(tStart, tMetrics, tFg);


            String foregroundPackage = cachedForegroundPackage;
            if (!activeMask.needsFrameData()) {
                if (!foregroundPackage.isEmpty()) sample.app = foregroundPackage;
                clearFps(sample);
                return sample;
            }
            if (foregroundPackage.isEmpty()) {
                // A missing foreground is not a reason to suppress the worker
                // that obtains it. Keep retrying even when the task never changes.
                synchronized (this) {
                    setFpsPackage(cachedForegroundPackage);
                    ensureFpsLoop();
                }
                clearFps(sample);
                return sample;
            }

            synchronized (this) {
                if (eagerEnabled() && !cachedForegroundPackage.isEmpty())
                    foregroundPackage = cachedForegroundPackage;
                sample.app = foregroundPackage;
                setFpsPackage(foregroundPackage);
                ensureFpsLoop();
            }

            FpsDetector.Result r = getLatestFps();
            applyLiveFps(sample, r);
            drainFramesInto(sample, r);

        } catch (Exception e) {
            clearFps(sample);
        }
        return sample;
    }

    private Sample readAndroidSample(boolean recording) {
        try {
            if (!recording && !activeMask.needsBatterySysfs()
                    && !activeMask.has(MetricMask.BATTERY_TEMP)) {
                Sample sample = new Sample();
                sample.timeMs = Math.max(0,
                        android.os.SystemClock.elapsedRealtime() - startElapsedMs);
                sample.app = "Unknown";
                sample.fpsSource = "none";
                sample.currentMa = -1;
                sample.voltage = -1;
                sample.power = -1;
            sample.powerValid = false;
                sample.battery = -1;
                sample.temperatureC = -1;
                java.util.Arrays.fill(sample.cpu, -1);
                return sample;
            }
            BatteryStateCache.State state = sampleBatteryState;
            if (state == null) return null;

            Sample sample = new Sample();

            sample.timeMs = Math.max(0,
                    android.os.SystemClock.elapsedRealtime() - startElapsedMs);
            sample.app = "Unknown";
            sample.fps = -1;
            sample.fpsSource = "none";

            long now = android.os.SystemClock.elapsedRealtime();
            MetricMask mask = activeMask;
            int temp = mask.has(MetricMask.BATTERY_TEMP) ? state.tempTenths : -1;
            sample.temperatureC = temp >= 0 ? temp / 10.0 : -1;

            // Explicitly initialize all arrays/metrics to -1
            java.util.Arrays.fill(sample.cpu, -1);
            java.util.Arrays.fill(sample.cpuFreqMHz, -1);
            sample.gpuFreqMHz = -1;
            sample.gpuLoadPercent = -1;

            sample.battery = state.level;
            int status = state.status;
            sample.batteryStatus = status;
            sample.charging = state.charging();
            sample.voltage = state.voltageMv >= 0 ? state.voltageMv / 1000.0 : -1;
            sample.batteryUnplugged = state.unplugged;
            boolean unplugged = sample.batteryUnplugged;

            // Binder call: only when current or power is wanted, and at most once
            // per cache window. A cached "unsupported" stays unsupported.
            boolean currentValid = false;
            sample.currentMa = -1;
            if (mask.needsBatteryCurrent()) {
                int apiUnitPreference = batteryCurrent.apiConversionUnit();
                boolean fresh = currentCacheValid
                        && cachedApiUnitPreference == apiUnitPreference
                        && now - lastCurrentReadMs < BATTERY_CACHE_MS
                        && cachedCurrentUnplugged == unplugged
                        && cachedCurrentFlow == batteryFlow(status, unplugged);
                if (!fresh) {
                    BatteryManager bm = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
                    long raw = bm == null ? Long.MIN_VALUE
                            : bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);
                    cachedCurrentIsValid = BatteryReadPolicy.validCurrent(raw);
                    cachedCurrentMa = cachedCurrentIsValid
                            ? batteryCurrent.toMilliamps(raw, unplugged, batteryFlow(status, unplugged),
                                    now, sample.voltage, this::calibrationChargeCounter) : -1;
                    cachedCurrentIsValid = cachedCurrentIsValid && Double.isFinite(cachedCurrentMa);
                    if (!cachedCurrentIsValid) {
                        cachedCurrentMa = -1;
                        batteryCurrent.resetApiUnits();
                    }
                    cachedApiUnitPreference = batteryCurrent.apiConversionUnit();
                    cachedCurrentFlow = batteryFlow(status, unplugged);
                    cachedCurrentUnplugged = unplugged;
                    lastCurrentReadMs = now;
                    currentCacheValid = true;
                }
                currentValid = cachedCurrentIsValid;
                sample.currentMa = currentValid ? cachedCurrentMa : -1;
            }
            sample.currentValid = currentValid;
            setPowerWatts(sample, sample.currentMa, sample.voltage, currentValid);

            return sample;

        } catch (Exception e) {
            return null;
        }
    }

    private static final String ROOT_FOCUS_FILTER =
            " 2>/dev/null | grep -m 1 'mCurrentFocus=Window'"
                    + " | sed 's/.* u[0-9]* //; s#/.*##'";
    private static final String ROOT_FOREGROUND_SCRIPT = "dumpsys window" + ROOT_FOCUS_FILTER;
    private static final String ROOT_FOREGROUND_DISPLAYS_SCRIPT =
            "dumpsys window displays" + ROOT_FOCUS_FILTER;

    /**
     * Normally just returns the package kept fresh by the background loop, so the
     * sampling thread never waits on dumpsys. It only does the lookup itself for
     * the very first sample, or if the loop has not refreshed it for a while.
     */
    private String getForegroundAppRoot() {
        long now = android.os.SystemClock.elapsedRealtime();
        String cached = cachedForegroundPackage;

        if (!foregroundDue(now, 5000)) {
            return cached;
        }

        refreshForeground("ROOT", mainRootShell, null, 5000, -1);

        cached = cachedForegroundPackage;
        // Keep the last known app rather than flashing "Unknown".
        return cached.isEmpty() ? "Unknown" : cached;
    }

    private void refreshForegroundRootIfDue(RootShell sh, long generation, String mode) {
        refreshForeground(mode, sh, null, ACTIVE_FOREGROUND_REFRESH_MS, generation);
    }

    private void refreshForegroundShizukuIfDue(IOnyxUserService service, long generation, String mode) {
        refreshForeground(mode, null, service, ACTIVE_FOREGROUND_REFRESH_MS, generation);
    }

    // The FPS loop, recording sampler and per-app profile lookup share one
    // in-flight request. A busy reader never blocks the other worker.
    private void refreshForeground(String mode, RootShell sh, IOnyxUserService service,
                                   long interval, long generation) {
        refreshForeground(mode, sh, service, interval, generation, false, 0, 0);
    }

    private SharedForegroundObservation hydraObservation(OverlayMetricsStore.DisplayScope scope,int owner) {
        if(scope.id>0||scope!=OverlayMetricsStore.displayScope()||owner==0
                ||!OverlayMetricsStore.isCurrentGeneration(owner)||!eagerNeedsForeground||isScreenSuspended())return null;
        SharedForegroundObservation observation=hydraForeground.current();
        return observation!=null&&observation.usableFor(scope.id,android.os.SystemClock.elapsedRealtime())?observation:null;
    }

    private Object localForegroundTransport(String mode){
        if("ROOT".equals(mode))return rootHelperReady?rootHelperShell:null;
        if("SHIZUKU".equals(mode))return shizukuService;
        if("WADB".equals(mode)&&android.os.Build.VERSION.SDK_INT>=30){
            WirelessAdbBackend backend=wadb;return backend==null?null:backend.readyToken();
        }
        return null;
    }

    private boolean hydraPreferred(){
        return hydraLease!=null;
    }

    private boolean hydraTransitionPending(OverlayMetricsStore.DisplayScope scope,int owner){
        return (scope.id==-1||scope.id==0)&&scope==OverlayMetricsStore.displayScope()
                &&owner!=0&&OverlayMetricsStore.isCurrentGeneration(owner)
                &&eagerNeedsForeground&&!isScreenSuspended()&&hydraForeground.transitionPending();
    }

    private String activeHydraPackage(){
        HydraLease lease=hydraLease;
        SharedForegroundObservation observation=hydraObservation(foregroundScope,eagerOwnerGeneration);
        return lease!=null&&observation!=null&&lease.matches(lastSamplingMode,
                localForegroundTransport(lastSamplingMode),foregroundScope,eagerOwnerGeneration)
                &&observation.pkg.equals(cachedForegroundPackage)?observation.pkg:"";
    }

    private void requestHydraRefresh(){
        final int owner=eagerOwnerGeneration;
        final long epoch=eagerModeGeneration;
        final String mode=lastSamplingMode;
        if(owner==0||!eagerNeedsForeground||isScreenSuspended())return;
        eagerForeground.signal(()->{
            if(owner!=eagerOwnerGeneration||epoch!=eagerModeGeneration||!mode.equals(lastSamplingMode)
                    ||!OverlayMetricsStore.isCurrentGeneration(owner)||isScreenSuspended())return true;
            if("WADB".equals(mode)&&android.os.Build.VERSION.SDK_INT>=30)
                return refreshWadbForeground(0,-1,null,0,0);
            if("ROOT".equals(mode)||"SHIZUKU".equals(mode))
                return refreshForeground(mode,mainRootShell,shizukuService,0,-1,false,0,0);
            return true;
        });
    }

    // Runs only under foregroundLookupLock. Force the existing local path to
    // verify immediately on loss; never carry a shared lease into another display.
    private void retireHydraLease(){
        if(hydraLease==null)return;
        hydraLease=null;hydraRetryAt=0;
        lastForegroundCheckMs=0;lastRegularForegroundCheckMs=0;lastForegroundAttemptMs=0;
        lastProfileLookupAttemptMs=0;lastHiddenRecoveryMs=-1;
        rootStructuredForeground.invalidate();rootForegroundTransport.invalidate();
        shizukuStructuredForeground.invalidate();shizukuForegroundTransport.invalidate();
        wadbStructuredForeground.invalidate();wadbDirectForeground.invalidate();
        wadbForegroundToken=null;wadbForegroundFlags=-1;wadbForegroundScope=null;
        android.util.Log.i("OnyxHydraFG","Local foreground detection restored; localQueriesDuringLease="
                +Math.max(0,hydraForeground.localQueryCount()-hydraLocalQueriesAtHandoff));
    }

    private boolean useHydraForeground(String mode,Object transport,OverlayMetricsStore.DisplayScope scope,
            int owner,ScreenSamplingState.Snapshot screen,SuspendForeground suspend){
        SharedForegroundObservation observation=hydraObservation(scope,owner);
        HydraLease old=hydraLease;
        if(old!=null&&!old.matches(mode,transport,scope,owner)){retireHydraLease();old=null;}
        if(transport==null||!screenSampling.accepts(screen)||!mode.equals(lastSamplingMode)){
            retireHydraLease();return false;
        }
        if(observation==null){
            // Keep only detector ownership during a short ambiguous transition.
            // Do not publish a package, refresh the cache timestamp or retarget FPS.
            if(old!=null&&hydraTransitionPending(scope,owner))return true;
            retireHydraLease();return false;
        }
        if(old!=null&&old.observation==observation&&observation.pkg.equals(cachedForegroundPackage))return true;
        if(old==null){
            long now=android.os.SystemClock.elapsedRealtime();
            if(now<hydraRetryAt)return false;
            // Bound failed transport handoffs to the existing query cadence.
            hydraRetryAt=now+3000;
            try{if(!suspend.run())return false;}
            catch(Exception|LinkageError failure){return false;}
            observation=hydraObservation(scope,owner);
            if(observation==null||!screenSampling.accepts(screen)||!mode.equals(lastSamplingMode)
                    ||transport!=localForegroundTransport(mode)){
                // A WADB OFF command may already have retired the old listener.
                wadbForegroundToken=null;wadbForegroundFlags=-1;wadbForegroundScope=null;
                rootStructuredForeground.invalidate();shizukuStructuredForeground.invalidate();
                lastForegroundAttemptMs=0;lastRegularForegroundCheckMs=0;
                return false;
            }
            hydraLocalQueriesAtHandoff=hydraForeground.localQueryCount();
            android.util.Log.i("OnyxHydraFG","Shared foreground selected mode="+mode+" display="+scope.id);
        }
        boolean changed;
        synchronized(this){
            if(!screenSampling.accepts(screen)||owner!=eagerOwnerGeneration
                    ||scope!=OverlayMetricsStore.displayScope()||!mode.equals(lastSamplingMode)
                    ||!OverlayMetricsStore.isCurrentGeneration(owner)){
                retireHydraLease();return false;
            }
            // Recheck the exact snapshot after any potentially blocking handoff.
            observation=hydraObservation(scope,owner);
            if(observation==null){
                if(old!=null&&hydraTransitionPending(scope,owner))return true;
                retireHydraLease();return false;
            }
            changed=!observation.pkg.equals(cachedForegroundPackage);
            cachedForegroundPackage=observation.pkg;
            lastForegroundCheckMs=observation.observedMs;
            wakeForegroundUntilMs=0;
            hydraLease=new HydraLease(mode,transport,scope,owner,observation);
            if((changed||old==null)&&fpsRunning&&fpsDemand.snapshot().needed)setFpsPackage(observation.pkg);
        }
        if((changed||old==null)&&eagerOverlayActive&&screenSampling.accepts(screen)&&owner==eagerOwnerGeneration){
            OverlayMetricsStore.publishDisplayForeground(owner,scope,observation.pkg);
            if(changed)updateFpsDemandForForeground(mode,owner);
        }
        return true;
    }

    private boolean foregroundDue(long now, long interval) {
        SharedForegroundObservation observation=hydraObservation(foregroundScope,eagerOwnerGeneration);
        HydraLease lease=hydraLease;
        if(observation==null&&lease!=null&&lease.matches(lastSamplingMode,
                localForegroundTransport(lastSamplingMode),foregroundScope,eagerOwnerGeneration)
                &&hydraTransitionPending(foregroundScope,eagerOwnerGeneration))return false;
        if(lease!=null||observation!=null){
            if(lease==null&&now<hydraRetryAt){
                long checked=eagerEnabled()?lastRegularForegroundCheckMs:lastForegroundCheckMs;
                return ForegroundLookupPolicy.due(cachedForegroundPackage,checked,now,interval)
                        ||ForegroundLookupPolicy.wakeRecoveryDue(cachedForegroundPackage,wakeForegroundUntilMs,lastWakeForegroundAttemptMs,now);
            }
            if(lease==null||observation==null||lease.observation!=observation
                    ||!lease.matches(lastSamplingMode,localForegroundTransport(lastSamplingMode),
                        foregroundScope,eagerOwnerGeneration))return true;
            return false;
        }
        // An eager publication must never postpone the independent verification loop.
        long checked = eagerEnabled() ? lastRegularForegroundCheckMs : lastForegroundCheckMs;
        return ForegroundLookupPolicy.wakeRecoveryDue(cachedForegroundPackage,
                wakeForegroundUntilMs, lastWakeForegroundAttemptMs, now)
                || ForegroundLookupPolicy.due(cachedForegroundPackage, checked, now, interval);
    }

    private boolean eagerEnabled() {
        android.content.SharedPreferences prefs = appSettings;
        return android.os.Build.VERSION.SDK_INT >= 31
                && prefs.getBoolean(StructuredForegroundQuery.PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED)
                && prefs.getBoolean(StructuredForegroundQuery.EVENT_PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED)
                && prefs.getBoolean(StructuredForegroundQuery.EAGER_PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED);
    }

    private boolean eagerCurrent(String mode, long epoch, int owner) {
        return !isScreenSuspended() && mode.equals(lastSamplingMode) && epoch == eagerModeGeneration
                && owner == eagerOwnerGeneration && OverlayMetricsStore.isCurrentGeneration(owner)
                && eagerNeedsForeground && eagerEnabled()
                && android.os.SystemClock.elapsedRealtime() - eagerLastSampleMs <= 3000;
    }

    private synchronized void releaseShizukuEvents(boolean handoff) {
        final ShizukuEventOwner retired = shizukuEventOwner;
        if (retired == null) return;
        shizukuEventOwner = null;
        final long requestedAt = android.os.SystemClock.elapsedRealtime();
        Thread release = new Thread(() -> {
            // Serialize with reads from this engine, but never block the sampler
            // or hold the engine monitor during an IPC. Other engines are independent.
            foregroundLookupLock.lock();
            try {
                retired.service.releaseOwnedForegroundEvents(retired.callback, requestedAt, handoff);
            } catch (Exception | LinkageError ignored) {
                // A dead or older service still has its bounded idle lease.
            } finally {
                foregroundLookupLock.unlock();
            }
        }, "OnyxShizukuEventRelease");
        release.setDaemon(true);
        release.start();
    }

    private synchronized ShizukuEventOwner shizukuOwnerFor(IOnyxUserService service) {
        int generation = eagerOwnerGeneration;
        if (service == null || service != shizukuService || !"SHIZUKU".equals(lastSamplingMode)
                || !OverlayMetricsStore.isCurrentGeneration(generation)) return null;
        ShizukuEventOwner current = shizukuEventOwner;
        if (current == null || current.service != service || current.generation != generation) {
            releaseShizukuEvents(true);
            current = new ShizukuEventOwner(service, generation);
            shizukuEventOwner = current;
        }
        return current;
    }

    // The service holds the normal sampling lease while waiting, but never
    // invokes sample(), the FPS loop, hardware readers or shell dump fallbacks.
    private volatile Runnable idleTaskSignal;
    // Reuse already verified foreground reads while the recorder owns sampling.
    // Unchanged focus needs only occasional delivery for attachment recovery.
    private volatile long lastRecordingRecovery;

    private boolean recordingRetryDue() {
        if (OverlayMetricsStore.recordingObserver == null) return false;
        long now = android.os.SystemClock.elapsedRealtime();
        if (now - lastRecordingRecovery < 6000) return false;
        lastRecordingRecovery = now;
        return true;
    }

    // A replacement helper can use the same backend name and sampling owner.
    final class WatchResult {
        final String pkg;
        private final String mode;
        private final Object transport;

        WatchResult(String pkg, String mode, Object transport) {
            this.pkg = pkg;
            this.mode = mode;
            this.transport = transport;
        }

        boolean current() {
            if (android.os.Build.VERSION.SDK_INT < 31) return false;
            if (!mode.equals(lastSamplingMode) || transport != localForegroundTransport(mode)) return false;
            if (WirelessAdbBackend.selectedForDisplay(context)) return "WADB".equals(mode);
            return rootAccess.hasRoot() ? "ROOT".equals(mode) : "SHIZUKU".equals(mode);
        }
    }

    WatchResult watchTasks(int owner, int display, Runnable onChange) throws Exception {
        if (android.os.Build.VERSION.SDK_INT < 31 || !eagerEnabled() || isScreenSuspended()
                || !OverlayMetricsStore.isCurrentGeneration(owner)) return null;
        boolean wireless = WirelessAdbBackend.selectedForDisplay(context);
        String mode = wireless ? "WADB" : detectMonitoringMode();
        // A new watch (e.g. after unlock) or backend switch can retry a
        // disconnected helper. Preserve the cooldown and permanent path guard.
        if ("ROOT".equals(mode) && (idleTaskSignal == null || !mode.equals(lastSamplingMode))) {
            synchronized (rootHelperLifecycle) {
                if (rootHelperFailures >= 3 && rootHelperRetryAtMs > 0) rootHelperFailures = 0;
            }
        }
        if (!mode.equals(lastSamplingMode)) {
            if (!wireless) releaseWirelessAdb();
            if (!"ROOT".equals(mode)) closeRootHelper();
            releaseShizukuEvents(false);
            lastSamplingMode = mode;
            cachedMonitoringMode = mode;
        }
        if (isScreenSuspended() || !OverlayMetricsStore.isCurrentGeneration(owner)) return null;
        eagerOwnerGeneration = owner;
        idleTaskSignal = onChange;
        if (wireless) {
            if (wadb == null) wadb = new WirelessAdbBackend(context);
            WirelessAdbBackend backend = wadb;
            if (!backend.ensure(owner)) return null;
            Object token = backend.readyToken();
            WirelessAdbForegroundPolicy policy = wadbForegroundPolicy(owner);
            if (token == null || !policy.eager) return null;
            backend.taskNotifications(token, onChange);
            String pkg = readWadbForegroundCurrent(backend, token,
                    () -> OverlayMetricsStore.isCurrentGeneration(owner) && !isScreenSuspended()
                            && backend.readyToken() == token, channel -> {
                        channel.configureForeground(true);
                        String current = channel.foregroundForDisplay(display, policy, true, true);
                        return channel.notificationsReady() ? current : "";
                    });
            backend.taskNotifications(token, onChange);
            return new WatchResult(pkg, mode, token);
        }
        if ("ROOT".equals(mode)) {
            if (!rootHelperReady) maybeStartRootHelper(owner);
            RootShell helper = rootHelperReady ? rootHelperShell : null;
            if (helper == null) return null;
            String result = helper.execForeground("D:" + display + ":A");
            if (result == null) rootHelperFailed(helper, "task listener disconnected");
            return new WatchResult(result, mode, helper);
        }
        if ("SHIZUKU".equals(mode)) {
            IOnyxUserService service = shizukuService;
            ShizukuEventOwner listener = shizukuOwnerFor(service);
            if (listener != null)
                return new WatchResult(service.watchDisplayTasks(display, listener.callback, false), mode, service);
        }
        return null;
    }

    private void requestEagerRefresh(String mode, RootShell helper, IOnyxUserService service) {
        Runnable idle = idleTaskSignal;
        if (idle != null) {
            if (mode.equals(lastSamplingMode) && (helper == null || helper == rootHelperShell)
                    && (service == null || service == shizukuService)) idle.run();
            return;
        }
        long epoch = eagerModeGeneration;
        int owner = eagerOwnerGeneration;
        if (!eagerCurrent(mode, epoch, owner)||hydraPreferred()) return;
        long requested = android.os.SystemClock.elapsedRealtime();
        eagerForeground.signal(() -> {
            if (!eagerCurrent(mode, epoch, owner)
                    || android.os.SystemClock.elapsedRealtime() - requested > 3000
                    || ("ROOT".equals(mode) && (!rootHelperReady || rootHelperShell != helper))
                    || ("SHIZUKU".equals(mode) && shizukuService != service)) return true;
            return refreshForeground(mode, "ROOT".equals(mode) ? mainRootShell : null,
                    service, 0, -1, true, epoch, owner);
        });
    }

    private boolean refreshForeground(String mode, RootShell sh, IOnyxUserService service,
                                   long interval, long generation, boolean eager, long epoch, int owner) {
        return refreshForeground(mode, sh, service, interval, generation, eager, epoch, owner, false);
    }

    private boolean refreshForeground(String mode, RootShell sh, IOnyxUserService service,
                                       long interval, long generation, boolean eager, long epoch, int owner,
                                       boolean hiddenRecovery) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (isScreenSuspended() || foregroundScope != OverlayMetricsStore.displayScope()) return true;
        if (!eager && !hiddenRecovery && !foregroundDue(now, interval)) return true;
        if (!foregroundLookupLock.tryLock()) return false;
        long perf = perfStart();
        try {
            now = android.os.SystemClock.elapsedRealtime();
            final int queryOwner = eagerOwnerGeneration;
            final long queryEpoch = eagerModeGeneration;
            final OverlayMetricsStore.DisplayScope queryScope = foregroundScope;
            if (queryScope != OverlayMetricsStore.displayScope()) return true;
            boolean newScope = lastQueryScope != queryScope;
            if (newScope) {
                lastQueryScope = queryScope;
                rootStructuredForeground.invalidate();
                shizukuStructuredForeground.invalidate();
                rootForegroundTransport.invalidate();
                shizukuForegroundTransport.invalidate();
                lastForegroundAttemptMs = 0;
            }
            if (isScreenSuspended() || !mode.equals(lastSamplingMode)
                    || (queryOwner != 0 && !OverlayMetricsStore.isCurrentGeneration(queryOwner))
                    || (eager ? !eagerCurrent(mode, epoch, owner)
                    : !hiddenRecovery && !foregroundDue(now, interval)))
                return true;
            if (hiddenRecovery && !ForegroundLookupPolicy.hiddenRecoveryDue(
                    OverlayProfileStore.resolveForeground(context, OverlayProfileStore.currentPackage()).hidden,
                    lastHiddenRecoveryMs, now)) return true;
            if (generation >= 0 && !isFpsWorkerCurrent(fpsRunning, generation, fpsGeneration)) return true;
            ScreenSamplingState.Snapshot screen = screenSampling.snapshot();
            if (screen.suspended) return true;
            if(useHydraForeground(mode,localForegroundTransport(mode),queryScope,queryOwner,screen,()->{
                if("ROOT".equals(mode)){
                    RootShell helper=rootHelperReady?rootHelperShell:null;
                    // Existing plain structured query retires the root legacy listener.
                    return helper!=null&&ForegroundLookupPolicy.realApp(helper.execForeground("T"));
                }
                if("SHIZUKU".equals(mode)&&service!=null){
                    releaseShizukuEvents(false);
                    return true;
                }
                return false;
            }))return true;
            if (screen != foregroundScreen) {
                // A cached task may predate the sleep interval. Force the first
                // post-wake verification instead of trusting a stale task cache.
                foregroundScreen = screen;
                rootStructuredForeground.invalidate();
                shizukuStructuredForeground.invalidate();
                rootForegroundTransport.invalidate();
                shizukuForegroundTransport.invalidate();
                lastForegroundAttemptMs = 0;
            }
            if (mode.equals(lastForegroundAttemptMode) && lastForegroundAttemptMs > 0
                    && now - lastForegroundAttemptMs < (eager ? 75 : 400)) return !eager;
            lastForegroundAttemptMode = mode;
            lastForegroundAttemptMs = now;
            if (!eager) lastRegularForegroundCheckMs = now;
            android.content.SharedPreferences preferences =
                    appSettings;
            boolean directEnabled = preferences.getBoolean(ExperimentalForegroundTransport.PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED);
            boolean structuredEnabled = preferences.getBoolean(StructuredForegroundQuery.PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED);
            boolean eventsEnabled = structuredEnabled && android.os.Build.VERSION.SDK_INT >= 31
                    && preferences.getBoolean(StructuredForegroundQuery.EVENT_PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED);
            boolean pushEnabled = eventsEnabled && preferences.getBoolean(StructuredForegroundQuery.EAGER_PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED)
                    && OverlayMetricsStore.isCurrentGeneration(eagerOwnerGeneration);
            boolean wakeRecovery = !eager && ForegroundLookupPolicy.wakeRecoveryDue(
                    cachedForegroundPackage, wakeForegroundUntilMs, lastWakeForegroundAttemptMs, now);
            if (wakeRecovery) lastWakeForegroundAttemptMs = now;
            String pkg;
            if (queryScope.id >= 0) {
                if (hiddenRecovery) {
                    lastHiddenRecoveryMs = now;
                    lastProfileLookupAttemptMs = now;
                }
                pkg = readDisplayForeground(queryScope.id, mode, sh, service, eventsEnabled,
                        pushEnabled, newScope || hiddenRecovery || wakeRecovery);
            } else if (hiddenRecovery) {
                lastHiddenRecoveryMs = now;
                lastProfileLookupAttemptMs = now;
                pkg = verifyHiddenForeground(mode, sh, service, directEnabled, structuredEnabled,
                        eventsEnabled, pushEnabled);
                if (timingEnabled) android.util.Log.d("OnyxOverlayVisibility",
                        mode + " hidden recovery: " + (OverlayProfileStore.validPackage(pkg) ? pkg : "unknown"));
                // Do not let a previously verified task cache undo a fresh
                // independent observation. The next normal query cross-checks.
                if (OverlayProfileStore.validPackage(pkg) && !pkg.equals(cachedForegroundPackage)) {
                    if ("ROOT".equals(mode)) rootStructuredForeground.invalidate();
                    else shizukuStructuredForeground.invalidate();
                }
            } else if ("ROOT".equals(mode)) {
                RootShell helper = rootHelperReady ? rootHelperShell : null;
                ExperimentalForegroundTransport.Read direct =
                        () -> timedRead("OnyxFgPerf", "ROOT/structured-roundtrip",
                                () -> helper.execForeground(pushEnabled ? "Q" : eventsEnabled ? "E" : "T"));
                if (eager && pushEnabled && directEnabled
                        && rootStructuredForeground.needsEventVerification(helper, now)
                        && OverlayProfileStore.resolveForeground(context, OverlayProfileStore.currentPackage()).hidden) {
                    // A task event arrived while the old verification was expired or
                    // invalidated. Recover a hidden overlay now if fresh task and
                    // window focus agree, instead of discarding the exit event.
                    // No shell fallback or extra periodic polling on this lane.
                    pkg = rootStructuredForeground.verifyFromEvent(helper, now,
                            () -> timedRead("OnyxFgPerf", "ROOT/event-forced-task",
                                    () -> helper.execForeground("W")),
                            () -> timedRead("OnyxFgPerf", "ROOT/event-window-check",
                                    () -> helper.execForeground("F")));
                    if (timingEnabled) android.util.Log.d("OnyxOverlayVisibility",
                            "ROOT hidden event verification: "
                                    + (OverlayProfileStore.validPackage(pkg) ? pkg : "deferred"));
                } else {
                    pkg = eager ? rootStructuredForeground.readEager(pushEnabled, helper, now, direct)
                            : rootStructuredForeground.read(structuredEnabled, helper, now, direct,
                            () -> timedRead("OnyxFgPerf", "ROOT/forced-task-roundtrip",
                                    () -> helper.execForeground(pushEnabled ? "W" : eventsEnabled ? "V" : "T")),
                            () -> rootForegroundTransport.read(directEnabled, helper,
                                    android.os.SystemClock.elapsedRealtime(),
                                    () -> timedRead("OnyxFgPerf", "ROOT/binder-dump", () -> helper.execForeground("F")),
                                    () -> timedRead("OnyxFgPerf", "ROOT/dumpsys",
                                            () -> lookupForegroundRoot(sh, android.os.SystemClock.elapsedRealtime()))));
                }
            } else {
                if (!eventsEnabled) releaseShizukuEvents(false);
                final ShizukuEventOwner eventOwner = eventsEnabled && service != null
                        ? shizukuOwnerFor(service) : null;
                ExperimentalForegroundTransport.Read direct =
                        () -> timedRead("OnyxFgPerf", "SHIZUKU/structured-roundtrip",
                                () -> eventOwner != null
                                ? service.getOwnedForegroundPackage(eventOwner.callback, pushEnabled, false)
                                : service.getForegroundPackageStructured());
                pkg = service == null ? "" : eager
                        ? shizukuStructuredForeground.readEager(pushEnabled && eventOwner != null, service, now, direct)
                        : shizukuStructuredForeground.read(structuredEnabled, service, now, direct,
                        () -> timedRead("OnyxFgPerf", "SHIZUKU/forced-task-roundtrip",
                                () -> eventOwner != null
                                ? service.getOwnedForegroundPackage(eventOwner.callback, pushEnabled, true)
                                : service.getForegroundPackageStructured()),
                        () -> shizukuForegroundTransport.read(directEnabled, service,
                                android.os.SystemClock.elapsedRealtime(),
                                () -> timedRead("OnyxFgPerf", "SHIZUKU/binder-dump",
                                        () -> service.getForegroundPackageDirect(false)),
                                () -> timedRead("OnyxFgPerf", "SHIZUKU/dumpsys",
                                        () -> lookupForegroundShizuku(service))));
            }
            // Keyguard/SystemUI can temporarily win focus at SCREEN_ON. Ask
            // the resumed task directly on the existing worker, not the UI
            // thread, and never substitute a cached pre-sleep package.
            if (queryScope.id < 0 && wakeRecovery && !ForegroundLookupPolicy.realApp(pkg)
                    && screenSampling.accepts(screen)) {
                try {
                    String fresh = "ROOT".equals(mode)
                            ? (rootHelperReady && rootHelperShell != null
                                ? rootHelperShell.execForeground(
                                        ForegroundLookupPolicy.rootFreshCommand(eventsEnabled, pushEnabled)) : "")
                            : (service == null ? "" : service.getForegroundPackageStructured());
                    if (ForegroundLookupPolicy.realApp(fresh)) pkg = fresh;
                    else {
                        String fallback = "ROOT".equals(mode)
                                ? lookupForegroundRoot(sh, android.os.SystemClock.elapsedRealtime())
                                : (service == null ? "" : lookupForegroundShizuku(service));
                        if (ForegroundLookupPolicy.realApp(fallback)) pkg = fallback;
                    }
                } catch (Exception | LinkageError ignored) {
                    // The normal lookup loop will retry.
                }
            }
            hydraForeground.localRead(pkg,queryScope.id);
            boolean changed;
            synchronized (this) {
                if (queryScope != OverlayMetricsStore.displayScope()
                        || !screenSampling.accepts(screen) || !mode.equals(lastSamplingMode)
                        || !OverlayProfileStore.validPackage(pkg)
                        || queryEpoch != eagerModeGeneration || queryOwner != eagerOwnerGeneration
                        || (queryOwner != 0 && !OverlayMetricsStore.isCurrentGeneration(queryOwner))
                        || (eager && !eagerCurrent(mode, epoch, owner))
                        || (generation >= 0 && !isFpsWorkerCurrent(fpsRunning, generation, fpsGeneration)))
                    return true;
                if (wakeRecovery && timingEnabled)
                    android.util.Log.d("OnyxScreenSampling", mode + " wake foreground=" + pkg);
                if (wakeRecovery && ForegroundLookupPolicy.realApp(pkg))
                    wakeForegroundUntilMs = 0;
                changed = !pkg.equals(cachedForegroundPackage);
                cachedForegroundPackage = pkg;
                lastForegroundCheckMs = android.os.SystemClock.elapsedRealtime();
                if (generation >= 0 || (fpsRunning && fpsDemand.snapshot().needed)) setFpsPackage(pkg);
            }
            if (!eagerOverlayActive && (eager || changed || recordingRetryDue()) && screenSampling.accepts(screen) && queryEpoch == eagerModeGeneration)
                OverlayMetricsStore.recordingTask(queryOwner, queryScope, pkg);
            // Only actual foreground queries publish; late metric delivery
            // must never re-date a cached package or overwrite a newer result.
            if (screenSampling.accepts(screen) && queryEpoch == eagerModeGeneration
                    && eagerOverlayActive && queryOwner != 0) {
                OverlayMetricsStore.publishDisplayForeground(queryOwner, queryScope, pkg);
                if (changed) updateFpsDemandForForeground(mode, queryOwner);
            }
            if (timingEnabled && eager && changed) {
                android.util.Log.i("OnyxTaskEvents", mode + " eager foreground refreshed in "
                        + (android.os.SystemClock.elapsedRealtime() - now) + "ms");
            }
            return true;
        } finally {
            foregroundLookupLock.unlock();
            if (perf != 0) perfEnd("OnyxFgPerf", mode + (eager ? "/eager" : "/regular"), perf);
        }
    }

    private long lastDisplayFailureLogMs = -1;
    private String readDisplayForeground(int id, String mode, RootShell sh, IOnyxUserService service,
                                         boolean events, boolean push, boolean fresh) {
        String pkg = "", primary = "", fallback = "";
        if ("ROOT".equals(mode)) {
            RootShell helper = rootHelperReady ? rootHelperShell : null;
            if (helper != null) {
                String command = events ? (push ? (fresh ? "W" : "Q") : (fresh ? "V" : "E")) : "T";
                primary = helper.execForeground("D:" + id + ":" + command);
                if (!ForegroundLookupPolicy.realApp(primary))
                    fallback = helper.execForeground("D:" + id + ":F");
            }
            pkg = ForegroundLookupPolicy.realApp(primary) ? primary : fallback;
            if (!ForegroundLookupPolicy.realApp(pkg) && sh != null) {
                pkg = ForegroundDumpParser.parseDisplay(sh.exec(ForegroundDumpParser.DISPLAY_DUMP_COMMAND), id);
            }
        } else if ("SHIZUKU".equals(mode) && service != null) {
            try {
                if (!events) releaseShizukuEvents(false);
                ShizukuEventOwner owner = events ? shizukuOwnerFor(service) : null;
                primary = service.getForegroundPackageForDisplay(id, owner == null ? null : owner.callback,
                        events, push && owner != null, fresh, false);
            } catch (Exception | LinkageError error) {
                primary = error.getClass().getSimpleName() + ": " + error.getMessage();
            }
            if (!ForegroundLookupPolicy.realApp(primary)) {
                try {
                    fallback = service.getForegroundPackageForDisplay(id, null, false, false, true, true);
                } catch (Exception | LinkageError error) {
                    fallback = error.getClass().getSimpleName() + ": " + error.getMessage();
                }
            }
            pkg = ForegroundLookupPolicy.realApp(primary) ? primary : fallback;
        }
        if (ForegroundLookupPolicy.realApp(pkg)) {
            if (timingEnabled && !pkg.equals(cachedForegroundPackage))
                android.util.Log.i("OnyxBinderFG", mode + " display=" + id + " pkg=" + pkg
                        + " source=" + (ForegroundLookupPolicy.realApp(primary) ? "task" : "window"));
            lastDisplayFailureLogMs = -1;
            return pkg;
        }
        long now = android.os.SystemClock.elapsedRealtime();
        if (timingEnabled && (lastDisplayFailureLogMs < 0 || now - lastDisplayFailureLogMs >= 3000)) {
            lastDisplayFailureLogMs = now;
            android.util.Log.w("OnyxBinderFG", mode + " display=" + id
                    + " unavailable: primary=" + primary + " fallback=" + fallback
                    + " service=" + (service != null));
        }
        return "";
    }

    private String verifyHiddenForeground(String mode, RootShell sh, IOnyxUserService service,
                                          boolean directEnabled, boolean structuredEnabled,
                                          boolean eventsEnabled, boolean pushEnabled) {
        try {
            String candidate = "";
            if ("ROOT".equals(mode)) {
                RootShell helper = rootHelperReady ? rootHelperShell : null;
                if (directEnabled && helper != null) {
                    try { candidate = helper.execForeground("F"); }
                    catch (Exception | LinkageError ignored) { }
                }
                // Match Shizuku's fresh-task fallback before spawning dumpsys.
                // A plain T query would unregister a Root legacy event listener;
                // W/V force a fresh query while retaining its event lease.
                if (!OverlayProfileStore.validPackage(candidate) && structuredEnabled && helper != null) {
                    try {
                        candidate = helper.execForeground(
                                ForegroundLookupPolicy.rootFreshCommand(eventsEnabled, pushEnabled));
                    } catch (Exception | LinkageError ignored) { }
                }
                if (!OverlayProfileStore.validPackage(candidate))
                    candidate = lookupForegroundRoot(sh, android.os.SystemClock.elapsedRealtime());
            } else if ("SHIZUKU".equals(mode) && service != null) {
                // Use actual window focus, not a cached resumed task. SystemUI
                // remains transient and cannot select a different app profile.
                if (directEnabled) {
                    try { candidate = service.getForegroundPackageDirect(true); }
                    catch (Exception | LinkageError ignored) { }
                }
                if (!OverlayProfileStore.validPackage(candidate) && structuredEnabled) {
                    // This call bypasses the task-event cache. A plain query
                    // cannot tear down a live owned listener after R9.4.
                    try { candidate = service.getForegroundPackageStructured(); }
                    catch (Exception | LinkageError ignored) { }
                }
                if (!OverlayProfileStore.validPackage(candidate))
                    candidate = lookupForegroundShizuku(service);
            }
            return OverlayProfileStore.validPackage(candidate) ? candidate : "";
        } catch (Exception | LinkageError ignored) {
            return "";
        }
    }

    private void logBinderForeground(String mode, String message) {
        if (timingEnabled && mode.equals(lastSamplingMode)) {
            android.util.Log.i("OnyxBinderFG", mode + " [engine="
                    + Integer.toHexString(System.identityHashCode(this)) + "]: " + message);
        }
    }

    private String lookupForegroundRoot(RootShell sh, long now) {
        if (sh == null) return "";
        // AOSP's full window dump includes the same display-content section.
        // Prefer that narrower section; unsupported OEM output retains the old path.
        if (now >= fullWindowFallbackUntilMs) {
            String out = sh.exec(ROOT_FOREGROUND_DISPLAYS_SCRIPT);
            String pkg = out == null ? "" : out.trim();
            if (OverlayProfileStore.validPackage(pkg)) return pkg;
            fullWindowFallbackUntilMs = now + 60_000;
        }
        String out = sh.exec(ROOT_FOREGROUND_SCRIPT);
        return out == null ? "" : out.trim();
    }

    /** One dumpsys round trip: resumed activity, then window focus as fallback. */
    private String lookupForegroundShizuku(IOnyxUserService service) {
        try {
            String foregroundOutput = service.getResumedActivityDump();
            if (foregroundOutput == null) foregroundOutput = "";

            java.util.regex.Matcher matcher =
                    COMPONENT_PATTERN.matcher(foregroundOutput);
            String found = matcher.find() ? matcher.group(1) : "";

            if (found.isEmpty()) {
                String windowOutput = service.getWindowDump();
                if (windowOutput != null) {
                    java.util.regex.Matcher windowMatcher =
                            COMPONENT_PATTERN.matcher(windowOutput);
                    if (windowMatcher.find()) found = windowMatcher.group(1);
                }
            }
            return found;
        } catch (Exception e) {
            return "";
        }
    }


    /**
     * FPS is produced by the background OnyxFpsLoop (own su shell); the sampling
     * thread only reads the latest result and drains the new frame intervals
     * exactly once, like the Shizuku path.
     */
    private void applyCachedRootFps(Sample sample) {
        if (!activeMask.needsFrameData()) {
            // No frame consumer in this sample; demand gating parks the FPS
            // worker immediately without retiring its short-lived adapters.
            clearFps(sample);
            return;
        }
        boolean unknown;
        synchronized (this) {
            if (eagerEnabled() && !cachedForegroundPackage.isEmpty())
                sample.app = cachedForegroundPackage;
            unknown = "Unknown".equals(sample.app);
            setFpsPackage(unknown ? "" : sample.app);
            // Also start when the first foreground query after wake is empty.
            ensureFpsLoop();
        }
        FpsDetector.Result r = getLatestFps();
        applyLiveFps(sample, r);
        drainFramesInto(sample, r);
    }

    private void recordRootPerf(long tStart, long tFg, long tMetrics, boolean viaHelper) {
        long end = android.os.SystemClock.elapsedRealtime();
        perfFgMs += tFg - tStart;
        perfMetricsMs += tMetrics - tFg;
        perfTotalMs += end - tStart;
        if (++perfCount >= 20) {
            android.util.Log.d("OnyxRootPerf", (viaHelper ? "[helper] " : "[script] ")
                    + "avg over " + perfCount
                    + " samples: foreground=" + (perfFgMs / perfCount)
                    + "ms metrics=" + (perfMetricsMs / perfCount)
                    + "ms total=" + (perfTotalMs / perfCount) + "ms");
            perfCount = 0;
            perfFgMs = 0;
            perfMetricsMs = 0;
            perfTotalMs = 0;
        }
    }

    private void recordShizukuPerf(long tStart, long tMetrics, long tFg) {
        long end = android.os.SystemClock.elapsedRealtime();
        szPerfMetricsMs += tMetrics - tStart;
        szPerfFgMs += tFg - tMetrics;
        szPerfTotalMs += end - tStart;
        if (++szPerfCount >= 20) {
            android.util.Log.d("OnyxShizukuPerf", "avg over " + szPerfCount
                    + " samples: metrics=" + (szPerfMetricsMs / szPerfCount)
                    + "ms foreground=" + (szPerfFgMs / szPerfCount)
                    + "ms total=" + (szPerfTotalMs / szPerfCount) + "ms");
            szPerfCount = 0;
            szPerfMetricsMs = 0;
            szPerfFgMs = 0;
            szPerfTotalMs = 0;
        }
    }


    static final class SysfsBatteryValues {
        final long currentMicroamps;
        final long voltageMicrovolts;
        final int batteryPercent;

        SysfsBatteryValues(long currentMicroamps, long voltageMicrovolts, int batteryPercent) {
            this.currentMicroamps = currentMicroamps;
            this.voltageMicrovolts = voltageMicrovolts;
            this.batteryPercent = batteryPercent;
        }

        boolean hasCurrent() {
            return currentMicroamps != Long.MIN_VALUE;
        }

        boolean hasVoltage() {
            return voltageMicrovolts > 0;
        }
    }

    /**
     * Parses current, voltage, and capacity independently so one malformed
     * sysfs field cannot discard the other valid battery readings.
     */
    static SysfsBatteryValues parseSysfsBatteryValues(String raw) {
        long current = Long.MIN_VALUE;
        long voltage = -1;
        int percent = -1;
        if (raw == null || raw.trim().isEmpty()) {
            return new SysfsBatteryValues(current, voltage, percent);
        }

        MetricTokens tokens = new MetricTokens(raw);
        if (tokens.advance() && !tokens.is("-")) {
            try {
                long parsed = Long.parseLong(tokens.value());
                if (BatteryReadPolicy.validCurrent(parsed)) current = parsed;
            } catch (NumberFormatException ignored) {
                // Keep only the current unavailable.
            }
        }
        if (tokens.advance() && !tokens.is("-")) {
            try {
                long parsed = Long.parseLong(tokens.value());
                voltage = BatteryReadPolicy.normalizeVoltage(parsed);
            } catch (NumberFormatException ignored) {
                // Keep only the voltage unavailable.
            }
        }
        if (tokens.advance() && !tokens.is("-")) {
            try {
                int parsed = Integer.parseInt(tokens.value());
                if (parsed >= 0 && parsed <= 100) percent = parsed;
            } catch (NumberFormatException ignored) {
                // Keep only the battery percentage unavailable.
            }
        }
        return new SysfsBatteryValues(current, voltage, percent);
    }

    private static int batteryFlow(int status, boolean unplugged) {
        if (unplugged && status == BatteryManager.BATTERY_STATUS_DISCHARGING) return -1;
        if (!unplugged && status == BatteryManager.BATTERY_STATUS_CHARGING) return 1;
        return 0;
    }

    // Only invoked by a unit detector during ambiguous readings. The normal
    // microamp fast path does not query the counter at all.
    private long calibrationChargeCounter() {
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastCalibrationCounterMs >= 0 && now - lastCalibrationCounterMs < 4000)
            return cachedCalibrationCounter;
        lastCalibrationCounterMs = now;
        cachedCalibrationCounter = Long.MIN_VALUE;
        try {
            BatteryManager bm = (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
            if (bm != null) cachedCalibrationCounter =
                    bm.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);
        } catch (RuntimeException ignored) {}
        return cachedCalibrationCounter;
    }

    String batteryUnitDiagnostics() { return batteryCurrent.unitDiagnostics(); }

    static boolean preferApiForAmbiguousSysfs(boolean sysfsConfirmed, double sysfsMa, double apiMa) {
        return !sysfsConfirmed && Math.abs(sysfsMa) < 20 && Math.abs(apiMa) >= 100;
    }

    static boolean preferSysfsCurrent(boolean apiValid, long sysfsMicroamps) {
        return sysfsMicroamps != Long.MIN_VALUE && (sysfsMicroamps != 0 || !apiValid);
    }

    private static void setPowerWatts(Sample sample, double currentMa, double voltageV, boolean currentValid) {
        sample.power = calculatePowerWatts(currentMa, voltageV, currentValid);
        sample.powerValid = currentValid && Double.isFinite(currentMa)
                && Double.isFinite(voltageV) && voltageV > 0 && Double.isFinite(sample.power);
    }

    static double calculatePowerWatts(
            double currentMa, double voltageV, boolean currentValid) {
        if (!currentValid || !Double.isFinite(currentMa)
                || !Double.isFinite(voltageV) || voltageV <= 0) return -1;
        return currentMa * voltageV / 1000.0;
    }

    static void applyCoolingReading(String raw, Sample sample) {
        if (sample == null) return;
        ThermalCoolingReader.Reading reading = ThermalCoolingReader.read(raw);
        sample.coolingDeviceActive = reading.overallState();
        sample.cpuCoolingState = reading.cpuState;
        sample.cpuCoolingMaxState = reading.cpuMaxState;
        sample.gpuCoolingState = reading.gpuState;
        sample.gpuCoolingMaxState = reading.gpuMaxState;
    }

    private void applyCoolingReadingCached(String raw, Sample sample) {
        if (sample == null) return;
        long now = android.os.SystemClock.elapsedRealtime();
        ThermalCoolingReader.Reading reading;
        if (raw != null && "__SKIP__".equals(raw.trim())
                && lastCoolingReading != null
                && now - lastCoolingReadMs < COOLING_CACHE_MS * 2) {
            reading = lastCoolingReading;
        } else {
            reading = ThermalCoolingReader.read(raw);
            if ("__SKIP__".equals(raw == null ? "" : raw.trim())) {
                lastCoolingReading = null;
                lastCoolingReadMs = 0;
            } else {
                lastCoolingReading = reading;
                lastCoolingReadMs = now;
            }
        }
        sample.coolingDeviceActive = reading.overallState();
        sample.cpuCoolingState = reading.cpuState;
        sample.cpuCoolingMaxState = reading.cpuMaxState;
        sample.gpuCoolingState = reading.gpuState;
        sample.gpuCoolingMaxState = reading.gpuMaxState;
    }

    // Keep the original static method (for call sites that don't need caching)
    static void parseThermalTemperatures(String raw, Sample sample) {
        parseThermalTemperatures(raw, sample, null, null);
    }

    /**
     * Hottest CPU / GPU zone. With filters, a zone stuck at a hot constant while
     * the others are cooler (a dead sensor reporting e.g. 105 C) is ignored.
     */
    static void parseThermalTemperatures(String raw, Sample sample,
            SensorGlitchFilter cpuFilter, SensorGlitchFilter gpuFilter) {
        parseThermalTemperatures(raw, sample, cpuFilter, gpuFilter, null);
    }

    private static void parseThermalTemperatures(String raw, Sample sample,
                                                 SensorGlitchFilter cpuFilter,
                                                 SensorGlitchFilter gpuFilter,
                                                 SensorGlitchFilter socFilter) {
        if (raw == null || raw.isEmpty() || sample == null) return;
        double[] cpuVals = new double[16];
        String[] cpuZones = new String[16];
        int cpuCount = 0;

        double[] gpuVals = new double[8];
        String[] gpuZones = new String[8];
        int gpuCount = 0;

        double[] socVals = null;
        String[] socZones = null;
        int socCount = 0;

        int len = raw.length();
        for (int lineStart = 0; lineStart < len; ) {
            int lineEnd = raw.indexOf('\n', lineStart);
            if (lineEnd < 0) lineEnd = len;
            int s = lineStart;
            int e = lineEnd;
            lineStart = lineEnd + 1;

            while (s < e && raw.charAt(s) <= ' ') s++;
            while (e > s && raw.charAt(e - 1) <= ' ') e--;
            if (e - s < 5) continue;

            // Token 0: kind ("CPU", "GPU", or "SOC")
            int t0End = s;
            while (t0End < e && raw.charAt(t0End) > ' ') t0End++;
            if (t0End - s != 3) continue;
            int kind;
            if (raw.regionMatches(s, "CPU", 0, 3)) kind = 0;
            else if (raw.regionMatches(s, "GPU", 0, 3)) kind = 1;
            else if (raw.regionMatches(s, "SOC", 0, 3)) kind = 2;
            else continue;

            // Token 1: milliCelsius
            int t1Start = t0End;
            while (t1Start < e && raw.charAt(t1Start) <= ' ') t1Start++;
            if (t1Start >= e) continue;
            int t1End = t1Start;
            while (t1End < e && raw.charAt(t1End) > ' ') t1End++;

            // Optional Token 2: zone path (reject > 3 tokens)
            int t2Start = t1End;
            while (t2Start < e && raw.charAt(t2Start) <= ' ') t2Start++;
            String zone = null;
            if (t2Start < e) {
                int t2End = t2Start;
                while (t2End < e && raw.charAt(t2End) > ' ') t2End++;
                int extra = t2End;
                while (extra < e && raw.charAt(extra) <= ' ') extra++;
                if (extra < e) continue;
                zone = raw.substring(t2Start, t2End);
            }

            double milliCelsius = parseThermalMilli(raw, t1Start, t1End);
            if (!Double.isFinite(milliCelsius) || milliCelsius <= 0 || milliCelsius > 150000) continue;
            double celsius = milliCelsius / 1000.0;

            if (kind == 0) {
                if (cpuCount == cpuVals.length) {
                    cpuVals = java.util.Arrays.copyOf(cpuVals, cpuCount * 2);
                    cpuZones = java.util.Arrays.copyOf(cpuZones, cpuCount * 2);
                }
                cpuVals[cpuCount] = celsius;
                cpuZones[cpuCount++] = zone;
            } else if (kind == 1) {
                if (gpuCount == gpuVals.length) {
                    gpuVals = java.util.Arrays.copyOf(gpuVals, gpuCount * 2);
                    gpuZones = java.util.Arrays.copyOf(gpuZones, gpuCount * 2);
                }
                gpuVals[gpuCount] = celsius;
                gpuZones[gpuCount++] = zone;
            } else if (celsius >= 10 && celsius <= 125) {
                if (socVals == null) {
                    socVals = new double[4];
                    socZones = new String[4];
                } else if (socCount == socVals.length) {
                    socVals = java.util.Arrays.copyOf(socVals, socCount * 2);
                    socZones = java.util.Arrays.copyOf(socZones, socCount * 2);
                }
                socVals[socCount] = celsius;
                socZones[socCount++] = zone;
            }
        }

        sample.cpuTemperatureC = cpuFilter != null
                ? cpuFilter.pick(cpuZones, cpuVals, cpuCount) : SensorGlitchFilter.max(cpuVals, cpuCount);
        sample.gpuTemperatureC = gpuFilter != null
                ? gpuFilter.pick(gpuZones, gpuVals, gpuCount) : SensorGlitchFilter.max(gpuVals, gpuCount);
        if (socCount > 0) {
            sample.socTemperatureC = socFilter != null
                    ? socFilter.pick(socZones, socVals, socCount) : SensorGlitchFilter.max(socVals, socCount);
        }
    }

    private static double parseThermalMilli(String s, int start, int end) {
        long val = 0;
        int i = start;
        boolean neg = false;
        if (i < end && s.charAt(i) == '-') { neg = true; i++; }
        if (i >= end) return Double.NaN;
        boolean fast = true;
        for (; i < end; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9' || val > 1_000_000_000L) { fast = false; break; }
            val = val * 10 + (c - '0');
        }
        if (fast) return neg ? -(double) val : (double) val;
        try {
            return Double.parseDouble(s.substring(start, end));
        } catch (NumberFormatException ignored) {
            return Double.NaN;
        }
    }

    private void applyThermalReading(String output, Sample sample, MetricMask readMask) {
        if (!readMask.needsThermalSysfs()) {
            long now = android.os.SystemClock.elapsedRealtime();
            if (lastThermalReadMs > 0 && now - lastThermalReadMs >= THERMAL_CACHE_MS) return;
            sample.cpuTemperatureC = cachedCpuTempC;
            sample.gpuTemperatureC = cachedGpuTempC;
            sample.socTemperatureC = cachedSocTempC;
            return;
        }
        parseThermalTemperaturesCached(
                between(output, "__THERMAL_BLOCK__\n", "__COOLING_BLOCK__"), sample);
    }

    // Reuse filtered values on intentional skips; never cast duplicate filter votes.
    void parseThermalTemperaturesCached(String raw, Sample sample) {
        long now = android.os.SystemClock.elapsedRealtime();

        thermalAttemptAt = now;
        if ((raw == null || raw.trim().isEmpty()) && lastThermalReadMs > 0
                && now - lastThermalReadMs < THERMAL_CACHE_MS) {
            sample.cpuTemperatureC = cachedCpuTempC;
            sample.gpuTemperatureC = cachedGpuTempC;
            sample.socTemperatureC = cachedSocTempC;
            return;
        }

        parseThermalTemperatures(raw, sample, cpuTempFilter, gpuTempFilter, socTempFilter);
        persistLearnedSentinels();
        cachedCpuTempC = sample.cpuTemperatureC;
        cachedGpuTempC = sample.gpuTemperatureC;
        cachedSocTempC = sample.socTemperatureC;
        if (cachedCpuTempC > 0 || cachedGpuTempC > 0 || cachedSocTempC > 0)
            lastThermalReadMs = now;
        else lastThermalReadMs = 0;
    }

    /**
     * Parses per-core scaling_cur_freq values. Linux cpufreq sysfs reports kHz;
     * the app stores MHz. Missing, malformed, non-finite, and non-positive
     * readings remain unavailable (-1), without shifting later core indices.
     */
    static void parseCpuFrequencies(String raw, double[] destination) {
        if (destination == null) return;
        java.util.Arrays.fill(destination, -1);
        if (raw == null || raw.trim().isEmpty()) return;

        MetricTokens tokens = new MetricTokens(raw);
        for (int i = 0; i < destination.length && tokens.advance(); i++) {
            double khz = tokens.number();
            if (Double.isFinite(khz) && khz > 0) destination[i] = khz / 1000.0;
        }
    }

    static double parseGpuFrequencyMHz(String raw) {
        if (raw == null || raw.trim().isEmpty()) return -1;

        MetricTokens tokens = new MetricTokens(raw);
        if (!tokens.advance()) return -1;
        double value = tokens.number();
        if (!Double.isFinite(value) || value <= 0) return -1;
        if (value > 100000) return value / 1000000.0;
        if (value > 100) return value / 1000.0;
        return value;
    }

    private static String gpuFrequencyPath(String raw) {
        MetricTokens tokens = new MetricTokens(raw);
        return tokens.advance() && tokens.advance() ? tokens.value() : "";
    }

    static double parseGpuFrequencyMHz(String raw, String sourcePath) {
        if (raw == null) return -1;
        String value = raw.trim();
        if (sourcePath != null && !sourcePath.isEmpty() && value.endsWith(" " + sourcePath))
            value = value.substring(0, value.length() - sourcePath.length()).trim();
        else if (sourcePath != null && !sourcePath.isEmpty() && value.endsWith("\n" + sourcePath))
            value = value.substring(0, value.length() - sourcePath.length()).trim();
        return GpuFrequency.mhz(value, sourcePath);
    }

    static double parseGpuLoadPercent(String raw) {
        MetricTokens tokens = new MetricTokens(raw);
        if (!tokens.advance()) return -1;
        boolean percent = tokens.endsWithPercent();
        double busy;
        if (percent) {
            String first = tokens.value();
            try { busy = Double.parseDouble(first.substring(0, first.length() - 1)); }
            catch (NumberFormatException invalid) { return -1; }
        } else {
            busy = tokens.number();
        }
        if (!Double.isFinite(busy) || busy < 0) return -1;
        boolean second = tokens.advance();
        if (!second) return percent && busy <= 100 ? busy : -1;
        // A single value with an optional percent sign followed by a source path.
        if (!tokens.hasMore()) return busy <= 100 ? busy : -1;
        if (percent) return -1;
        boolean separatePercent = tokens.is("%");
        double total = separatePercent ? -1 : tokens.number();
        if (!tokens.advance() || tokens.hasMore() || !Double.isFinite(total)) return -1;
        if (total == -1 && busy <= 100) return busy;
        return total > 0 ? Math.max(0, Math.min(100, busy / total * 100.0)) : -1;
    }

    static final class GpuLoadReading {
        final String raw, path;
        final double percent;
        GpuLoadReading(String raw, String path, double percent) {
            this.raw = raw;
            this.path = path;
            this.percent = percent;
        }
    }

    private static final java.util.regex.Pattern GPU_LOAD_LINES = java.util.regex.Pattern.compile("\\R");
    static GpuLoadReading selectGpuLoad(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        java.util.regex.Matcher lines = GPU_LOAD_LINES.matcher(raw);
        int start = 0;
        while (start < raw.length()) {
            int end = lines.find() ? lines.start() : raw.length();
            String candidate = raw.substring(start, end).trim();
            start = end == raw.length() ? end : lines.end();
            int path = candidate.length();
            while (path > 0 && !MetricTokens.space(candidate.charAt(path - 1))) path--;
            if (path == 0 || !candidate.startsWith("/sys/", path)) continue;
            double percent = parseGpuLoadPercent(candidate);
            if (percent >= 0) return new GpuLoadReading(candidate, candidate.substring(path), percent);
        }
        return null;
    }

    static String firstValidGpuLoadCandidate(String raw) {
        GpuLoadReading selected = selectGpuLoad(raw);
        return selected == null ? "" : selected.raw;
    }

    private static final java.util.regex.Pattern SYSFS_PATH_PATTERN =
            java.util.regex.Pattern.compile("[A-Za-z0-9_./,-]+");

    private static String validateSysfsPath(String path) {
        if (path == null || path.isEmpty() ||
                (!path.startsWith("/sys/") && !GpuFrequency.allowedProc(path)) ||
                !SYSFS_PATH_PATTERN.matcher(path).matches() ||
                path.contains("..")) {
            return "";
        }
        return path;
    }

    private String between(String value, String start, String end) {
        int x = value.indexOf(start);
        if (x < 0) return "";

        x += start.length();
        int y = value.indexOf(end, x);

        return y < 0 ? "" : value.substring(x, y);
    }

    private boolean directBinderFpsEnabled() {
        return appSettings
                .getBoolean(ExperimentalLatencyTransport.PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED);
    }

    private void logBinderFps(String mode, long generation, String message) {
        if (timingEnabled && isFpsWorkerCurrent(fpsRunning, generation, fpsGeneration)
                && mode.equals(lastSamplingMode)) {
            android.util.Log.i("OnyxBinderFPS", mode + " [engine="
                    + Integer.toHexString(System.identityHashCode(this))
                    + ", worker=" + generation + "]: " + message);
        }
    }

    private FpsDetector.Shell displayFpsShell(FpsDetector.Shell base, int displayId,
                                             String mode, IOnyxUserService service) {
        return new FpsDetector.Shell() {
            private int stack = -1;
            private long lastStackAttempt = -1;
            private String snapshot;
            private long membershipAt = -1;
            private long retryAt = -1;
            private long directRetryAt = -1;
            private Object directLane;
            private String probePackage = "";
            private java.util.HashSet<String> membership = new java.util.HashSet<>();
            private long lastUnavailableLog = -1;
            private long lastStackRefresh = -1;

            @Override public void beginProbe(String pkg) {
                base.beginProbe(pkg);
                snapshot = null; // One fresh counter/discovery dump per detect pass, not a time-based guess.
                if (!pkg.equals(probePackage)) {
                    probePackage = pkg;
                    membershipAt = -1;
                    retryAt = -1;
                    membership.clear();
                }
            }

            private int resolveStack() throws Exception {
                if (stack >= 0) return stack;
                long now = android.os.SystemClock.elapsedRealtime();
                if (lastStackAttempt >= 0 && now - lastStackAttempt < 1500) return -1;
                lastStackAttempt = now;
                if ("ROOT".equals(mode)) {
                    stack = DisplayComposition.layerStack(fpsRootShell.exec(
                            "dumpsys display 2>/dev/null | grep 'DisplayInfo{'"), displayId);
                } else if ("WADB".equals(mode) && android.os.Build.VERSION.SDK_INT >= 30) {
                    WirelessAdbBackend backend = wadb;
                    Object token = backend == null ? null : backend.readyToken();
                    if (token == null || !base.probeCurrent()) return -1;
                    String value = backend.read(token, base::probeCurrent, c -> c.displayLayerStack(displayId));
                    if (value != null && WadbDisplayCommand.validId(value))
                        stack = Integer.parseInt(value);
                } else if (service != null) {
                    String value = service.getDisplayLayerStack(displayId);
                    if (value != null && value.matches("[0-9]{1,10}"))
                        stack = Integer.parseInt(value);
                }
                if (timingEnabled) android.util.Log.i("OnyxBinderFPS", mode + " display="
                        + displayId + " layerStack=" + stack);
                return stack;
            }

            private String composition() throws Exception {
                long now = android.os.SystemClock.elapsedRealtime();
                if (snapshot != null) return snapshot;
                if (retryAt > now) return "";
                int target = resolveStack();
                if (target < 0) return "";
                String value = null;
                long started = perfStart();
                try {
                    if ("ROOT".equals(mode)) {
                        RootShell helper = rootHelperReady ? rootHelperShell : null;
                        RootForegroundReplies lane = helper == null ? null : helper.heavyFpsReplies;
                        if (directLane != lane) {
                            directLane = lane;
                            directRetryAt = -1;
                        }
                        if (lane != null && directBinderFpsEnabled() && now >= directRetryAt) {
                            base.probeStats().add(FpsProbeStats.Event.COMPOSITION_DIRECT);
                            value = helper.execHeavyFps("D\t" + target, lane);
                            if (DisplayComposition.failed(value)) directRetryAt =
                                    android.os.SystemClock.elapsedRealtime() + 15_000;
                        }
                        if (DisplayComposition.failed(value)) {
                            base.probeStats().add(FpsProbeStats.Event.COMPOSITION_FALLBACK);
                            value = DisplayComposition.selectOrError(base.surfaceFlingerDump(), target);
                        }
                    } else if ("WADB".equals(mode) && android.os.Build.VERSION.SDK_INT >= 30) {
                        WirelessAdbBackend backend = wadb;
                        Object token = backend == null ? null : backend.readyToken();
                        if (token != null && base.probeCurrent())
                            value = backend.read(token, base::probeCurrent,
                                    c -> c.displayComposition(target, directBinderFpsEnabled()));
                    } else if (service != null) {
                        value = service.getDisplayComposition(target, directBinderFpsEnabled());
                    }
                } finally {
                    perfEnd("OnyxFpsPerf", mode + "/display-composition", started);
                }
                long finished = android.os.SystemClock.elapsedRealtime();
                snapshot = DisplayComposition.failed(value) ? "" : value;
                membership.clear();
                for (String layer : DisplayComposition.layers(snapshot).split("\n"))
                    if (!layer.isEmpty()) membership.add(layer);
                membershipAt = finished;
                if (snapshot.isEmpty()) {
                    retryAt = finished + 1000;
                    if (timingEnabled && (lastUnavailableLog < 0 || finished - lastUnavailableLog >= 5000)) {
                        lastUnavailableLog = finished;
                        android.util.Log.w("OnyxBinderFPS", mode + " display=" + displayId
                                + " layerStack=" + target + " composition="
                                + (DisplayComposition.failed(value) ? "unavailable" : "empty"));
                    }
                    if (DisplayComposition.failed(value)
                            && (lastStackRefresh < 0 || finished - lastStackRefresh >= 10_000)) {
                        stack = -1; // Retry mapping only after a failure, not each poll.
                        lastStackRefresh = finished;
                    }
                }
                return snapshot;
            }

            @Override public boolean displayScoped() { return true; }
            @Override public String renderingHierarchy() throws Exception {
                return base.renderingHierarchy();
            }
            @Override public boolean probeCurrent() { return base.probeCurrent(); }
            @Override public boolean preferSharedLayerDiscovery() { return true; }
            @Override public FpsProbeStats probeStats() { return base.probeStats(); }
            @Override public String surfaceFlingerDump() throws Exception { return composition(); }
            @Override public String surfaceFlingerLayers() throws Exception {
                return DisplayComposition.layers(composition());
            }
            @Override public String surfaceFlingerLatency(String layerName) throws Exception {
                long now = android.os.SystemClock.elapsedRealtime();
                // Validate warm returns immediately and steady cached names every
                // five seconds. Normal latency polling remains lightweight.
                if (membershipAt < 0 || now - membershipAt >= 5000) {
                    composition();
                    base.probeStats().add(FpsProbeStats.Event.COMPOSITION_REVALIDATE);
                }
                if (!membership.contains(layerName)) return "";
                return base.surfaceFlingerLatency(layerName);
            }
            @Override public String surfaceFlingerTimeStatsDump() throws Exception {
                return base.surfaceFlingerTimeStatsDump();
            }
            // Default counter and TimeStats snapshot use only scoped composition.
        };
    }

    private FpsDetector.Shell rootFpsShell(final RootShell sh, long generation) {
        ExperimentalLatencyTransport transport = new ExperimentalLatencyTransport(
                message -> logBinderFps("ROOT", generation, message));
        FpsProbeStats stats = new FpsProbeStats();
        transport.setStats(stats);
        ExperimentalCounterTransport counterTransport = new ExperimentalCounterTransport(
                android.os.SystemClock::elapsedRealtime, stats,
                message -> logBinderFps("ROOT", generation, message));
        ExperimentalRootLayerListTransport listTransport = new ExperimentalRootLayerListTransport(
                android.os.SystemClock::elapsedRealtime, stats,
                message -> logBinderFps("ROOT", generation, message));
        return new FpsDetector.Shell() {
            @Override public FpsProbeStats probeStats() { return stats; }
            @Override public String gfxInfo(String pkg) {
                String command = GfxInfoFallback.command(pkg);
                return command == null ? "" : sh.exec(command + " | head -c " + (GfxInfoFallback.MAX_CHARS + 1));
            }
            @Override public String renderingHierarchy() throws Exception {
                return sh.exec("dumpsys SurfaceFlinger --list 2>/dev/null");
            }

            @Override public String surfaceFlingerDump() throws Exception {
                return timedRead("OnyxFpsPerf", "ROOT/counter-dump", () -> {
                    String out = sh.exec("dumpsys SurfaceFlinger 2>/dev/null");
                    return out == null ? "" : out;
                });
            }
            @Override public SfCounterReading surfaceFlingerCounter(String pkg) throws Exception {
                RootShell helper = rootHelperReady ? rootHelperShell : null;
                RootForegroundReplies lane = helper == null ? null : helper.heavyFpsReplies;
                counterTransport.setConnection(lane);
                return counterTransport.read(directBinderFpsEnabled() && lane != null, pkg,
                        () -> !frameCaptureActive && !frameCaptureRequested,
                        () -> counterForegroundTransition(pkg),
                        () -> SfCounterReading.decodeDirect(timedRead("OnyxFpsPerf", "ROOT/binder-counter",
                                () -> helper.execHeavyFps("C\t" + pkg, lane)), pkg),
                        () -> SfCounterReading.parse(surfaceFlingerDump(), pkg));
            }

            @Override public String surfaceFlingerLayers() throws Exception {
                RootShell helper = rootHelperReady ? rootHelperShell : null;
                RootForegroundReplies lane = helper == null ? null : helper.heavyFpsReplies;
                listTransport.setConnection(lane);
                return listTransport.read(directBinderFpsEnabled() && lane != null,
                        () -> timedRead("OnyxFpsPerf", "ROOT/binder-layer-list",
                                () -> helper.execHeavyFps("S", lane)),
                        () -> timedRead("OnyxFpsPerf", "ROOT/layer-list", () -> {
                            String out = sh.exec("dumpsys SurfaceFlinger --list 2>/dev/null | grep -iE 'SurfaceView|VRI-|/'");
                            return out == null ? "" : out;
                        }));
            }
            @Override public boolean preferSharedLayerDiscovery() {
                return directBinderFpsEnabled() && rootHelperReady && rootHelperShell != null;
            }
            @Override public boolean fastStartupRecovery() {
                return preferSharedLayerDiscovery();
            }
            @Override public String surfaceFlingerLatency(String layerName) throws Exception {
                RootShell helper = rootHelperShell;
                transport.setConnection(helper);
                transport.setRecordingEpoch(frameCaptureEpoch);
                return transport.read(directBinderFpsEnabled() && rootHelperReady && helper != null,
                        !frameCaptureActive && !frameCaptureRequested, layerName, () -> timedRead("OnyxFpsPerf", "ROOT/binder-latency",
                                () -> SurfaceFlingerBinderDump.safeLayer(layerName)
                                ? helper.exec("L\t" + layerName)
                                : ExperimentalLatencyTransport.ERROR_PREFIX + "unsupported layer name"),
                        () -> {
                            return timedRead("OnyxFpsPerf", "ROOT/dumpsys-latency", () -> {
                                String out = sh.exec("dumpsys SurfaceFlinger --latency " + shellQuote(layerName));
                                return out == null ? "" : out;
                            });
                        });
            }
            @Override public String surfaceFlingerLayerLatencySnapshot(
                    String packageName, boolean blastOnly) throws Exception {
                return timedRead("OnyxFpsPerf", "ROOT/layer-snapshot", () -> {
                    String out = sh.exec(FpsDetector.buildSurfaceFlingerLayerLatencyScript(packageName, blastOnly));
                    return out == null ? "" : out;
                });
            }
            @Override public String surfaceFlingerTimeStatsDump() {
                String out = sh.exec(
                        "dumpsys SurfaceFlinger --timestats -maxlayers 64 -dump 2>/dev/null");
                return out == null ? "" : out;
            }
            @Override public String surfaceFlingerTimeStatsSnapshot() throws Exception {
                return timedRead("OnyxFpsPerf", "ROOT/timestats-snapshot", () -> {
                    String out = sh.exec(
                            "echo __ONYX_LAYERS__; " +
                                    "dumpsys SurfaceFlinger --list 2>/dev/null; " +
                                    "echo __ONYX_TIMESTATS__; " +
                                    "dumpsys SurfaceFlinger --timestats -maxlayers 64 -dump 2>/dev/null");
                    return out == null ? "" : out;
                });
            }
        };
    }

    private FpsDetector.Shell shizukuFpsShell(IOnyxUserService service, long generation) {
        ExperimentalLatencyTransport transport = new ExperimentalLatencyTransport(
                message -> logBinderFps("SHIZUKU", generation, message));
        FpsProbeStats stats = new FpsProbeStats();
        transport.setStats(stats);
        ExperimentalCounterTransport counterTransport = new ExperimentalCounterTransport(
                android.os.SystemClock::elapsedRealtime, stats,
                message -> logBinderFps("SHIZUKU", generation, message));
        return new FpsDetector.Shell() {
            @Override public FpsProbeStats probeStats() { return stats; }
            private boolean directListVerified;
            private long directListRetryAt;
            private int childStack = -1;
            private long childStackAt = -1;
            private boolean childCompositionReported;

            @Override public String gfxInfo(String pkg) throws Exception {
                return service.getGfxInfo(pkg);
            }
            @Override public String renderingHierarchy() throws Exception {
                return service.getRenderingHierarchy();
            }

            // The generic Shizuku dump is capped at 100 KiB. On larger dumps
            // the composition section can be missing. Use the same privileged
            // compact parser as the scoped-display adapter instead.
            @Override public String renderingChildComposition() throws Exception {
                long now = android.os.SystemClock.elapsedRealtime();
                if (childStackAt < 0 || now - childStackAt >= (childStack < 0 ? 2000 : 10000)) {
                    childStackAt = now;
                    childStack = -1;
                    String value = service.getDisplayLayerStack(android.view.Display.DEFAULT_DISPLAY);
                    if (WadbDisplayCommand.validId(value)) childStack = Integer.parseInt(value);
                }
                if (childStack >= 0) {
                    final int stack = childStack;
                    String compact = timedRead("OnyxFpsPerf", "SHIZUKU/child-composition",
                            () -> service.getDisplayComposition(stack, directBinderFpsEnabled()));
                    if (!DisplayComposition.failed(compact) && !compact.isEmpty()) {
                        if (!childCompositionReported) {
                            childCompositionReported = true;
                            logBinderFps("SHIZUKU", generation, "Verified compact child composition stack=" + stack);
                        }
                        return compact;
                    }
                    childStack = -1;
                    childStackAt = android.os.SystemClock.elapsedRealtime();
                }
                return FpsDetector.Shell.super.renderingChildComposition();
            }

            @Override public String surfaceFlingerDump() throws Exception {
                return timedRead("OnyxFpsPerf", "SHIZUKU/counter-dump", service::getSurfaceFlingerDump);
            }
            @Override public SfCounterReading surfaceFlingerCounter(String pkg) throws Exception {
                return counterTransport.read(directBinderFpsEnabled(), pkg,
                        () -> !frameCaptureActive && !frameCaptureRequested,
                        () -> counterForegroundTransition(pkg),
                        () -> SfCounterReading.decodeDirect(timedRead("OnyxFpsPerf", "SHIZUKU/binder-counter",
                                () -> service.getSurfaceFlingerCounterDirect(pkg)), pkg),
                        () -> SfCounterReading.parse(surfaceFlingerDump(), pkg));
            }
            @Override public String surfaceFlingerLayers() throws Exception {
                long now = android.os.SystemClock.elapsedRealtime();
                if (!directBinderFpsEnabled()) {
                    directListVerified = false;
                    directListRetryAt = 0;
                } else if (now >= directListRetryAt) {
                    String direct = null;
                    try {
                        stats.add(FpsProbeStats.Event.DIRECT_LIST);
                        direct = timedRead("OnyxFpsPerf", "SHIZUKU/binder-layer-list",
                                service::getSurfaceFlingerLayersDirect);
                    } catch (Exception | LinkageError ignored) {
                        if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    }
                    if (Thread.currentThread().isInterrupted()) throw new InterruptedException();
                    if (direct != null && !direct.trim().isEmpty()
                            && !direct.contains(ExperimentalLatencyTransport.ERROR_PREFIX)
                            && !direct.toLowerCase(java.util.Locale.ROOT).contains("permission denial")) {
                        if (directListVerified) return direct;
                        // Verify ordered layer names once per adapter before using
                        // direct listing. A changing list is not proof of parity.
                        stats.add(FpsProbeStats.Event.LIST_VERIFY);
                        stats.add(FpsProbeStats.Event.LEGACY_LIST);
                        String legacy = timedRead("OnyxFpsPerf", "SHIZUKU/layer-list", service::getSurfaceFlingerLayers);
                        if (direct.trim().equals(legacy == null ? "" : legacy.trim())) {
                            directListVerified = true;
                            stats.add(FpsProbeStats.Event.LIST_VERIFIED);
                            logBinderFps("SHIZUKU", generation, "Verified direct Binder layer list");
                        } else {
                            stats.add(FpsProbeStats.Event.LIST_FALLBACK);
                            directListRetryAt = now + 5_000;
                        }
                        return legacy;
                    }
                    stats.add(FpsProbeStats.Event.LIST_FALLBACK);
                    directListVerified = false;
                    directListRetryAt = now + 5_000;
                }
                stats.add(FpsProbeStats.Event.LEGACY_LIST);
                return timedRead("OnyxFpsPerf", "SHIZUKU/layer-list", service::getSurfaceFlingerLayers);
            }
            @Override public boolean preferSharedLayerDiscovery() {
                return directBinderFpsEnabled();
            }
            @Override public boolean fastStartupRecovery() {
                return preferSharedLayerDiscovery();
            }
            @Override public String surfaceFlingerLatency(String layerName) throws Exception {
                transport.setRecordingEpoch(frameCaptureEpoch);
                return transport.read(directBinderFpsEnabled(),
                        !frameCaptureActive && !frameCaptureRequested, layerName,
                        () -> timedRead("OnyxFpsPerf", "SHIZUKU/binder-latency",
                                () -> service.getSurfaceFlingerLatencyDirect(layerName)),
                        () -> timedRead("OnyxFpsPerf", "SHIZUKU/dumpsys-latency",
                                () -> service.getSurfaceFlingerLatency(layerName)));
            }
            @Override public String surfaceFlingerLayerLatencySnapshot(
                    String packageName, boolean blastOnly) throws Exception {
                return timedRead("OnyxFpsPerf", "SHIZUKU/layer-snapshot",
                        () -> service.getSurfaceFlingerLayerLatencySnapshot(packageName, blastOnly));
            }
            @Override public String surfaceFlingerTimeStatsDump() throws Exception {
                return service.getSurfaceFlingerTimeStatsDump();
            }
            @Override public String surfaceFlingerTimeStatsSnapshot() throws Exception {
                return timedRead("OnyxFpsPerf", "SHIZUKU/timestats-snapshot",
                        service::getSurfaceFlingerTimeStatsSnapshot);
            }
        };
    }

    private static String shellQuote(String value) {
        return "'" + value.replace("'", "'\\''") + "'";
    }

    static void applyLiveFps(Sample sample, FpsDetector.Result result) {
        if (result == null || !result.valid() || result.estimated()) {
            clearFps(sample);
            if (isEstimate(result)) sample.estimatedFps = result.fps;
            return;
        }
        sample.estimatedFps = -1;
        sample.fps = result.fps;
        sample.fpsSource = result.source;
        sample.averageFrameTimeMs = result.averageFrameTimeMs;
        sample.frameTimeStdDevMs = result.frameTimeStdDevMs;
        sample.stutterCount = result.stutterCount;
    }

    private static void clearFps(Sample sample) {
        sample.estimatedFps = -1;
        sample.fps = -1;
        sample.fpsSource = "none";
        sample.averageFrameTimeMs = -1;
        sample.frameTimeStdDevMs = -1;
        sample.stutterCount = -1;
        sample.frameRefreshPeriodMs = -1;
    }

    private static final int ROOT_OUTPUT_LIMIT = 2_000_000;
    // The layer list is small (a few hundred bytes per layer) but must never be
    // truncated: it decides which FPS source is used, and a cut-off list
    // silently hides the game's layer.
    private static final int ROOT_LAYER_LIST_LIMIT = 8_000_000;
    private static final long ROOT_COMMAND_TIMEOUT_MS = 8_000;

    // Two independent su shells so slow FPS dumpsys calls never block the
    // metrics read (and vice versa).
    private final RootShell mainRootShell = new RootShell("OnyxRootShellReader");
    private final RootShell fpsRootShell = new RootShell("OnyxRootFpsShellReader");

    private String rootCommand(String command) {
        return mainRootShell.exec(command);
    }

    void closeRootShell() {
        // This is also called on every non-ROOT sample. Do not cancel a live
        // Shizuku notification here; mode/owner generation guards handle handoff.
        mainRootShell.close();
        fpsRootShell.close();
        closeRootHelper();
    }

    /**
     * One reusable authorized su shell for successive commands.
     * Unique end markers keep each command's output isolated.
     */
    private static final class RootShell {
        private final String readerName;
        private final Object lock = new Object();
        private final Object pipeLock = new Object();
        private final Object foregroundLock = new Object();
        private RootForegroundReplies foregroundReplies;
        private final Object heavyFpsLock = new Object();
        private volatile RootForegroundReplies heavyFpsReplies;
        private Process process;
        private java.io.BufferedWriter writer;
        private java.util.concurrent.BlockingQueue<ShellReplyCollector.Reply> replies;
        private ShellReplyCollector collector;
        private Thread reader;
        private long commandId;
        private volatile Runnable taskChanged;
        private volatile boolean retired;
        private java.util.function.BooleanSupplier timingEnabled;
        private PerformanceTimings timings;

        private final String[] launchCommand;   // null = plain interactive "su"
        private final long timeoutMs;

        RootShell(String readerName) {
            this(readerName, null, ROOT_COMMAND_TIMEOUT_MS);
        }

        RootShell(String readerName, String[] launchCommand, long timeoutMs) {
            this.readerName = readerName;
            this.launchCommand = launchCommand;
            this.timeoutMs = timeoutMs;
        }

        String exec(String command) {
            if (command == null || command.isEmpty()) return null;

            boolean measure = timingEnabled != null && timingEnabled.getAsBoolean();
            long waiting = measure ? android.os.SystemClock.elapsedRealtimeNanos() : 0;
            synchronized (lock) {
                if (retired) return null;
                long started = measure ? android.os.SystemClock.elapsedRealtimeNanos() : 0;
                try {
                    java.util.concurrent.BlockingQueue<ShellReplyCollector.Reply> commandReplies;
                    synchronized (pipeLock) {
                        ensureLocked();
                        commandReplies = replies;
                        long id = ++commandId;
                        String marker = launchCommand != null ? RootMetricsHelper.END_MARKER
                                : "__ONYX_ROOT_DONE_" + id + "__";
                        collector.expect(marker);
                        writer.write(command);
                        writer.newLine();
                        if (launchCommand == null) {
                            writer.write("printf '\\n%s\\n' '" + marker + "'");
                            writer.newLine();
                        }
                        writer.flush();
                    }

                    ShellReplyCollector.Reply reply = commandReplies.poll(
                            timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
                    if (reply == null) {
                        throw new java.util.concurrent.TimeoutException("Root command timed out");
                    }
                    if (reply.eof) {
                        throw new java.io.IOException("Root shell exited");
                    }
                    return reply.output;
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    synchronized (pipeLock) { destroyLocked(); }
                    return null;
                } catch (Exception ignored) {
                    synchronized (pipeLock) { destroyLocked(); }
                    return null;
                } finally {
                    if (measure && timingEnabled.getAsBoolean()) {
                        long finished = android.os.SystemClock.elapsedRealtimeNanos();
                        String kind = command.startsWith("L\t") ? "fps"
                                : command.startsWith("M\t") || command.startsWith("P\t") ? "metrics"
                                : command.equals("PING") ? "startup" : "foreground";
                        timings.record("OnyxHelperPerf", kind + "/wait", started - waiting);
                        timings.record("OnyxHelperPerf", kind + "/exec", finished - started);
                    }
                }
            }
        }

        private static final java.util.regex.Pattern FOREGROUND_CMD_PATTERN =
                java.util.regex.Pattern.compile("[FTEQVW]|D:[0-9]{1,10}:[FTEQVWAR]");

        String execForeground(String command) {
            if (launchCommand == null || command == null || !FOREGROUND_CMD_PATTERN.matcher(command).matches()) return null;
            boolean measure = timingEnabled != null && timingEnabled.getAsBoolean();
            long waiting = measure ? android.os.SystemClock.elapsedRealtimeNanos() : 0;
            synchronized (foregroundLock) {
                long started = measure ? android.os.SystemClock.elapsedRealtimeNanos() : 0;
                RootForegroundReplies channel = null;
                RootForegroundReplies.Pending pending = null;
                try {
                    synchronized (pipeLock) {
                        // Never restart a helper from this optional lane; the normal
                        // telemetry lane owns startup, failure and reconnection.
                        if (retired || process == null || writer == null || reader == null
                                || !reader.isAlive() || foregroundReplies == null) return null;
                        channel = foregroundReplies;
                        pending = channel.begin(++commandId);
                        writer.write("G\t" + pending.id + "\t" + command);
                        writer.newLine();
                        writer.flush();
                    }
                    return pending.await(ForegroundLookupPolicy.ROOT_FOREGROUND_REPLY_MS);
                } catch (java.util.concurrent.TimeoutException timeout) {
                    return ExperimentalLatencyTransport.ERROR_PREFIX + "foreground helper reply timeout";
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return null;
                } catch (Exception ignored) {
                    return null;
                } finally {
                    if (channel != null && pending != null) channel.end(pending);
                    if (measure && timingEnabled.getAsBoolean()) {
                        long finished = android.os.SystemClock.elapsedRealtimeNanos();
                        timings.record("OnyxHelperPerf", "foreground/wait", started - waiting);
                        timings.record("OnyxHelperPerf", "foreground/exec", finished - started);
                    }
                }
            }
        }

        // Preserve counter failure causes without changing the layer-list lane's
        // null/fallback behavior or the helper request protocol.
        private static String heavyFpsFailure(String command, String reason) {
            return command != null && command.startsWith("C\t")
                    ? ExperimentalLatencyTransport.ERROR_PREFIX + reason : null;
        }

        String execHeavyFps(String command, RootForegroundReplies expected) throws InterruptedException {
            if (launchCommand == null || expected == null || !RootFpsReplyCodec.validCommand(command))
                return heavyFpsFailure(command, "heavy FPS lane or command unavailable");
            boolean measure = timingEnabled != null && timingEnabled.getAsBoolean();
            long waiting = measure ? android.os.SystemClock.elapsedRealtimeNanos() : 0;
            synchronized (heavyFpsLock) {
                long started = measure ? android.os.SystemClock.elapsedRealtimeNanos() : 0;
                RootForegroundReplies.Pending pending = null;
                try {
                    synchronized (pipeLock) {
                        // Optional lane never starts, destroys or restarts the metrics helper.
                        if (retired || heavyFpsReplies != expected)
                            return heavyFpsFailure(command, "heavy FPS helper connection replaced");
                        if (process == null || writer == null || reader == null || !reader.isAlive())
                            return heavyFpsFailure(command, "heavy FPS helper unavailable");
                        pending = expected.begin(++commandId);
                        writer.write("H\t" + pending.id + "\t" + command);
                        writer.newLine();
                        writer.flush();
                    }
                    String encoded = pending.await(1_500);
                    if (retired || heavyFpsReplies != expected)
                        return heavyFpsFailure(command, "heavy FPS helper connection replaced");
                    if (encoded == null) return heavyFpsFailure(command, "heavy FPS reply lane closed");
                    String decoded = RootFpsReplyCodec.decode(encoded);
                    return decoded == null ? heavyFpsFailure(command, "invalid heavy FPS reply frame") : decoded;
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw interrupted;
                } catch (java.util.concurrent.TimeoutException timeout) {
                    return heavyFpsFailure(command, "heavy FPS reply timeout");
                } catch (Exception failure) {
                    return heavyFpsFailure(command, "heavy FPS " + failure.getClass().getSimpleName());
                } finally {
                    if (pending != null) expected.end(pending);
                    if (measure && timingEnabled.getAsBoolean()) {
                        long finished = android.os.SystemClock.elapsedRealtimeNanos();
                        timings.record("OnyxHelperPerf", "heavy-fps/wait", started - waiting);
                        timings.record("OnyxHelperPerf", "heavy-fps/exec", finished - started);
                    }
                }
            }
        }

        void retire() {
            retired = true;
            taskChanged = null;
            close();
        }

        void close() {
            synchronized (lock) {
                synchronized (pipeLock) { destroyLocked(); }
            }
        }

        private void ensureLocked() throws Exception {
            if (process != null && writer != null
                    && replies != null && collector != null && reader != null
                    && reader.isAlive()) {
                return;
            }

            destroyLocked();
            Process p = new ProcessBuilder(
                    launchCommand != null ? launchCommand : new String[]{"su"})
                    .redirectErrorStream(true)
                    .start();
            final java.util.concurrent.BlockingQueue<ShellReplyCollector.Reply> q =
                    new java.util.concurrent.ArrayBlockingQueue<>(2);
            final ShellReplyCollector activeCollector = new ShellReplyCollector(ROOT_OUTPUT_LIMIT);
            final RootForegroundReplies activeForeground = launchCommand == null
                    ? null : new RootForegroundReplies();
            final RootForegroundReplies activeHeavyFps = launchCommand == null
                    ? null : new RootForegroundReplies(RootFpsReplyCodec.PREFIX);
            final java.io.BufferedReader r = new java.io.BufferedReader(
                    new InputStreamReader(p.getInputStream(),
                            StandardCharsets.UTF_8));

            Thread readerThread = new Thread(() -> {
                try {
                    String line;
                    while ((line = r.readLine()) != null) {
                        if (launchCommand != null && RootMetricsHelper.TASK_CHANGED_MARKER.equals(line)) {
                            Runnable notify = taskChanged;
                            if (notify != null) {
                                try { notify.run(); } catch (RuntimeException ignored) {}
                            }
                            continue;
                        }
                        if (activeForeground != null && activeForeground.accept(line)) continue;
                        if (activeHeavyFps != null && activeHeavyFps.accept(line)) continue;
                        ShellReplyCollector.Reply reply = activeCollector.acceptLine(line);
                        if (reply != null) q.put(reply);
                    }
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                } catch (Exception ignored) {
                } finally {
                    try { r.close(); } catch (Exception ignored) {}
                    if (activeForeground != null) activeForeground.close();
                    if (activeHeavyFps != null) activeHeavyFps.close();
                    q.offer(ShellReplyCollector.EOF);
                }
            }, readerName);
            readerThread.setDaemon(true);
            readerThread.start();

            process = p;
            writer = new java.io.BufferedWriter(
                    new java.io.OutputStreamWriter(
                            p.getOutputStream(), StandardCharsets.UTF_8));
            replies = q;
            collector = activeCollector;
            foregroundReplies = activeForeground;
            heavyFpsReplies = activeHeavyFps;
            reader = readerThread;
        }

        private void destroyLocked() {
            if (foregroundReplies != null) foregroundReplies.close();
            foregroundReplies = null;
            if (heavyFpsReplies != null) heavyFpsReplies.close();
            heavyFpsReplies = null;
            if (writer != null) {
                try {
                    writer.write("exit");
                    writer.newLine();
                    writer.flush();
                } catch (Exception ignored) {
                }
                try {
                    writer.close();
                } catch (Exception ignored) {
                }
            }
            if (process != null) {
                try {
                    // Allow the helper to consume exit before killing its su wrapper.
                    if (launchCommand == null || !process.waitFor(
                            250, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                        process.destroy();
                        if (!process.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS))
                            process.destroyForcibly();
                    }
                } catch (Exception ignored) {
                    process.destroyForcibly();
                }
            }
            if (reader != null) {
                reader.interrupt();
            }
            process = null;
            writer = null;
            replies = null;
            collector = null;
            reader = null;
        }
    }

    private boolean checkRootAccess() {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", "id")
                    .redirectErrorStream(true)
                    .start();
            try { process.getOutputStream().close(); } catch (Exception ignored) {}

            boolean finished = process.waitFor(
                    2, java.util.concurrent.TimeUnit.SECONDS);

            if (finished) {
                try (BufferedReader reader = new BufferedReader(
                        new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                    String output = reader.readLine();
                    return output != null && output.contains("uid=0");
                }
            }

            process.destroyForcibly();
            process.waitFor(500, java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Exception ignored) {
        } finally {
            if (process != null) {
                try { process.getInputStream().close(); } catch (Exception ignored) {}
                try { process.getErrorStream().close(); } catch (Exception ignored) {}
                try { process.getOutputStream().close(); } catch (Exception ignored) {}
                process.destroyForcibly();
            }
        }

        return false;
    }

    /** Resolve access for the hardware profile without starting telemetry or
     * resetting the sampling engine's transport state. Call off the UI thread. */
    String hardwareProfileMode() {
        if (android.os.Build.VERSION.SDK_INT >= 30 && WirelessAdbBackend.selectedForDisplay(context))
            return "WADB";
        String mode = probeNormalAccessMode();
        return "ANDROID".equals(mode) && !rootAccess.hasCompletedCheck() ? "CHECKING" : mode;
    }

    long hardwareProfileRecheckDelay(String mode) {
        // Selected WADB is preference-driven, not transport-driven. Normal
        // root checks keep their existing deadlines; Shizuku can revoke access
        // without a callback, so retain a low-frequency compatibility check.
        if ("WADB".equals(mode)) return 0;
        long rootDelay = rootAccess.nextCheckDelay(android.os.SystemClock.elapsedRealtime());
        return "ROOT".equals(mode) ? rootDelay : Math.min(5000, rootDelay);
    }

    /** A scan must not save a NONE profile while the root check is pending. */
    String awaitHardwareProfileMode(java.util.function.BooleanSupplier cancelled) {
        long deadline = android.os.SystemClock.elapsedRealtime() + 3500;
        String mode;
        do {
            if (cancelled.getAsBoolean()) return "CHECKING";
            mode = hardwareProfileMode();
            if (!"CHECKING".equals(mode)) return mode;
            try { Thread.sleep(100); }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return "CHECKING";
            }
        } while (android.os.SystemClock.elapsedRealtime() < deadline);
        return "CHECKING";
    }

    private String probeNormalAccessMode() {
        long now = android.os.SystemClock.elapsedRealtime();

        // Detect permission revocation as well as binder death. Keep the normal
        // low-frequency root checks except for a bounded recovery window.
        // Preserve the root fast path: no Shizuku IPC on every rooted sample.
        boolean rootBeforeProbe = rootAccess.hasRoot();
        boolean shizukuAvailable = !rootBeforeProbe && Shizuku.pingBinder()
                && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        if (!rootBeforeProbe) rootAccess.observeShizuku(shizukuAvailable, now);
        long probeGeneration = rootAccess.dueGeneration(now);
        if (probeGeneration != RootAccessProbeState.NOT_DUE) {
            RootProbeRunner.startIfIdle(rootProbeInProgress, () -> {
                boolean hasRoot = checkRootAccess();
                rootAccess.complete(probeGeneration, hasRoot,
                        android.os.SystemClock.elapsedRealtime());
                HardwareProfileEvents.ACCESS.fire();
            });
        }

        String mode;
        if (rootAccess.hasRoot()) {
            mode = "ROOT";
        } else if (shizukuAvailable || (rootBeforeProbe && Shizuku.pingBinder()
                && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED)) {
            mode = "SHIZUKU";
        } else {
            mode = "ANDROID";
        }

        return mode;
    }

    private String detectMonitoringMode() {
        String mode = probeNormalAccessMode();
        cachedMonitoringMode = mode;
        lastModeCheckMs = android.os.SystemClock.elapsedRealtime();
        if (!"ROOT".equals(mode)) {
            closeRootShell();
        }
        return mode;
    }
}
