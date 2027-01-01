package com.onyx.perfmonitor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.SharedPreferences;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import rikka.shizuku.Shizuku;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.graphics.LinearGradient;
import android.graphics.Path;
import android.graphics.Shader;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class FloatingFpsService extends Service {
    public static final String ACTION_TOGGLE =
            "com.onyx.perfmonitor.TOGGLE_SESSION";
    public static final String ACTION_START_RECORDING =
            "com.onyx.perfmonitor.START_RECORDING";
    public static final String ACTION_STOP_RECORDING =
            "com.onyx.perfmonitor.STOP_RECORDING";
    static final String ACTION_LOCK_OVERLAY = "com.onyx.perfmonitor.LOCK_OVERLAY";
    static final String ACTION_UNLOCK_OVERLAY = "com.onyx.perfmonitor.UNLOCK_OVERLAY";
    static final String ACTION_NOTIFICATION_START = "com.onyx.perfmonitor.NOTIFICATION_START";
    static final String ACTION_NOTIFICATION_STOP = "com.onyx.perfmonitor.NOTIFICATION_STOP";
    static final String ACTION_STOP_APP_RECORDING = "com.onyx.perfmonitor.STOP_APP_RECORDING";
    static final String PREF_OVERLAY_LOCKED = OverlayProfileStore.LOCKED;
    public static final String ACTION_RECORDING_STATE_CHANGED =
            "com.onyx.perfmonitor.RECORDING_STATE_CHANGED";
    public static final String SESSION_OWNER_APP = "app";
    public static final String SESSION_OWNER_OVERLAY = "overlay";
    public static final String SESSION_OWNER_NONE = "none";
    public static final String ACTION_ENGINE_HANDOFF =
            "com.onyx.perfmonitor.ENGINE_HANDOFF";
    public static final String ACTION_ENGINE_STOP =
            "com.onyx.perfmonitor.ENGINE_STOP";
    /** Boolean extra on ACTION_ENGINE_HANDOFF: also re-add the overlay window. */
    public static final String EXTRA_REATTACH = "reattach";
    static final String ACTION_SHOW_OVERLAY = "com.onyx.perfmonitor.SHOW_OVERLAY";
    static final String ACTION_HIDE_OVERLAY = "com.onyx.perfmonitor.HIDE_OVERLAY";
    static final String ACTION_OVERLAY_STATE_CHANGED = "com.onyx.perfmonitor.OVERLAY_STATE_CHANGED";
    static final String ACTION_DISPLAY_TARGET = "com.onyx.perfmonitor.DISPLAY_TARGET";
    private int activityDisplayHint = android.view.Display.DEFAULT_DISPLAY;
    private long lastReattachRequestMs = 0;

    private static final String CHANNEL = "fps_overlay";
    private static final int NOTIFICATION_ID = 71;
    private static final int IDLE_NOTIFICATION_ID = 76;
    private boolean parkingHidden;
    private static boolean serviceAlive;
    static final String PREFS = "overlay_settings";
    static final String MANUAL_HIDE = "auto_hidden_package";

    private static final int DIVIDER = Color.argb(45, 255, 255, 255);

    private static final int STYLE_CLASSIC = 0;
    private static final int STYLE_STRIP = 1;
    private int currentStyle = -1;
    private String currentFontId;
    private Typeface overlayFont = Typeface.DEFAULT;

    private String selectedOverlayFont() {
        return effectiveOverlay.getString(OverlayProfileStore.FONT, OverlayFonts.DEFAULT);
    }

    private void updateOverlayFont() {
        String id = selectedOverlayFont();
        if (!id.equals(currentFontId)) {
            currentFontId = id;
            overlayFont = OverlayFonts.resolve(this, id);
        }
    }

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final BenchmarkTimer benchmark = new BenchmarkTimer(handler);

    private final ExecutorService samplingExecutor =
            Executors.newSingleThreadExecutor();
    private MonitoringEngine monitoringEngine;

    /**
     * False only when a completed hardware path scan found no data source for
     * this metric in the current access mode. The saved overlay preference is
     * never changed; the row just is not drawn while there is nothing to show.
     */
    private boolean overlayMetricAvailable(String metric) {
        MonitoringEngine engine = monitoringEngine;
        String mode = HardwarePathProfileManager.presentationMode(
                engine == null ? "ANDROID" : engine.getMonitoringMode(),
                android.os.Build.VERSION.SDK_INT >= 30 && WirelessAdbBackend.selectedForDisplay(this));
        return HardwarePathProfileManager.get(this).support(mode, metric)
                != HardwarePathProfile.Support.UNSUPPORTED;
    }
    private OverlayMetricsStore overlayMetricsStore;
    private OverlaySessionRecorder sessionRecorder;
    private volatile boolean backgroundSamplingEnabled = false;
    private volatile boolean screenInteractive = true;
    private boolean screenReceiverRegistered;
    private boolean backgroundSampleInFlight;
    private boolean resumeTickPending;
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            syncScreenState();
            if (Intent.ACTION_USER_PRESENT.equals(intent.getAction()) && canWatch()) checkWatch();
        }
    };

    private boolean overlayRecordingActive() {
        return sessionPrefs != null && sessionPrefs.getBoolean("recording", false)
                && SESSION_OWNER_OVERLAY.equals(sessionPrefs.getString("owner", SESSION_OWNER_NONE));
    }

    private boolean screenAllowsSampling() {
        return !ScreenSamplingState.shouldSuspend(screenInteractive, overlayRecordingActive());
    }

    private void scheduleBackgroundTick(long delayMs) {
        handler.removeCallbacks(backgroundSampleTick);
        if (!serviceDestroyed && backgroundSamplingEnabled && !backgroundSampleInFlight
                && OverlayMetricsStore.isCurrentGeneration(tickGeneration)
                && (attached || overlayPrefs.getBoolean("overlay_enabled", false) || overlayRecordingActive())
                && screenAllowsSampling()) {
            handler.postDelayed(backgroundSampleTick, resumeTickPending ? 0L : delayMs);
            resumeTickPending = false;
        }
    }

    private void syncScreenState() {
        if (serviceDestroyed || monitoringEngine == null) return;
        boolean wasInteractive = screenInteractive;
        boolean wasSuspended = monitoringEngine.isScreenSuspended();
        screenInteractive = ScreenSamplingState.interactiveForDisplay(this,
                OverlayMetricsStore.displayScope().id);
        updateRenderEventGate();
        boolean suspended = !screenAllowsSampling();
        monitoringEngine.setScreenSuspended(suspended);
        if (armed && !overlayEnabled()) syncWatch();
        else updateRecordingObserver();
        if ((wasInteractive != screenInteractive || wasSuspended != suspended)
                && getSharedPreferences("app_settings", MODE_PRIVATE)
                        .getBoolean(PerformanceTimings.PREF, false)) {
            android.util.Log.d("OnyxScreenSampling", "overlay interactive=" + screenInteractive
                    + " recording=" + overlayRecordingActive() + " suspended=" + suspended
                    + " generation=" + tickGeneration);
        }
        if (suspended) handler.removeCallbacks(backgroundSampleTick);
        else if (wasSuspended) {
            resumeTickPending = true;
            if (!backgroundSamplingEnabled || !OverlayMetricsStore.isCurrentGeneration(tickGeneration))
                startBackgroundSampling();
            scheduleBackgroundTick(0);
        }
        if (!screenInteractive) {
            fpsWindow.reset();
            displayRefreshRateDirty = true;
            if (graphEnabled) {
                graphEnabled = false;
                OverlayMetricsStore.graph = null;
            }
            internetLatency.setActive(false);
            cancelFallback();
            nextGraphAt = 0;
            lastSafetyRefreshAt = 0;
            handler.removeCallbacks(prefRefresh);
            prefRefreshPending = false;
        } else if (!wasInteractive && attached) {
            if (wasSuspended) {
                fpsWindow.reset();
                frameHistory.clear();
                nextGraphAt = 0;
                if (frameTimeGraph != null) frameTimeGraph.invalidate();
                if (customOverlayView != null) customOverlayView.invalidate();
            }
            cancelFallback();
            requestImmediateOverlayRefresh();
        }
    }
    private boolean backgroundShizukuBindRequested = false;
    private boolean holdsShizukuClient = false;
    private long backgroundShizukuBindAtMs = 0;
    private boolean backgroundShizukuBound = false;
    private boolean shizukuDisconnectToastShown = false;
    private Shizuku.UserServiceArgs backgroundShizukuArgs;

    static volatile boolean isOverlayAttached = false;

    static boolean isServiceAlive() { return serviceAlive; }

    /** Shared app/tile Off action; only a living service can hide an attached window. */
    static boolean requestHide(Context context) {
        if (serviceAlive) {
            try {
                context.startService(new Intent(context, FloatingFpsService.class).setAction(ACTION_HIDE_OVERLAY));
            } catch (RuntimeException error) {
                android.util.Log.w("FloatingFpsService", "Could not request overlay hide", error);
                Toast.makeText(context, "Could not hide overlay", Toast.LENGTH_SHORT).show();
                return false;
            }
        } else {
            context.getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                    .putBoolean("overlay_enabled", false).putBoolean("overlay_engine_active", false).apply();
            isOverlayAttached = false;
            OverlayTileService.requestSync(context);
        }
        return true;
    }
    private volatile boolean serviceDestroyed = false;
    private int recordingRequestGeneration; // Main thread only.
    private long nextSampleErrorLogMs; // Sampling executor only.
    private int activeRecordingRequestGeneration; // Sampling executor only.
    private static final OverlayRecordingStartState RECORDING_START =
            new OverlayRecordingStartState();
    private Object pendingRecordingStart;

    static SharedPreferences openSessionState(Context context) {
        SharedPreferences state = context.getSharedPreferences("session_state", MODE_PRIVATE);
        RECORDING_START.initialize(state);
        return state;
    }

    static boolean hasPendingRecordingStart() {
        return RECORDING_START.isPending();
    }

    private void completeRecordingStart(Object token) {
        RECORDING_START.complete(token);
        if (pendingRecordingStart == token) pendingRecordingStart = null;
    }
    static final String EXTRA_RECORDING_FINALIZED = "recording_finalized";
    // Bumped on every start/stop so a sample still in flight from an older
    // handoff cannot schedule a second tick chain. Main thread only.
    private volatile int tickGeneration = 0;
    private final Runnable backgroundSampleTick = new Runnable() {
        @Override
        public void run() {
            benchmark.check();
            if (serviceDestroyed || !backgroundSamplingEnabled
                    || !OverlayMetricsStore.isCurrentGeneration(tickGeneration)
                    || backgroundSampleInFlight
                    || (!attached && !overlayPrefs.getBoolean("overlay_enabled", false) && !overlayRecordingActive())
                    || !screenAllowsSampling()) {
                return;
            }
            final int generation = tickGeneration;
            backgroundSampleInFlight = true;

            try {
                samplingExecutor.execute(() -> {
                    final long sampleStartMs = android.os.SystemClock.elapsedRealtime();
                    lastBackgroundSampleStartMs = sampleStartMs;
                    try {
                        if (!OverlayMetricsStore.isCurrentGeneration(generation)
                                || monitoringEngine.isScreenSuspended()) return;
                        boolean recording =
                                sessionPrefs.getBoolean("recording", false)
                                && SESSION_OWNER_OVERLAY.equals(sessionPrefs.getString("owner", SESSION_OWNER_NONE));
                        boolean interactive = screenInteractive;
                        ScreenSamplingState.Snapshot screen = monitoringEngine.screenSampleToken();
                        // Read collection settings once per tick. The engine may
                        // add overlay-only metrics, which must never enter the CSV.
                        MetricMask collection = recording
                                ? MetricMask.fromCollectionSettings(FloatingFpsService.this) : MetricMask.NONE;
                        MetricMask mask = interactive && OverlayMetricsStore.isMonitorVisible()
                                ? MetricMask.MONITOR.or(collection) : collection;
                        Sample sample = monitoringEngine.sampleLive(recording, mask, interactive && overlayEnabled(),
                                generation, 1000, sampleStartMs);
                        if ("SHIZUKU".equals(monitoringEngine.getMonitoringMode())
                                && (!backgroundShizukuBound || !monitoringEngine.hasLiveShizukuService())) {
                            handler.post(() -> {
                                if (!serviceDestroyed && backgroundSamplingEnabled) {
                                    try {
                                        ensureBackgroundShizukuBinding();
                                    } catch (RuntimeException ignored) {
                                    }
                                }
                            });
                        }
                        boolean accepted = sample != null && monitoringEngine.acceptsScreenSample(screen)
                                && overlayMetricsStore.publishOwnedSample(
                                sample, monitoringEngine.getMonitoringMode(), generation);
                        if (accepted && recording && !sample.overlayUpdateOnly && OverlayMetricsStore.acceptsDisplaySample(sample)
                                && OverlayMetricsStore.isCurrentGeneration(generation)
                                && sessionPrefs.getBoolean("recording", false)
                                && SESSION_OWNER_OVERLAY.equals(sessionPrefs.getString("owner", SESSION_OWNER_NONE))
                                && sessionRecorder != null && sessionRecorder.isRecording()) {
                            final int request = activeRecordingRequestGeneration;
                            P9Profile.Stamp recordingStart = P9Profile.mark(monitoringEngine.profilingEnabled());
                            boolean appended = sessionRecorder.append(sample, monitoringEngine.getMonitoringMode(), collection);
                            if (recordingStart != null)
                                runtimeProfile.record(monitoringEngine.getMonitoringMode() + "/overlay/record",
                                        recordingStart, P9Profile.mark(true));
                            if (!appended) {
                                finishOverlayRecording();
                                handler.post(() -> {
                                    if (serviceDestroyed || request != recordingRequestGeneration
                                            || !SESSION_OWNER_OVERLAY.equals(sessionPrefs.getString("owner", SESSION_OWNER_NONE))) return;
                                    benchmark.cancel();
                                    sessionPrefs.edit().putBoolean("recording", false)
                                            .putString("owner", SESSION_OWNER_NONE).apply();
                                    sendRecordingStateChanged(true);
                                    if (attached) {
                                        cancelFallback();
                                        requestImmediateOverlayRefresh();
                                    }
                                });
                            }
                        }
                    } catch (RuntimeException error) {
                        if (sampleStartMs >= nextSampleErrorLogMs) {
                            nextSampleErrorLogMs = sampleStartMs + 60_000L;
                            android.util.Log.w("ONYX_SAMPLE", "Overlay sampling failed", error);
                        }
                    } finally {
                        lastBackgroundSampleFinishMs = android.os.SystemClock.elapsedRealtime();
                        if (!OverlayMetricsStore.isCurrentGeneration(generation)) {
                            monitoringEngine.stopOwnedSampling();
                        }
                        handler.post(() -> {
                            backgroundSampleInFlight = false;
                            long delayMs = generation == tickGeneration
                                    ? Math.max(0L, sampleStartMs + monitoringEngine.nextSampleDelay()
                                            - android.os.SystemClock.elapsedRealtime()) : 0L;
                            scheduleBackgroundTick(delayMs);
                        });
                    }
                });
            } catch (java.util.concurrent.RejectedExecutionException ignored) {
                backgroundSampleInFlight = false;
                // The executor may be shutting down as the service is destroyed.
            }
        }
    };

    private final ServiceConnection backgroundShizukuConnection =
            new ServiceConnection() {
                @Override
                public void onServiceConnected(ComponentName name, IBinder binder) {
                    if (serviceDestroyed || !holdsShizukuClient || monitoringEngine == null) return;
                    backgroundShizukuBindRequested = false;
                    IOnyxUserService service = ShizukuController.registerClient(binder);
                    backgroundShizukuBound = service != null;
                    if (backgroundShizukuBound) {
                        monitoringEngine.setShizukuService(service);
                        handler.post(() -> shizukuDisconnectToastShown = false);
                    } else {
                        monitoringEngine.setShizukuService(null);
                        notifyShizukuDisconnected();
                    }
                }

                @Override
                public void onServiceDisconnected(ComponentName name) {
                    if (serviceDestroyed) return;
                    if (monitoringEngine != null) monitoringEngine.setShizukuService(null);
                    backgroundShizukuBindRequested = false;
                    backgroundShizukuBound = false;
                    notifyShizukuDisconnected();
                }
            };

    private final Shizuku.OnBinderDeadListener backgroundBinderDeadListener = () -> {
        if (serviceDestroyed) return;
        if (monitoringEngine != null) {
            monitoringEngine.setShizukuService(null);
            monitoringEngine.onShizukuDisconnected();
        }
        backgroundShizukuBindRequested = false;
        backgroundShizukuBound = false;
        notifyShizukuDisconnected();
    };
    private SharedPreferences overlayPrefs;
    private SharedPreferences profilingPrefs;
    private final P9Profile runtimeProfile = new P9Profile();
    private OverlayProfileStore.Config effectiveOverlay;
    private SharedPreferences sessionPrefs;
    private int overlayAccentColor = Color.rgb(69, 168, 245);
    private int overlayTextColor = Color.WHITE;
    private int overlayBackgroundColor = Color.rgb(20, 25, 32);

    private WindowManager windowManager;
    private Context overlayWindowContext;
    private int overlayDisplayId = android.view.Display.DEFAULT_DISPLAY;
    private android.hardware.display.DisplayManager overlayDisplayManager;
    private int displayWidth, displayHeight, displayDensityDpi;
    private SurfaceResolutionSession surfaceSession;
    private int resolutionWidth, resolutionHeight;
    private boolean displayRefreshRateDirty = true;
    private String cachedDisplayRefreshRate = "-- Hz";
    private final android.hardware.display.DisplayManager.DisplayListener geometryListener =
            new android.hardware.display.DisplayManager.DisplayListener() {
                @Override public void onDisplayAdded(int id) {
                    stopSurfaceSession();
                    updateMonitoringDisplay();
                    syncScreenState();
                }
                @Override public void onDisplayRemoved(int id) {
                    stopSurfaceSession();
                    DisplayDiagnostics.event("Display removed: " + id);
                    if (id == activityDisplayHint) activityDisplayHint = android.view.Display.DEFAULT_DISPLAY;
                    if (id == overlayDisplayId && overlayEnabled()) {
                        android.util.Log.i("OnyxDisplay", "removed display=" + id);
                        migrateOverlay(android.view.Display.DEFAULT_DISPLAY);
                    } else {
                        if (id == overlayDisplayId && overlayRecordingActive() && !overlayEnabled()) {
                            overlayDisplayId = android.view.Display.DEFAULT_DISPLAY;
                            OverlayMetricsStore.setDisplayScope(-1);
                        }
                        updateMonitoringDisplay();
                        syncScreenState();
                    }
                }
                @Override public void onDisplayChanged(int id) {
                    if (id == overlayDisplayId) {
                        displayRefreshRateDirty = true;
                        refreshDisplayGeometry();
                        syncScreenState();
                        if (renderEventsEnabled) updateDisplayRefreshRateElement();
                    }
                }
            };

    private Context overlayContext() { return overlayWindowContext != null ? overlayWindowContext : this; }
    private WindowManager.LayoutParams overlayParams;
    private LinearLayout overlay;
    private ScaleFrame overlayRoot;
    private GradientDrawable overlayBackground;
    private LinearLayout overlayContent;
    private TextView fpsView;
    private TextView fpsLabelView;

    private TextView temperatureView;
    private ImageView batteryIconView;
    private TextView frameTimeView;
    private TextView cpuView;
    private TextView cpuFreqView;
    private TextView gpuFreqView;
    private TextView gpuView;
    private TextView ramView;
    private FrameTimeGraphView frameTimeGraph;
    private CustomOverlayView customOverlayView;
    private CustomOverlayLayout currentCustomLayout;
    private int currentCustomOpacityOverride = -1;
    private CustomOverlayLayout.Bounds customVisualBounds;
    private boolean separateTouch;
    private boolean fullOpacity;
    private View interactionWindow;
    private WindowManager.LayoutParams interactionParams;
    private View.OnTouchListener overlayTouchListener;
    private LinearLayout leftColumn;
    private LinearLayout rightColumn;
    private LinearLayout cpuGpuRow;

    // Kept at service level so the graph doesn't reset when the overlay is rebuilt
    private final OverlayGraphHistory frameHistory = new OverlayGraphHistory(CustomOverlayView.GRAPH_CAPACITY);
    private String graphPackage = "";

    private boolean attached = false;
    private boolean overlayLocked;
    // Auto-hide is independent of the user's saved lock preference.
    private boolean profileWindowHidden;
    private long lastHiddenHeartbeatMs;
    private volatile long lastBackgroundSampleStartMs;
    private volatile long lastBackgroundSampleFinishMs;
    private String interactionPackage = "";
    private OverlayProfileStore.Config activeInteractionConfig;
    private String interactionPositionKey = "";
    private int restoredPosition = OverlayPosition.UNSET;
    private boolean positionDirty = true;
    private final OverlayDragGesture dragGesture = new OverlayDragGesture();
    private int dragScaledW;
    private int dragScaledH;
    private String dragPackage = "", dragPositionKey = "";
    private boolean foregroundNotificationStarted;
    private String notificationState;
    private final SharedPreferences.OnSharedPreferenceChangeListener notificationAccentListener =
            (prefs, key) -> {
                if ("app_accent_color".equals(key)) refreshNotification();
            };

    private void setAttached(boolean value) {
        boolean changed = (attached != value);
        attached = value;
        if (!value) {
            internetLatency.setActive(false);
            OverlayMetricsStore.graph = null;
            graphEnabled = false;
        }
        isOverlayAttached = value;
        if (!value && changed) DisplayDiagnostics.detached();
        if (changed) {
            if (value) {
                OverlayProfileStore.setForegroundListener(foregroundRefreshListener);
                OverlayProfileStore.setForegroundConfidenceListener(foregroundConfidenceListener);
                OverlayMetricsStore.setOverlaySampleListener(overlaySampleListener);
                if (monitoringEngine != null) monitoringEngine.setLiveFpsListener(overlaySampleListener);
                internetLatency.setValueListener(overlaySampleListener);
            } else {
                OverlayProfileStore.removeForegroundListener(foregroundRefreshListener);
                OverlayProfileStore.removeForegroundConfidenceListener(foregroundConfidenceListener);
                confidenceRefresh.cancelPending();
                foregroundRefresh.cancelPending();
                OverlayMetricsStore.removeOverlaySampleListener(overlaySampleListener);
                if (monitoringEngine != null) monitoringEngine.setLiveFpsListener(null);
                internetLatency.setValueListener(null);
                cancelFallback();
                nextGraphAt = 0;
                lastSafetyRefreshAt = 0;
                lastEventReadings = null;
                lastEventRenderAt = 0;
            }
            updateRenderEventGate();
            OverlayTileService.requestSync(this);
            refreshNotification();
        }
    }

    private int x, y;
    private float downRawX, downRawY;
    private int downX, downY;
    private boolean recording = false;
    private final OverlayRenderState renderState = new OverlayRenderState();
    private final OverlayFpsWindow fpsWindow = new OverlayFpsWindow();
    private final OverlayReadingCache readingCache = new OverlayReadingCache();
    private final InternetLatencyProbe internetLatency = new InternetLatencyProbe();
    private final OverlayTextCache[] metricLabels = new OverlayTextCache[5];
    private final RoundedMetricText peakText = new RoundedMetricText();

    private String graphLabel(String average) {
        if (!graphEnabled) return average;
        float peak = frameHistory.isEmpty() ? -1 : frameHistory.valueAt(frameHistory.size() - 1);
        return peak > 0 ? peakText.get(peak, 1, " ms") : "--.- ms";
    }

    private int currentLayoutMode = -1;
    private int currentLayoutConfig = -1;
    private int currentOpacity = -1;
    private int currentScale = -1;
    private int scaleScreenWidth = -1, scaleScreenHeight = -1;
    private float overlayContentScale = 1f;
    private int baseOverlayWidth = 0;
    private int baseOverlayHeight = 0;

    // The ownership-checked foreground publisher only enqueues this callback.
    // Resolve the newest profile on the main thread, not the event's old package.
    private final ForegroundRefreshCoalescer foregroundRefresh =
            new ForegroundRefreshCoalescer(handler::post, handler::removeCallbacks,
                    this::refreshForegroundProfile);
    private final Runnable foregroundRefreshListener = () -> {
        foregroundRefresh.request();
        scheduleAutoEvaluation();
    };
    private void scheduleAutoEvaluation() {
        if (!armed || serviceDestroyed) return;
        handler.removeCallbacks(evaluateAuto);
        handler.postDelayed(evaluateAuto, 280);
    }

    // Also clear an unverified surface when focus confidence is lost.
    private volatile boolean hiddenRecoveryEnabled;
    private final ForegroundRefreshCoalescer confidenceRefresh = new ForegroundRefreshCoalescer(
            handler::post, handler::removeCallbacks, this::onForegroundConfidenceChanged);
    private final Runnable foregroundConfidenceListener = () -> {
        scheduleAutoEvaluation();
        if (hiddenRecoveryEnabled) confidenceRefresh.request();
        else if (OverlayMetricsStore.surfaceSession != null) foregroundRefresh.request();
    };

    private void onForegroundConfidenceChanged() {
        if (!attached || serviceDestroyed || !screenInteractive || !confirmedHiddenWindow()) return;
        ForegroundProfileState.Snapshot foreground = OverlayProfileStore.foregroundSnapshot();
        if (foreground.timestamp == 0) {
            long sooner = android.os.SystemClock.uptimeMillis() + OverlayRefreshPolicy.UNCERTAIN_HIDDEN_MS;
            if (scheduledFallbackAt == 0 || sooner < scheduledFallbackAt) postFallbackAt(sooner);
        }
    }

    private void refreshForegroundProfile() {
        if (!attached || serviceDestroyed || !screenInteractive || overlayRoot == null || overlay == null) return;
        ForegroundProfileState.Snapshot target = OverlayProfileStore.foregroundSnapshot();
        long start = android.os.SystemClock.elapsedRealtime();
        try {
            refreshOverlay(readOverlayValues(), false, target.pkg);
            if (getSharedPreferences("app_settings", MODE_PRIVATE)
                    .getBoolean(PerformanceTimings.PREF, false)) {
                long finished = android.os.SystemClock.elapsedRealtime();
                android.util.Log.d("OnyxOverlayVisibility", "profile event refresh: pkg=" + target.pkg
                        + " queueMs=" + Math.max(0, start - target.changedAt)
                        + " applyMs=" + (finished - start)
                        + " totalMs=" + Math.max(0, finished - target.changedAt)
                        + " hidden=" + profileWindowHidden);
            }
        } catch (RuntimeException error) {
            android.util.Log.w("OnyxOverlayVisibility",
                    "Event profile refresh failed; periodic refresh will retry", error);
        }
    }

    // Sample/FPS/latency notifications carry no payload. Only the newest
    // snapshot is read on the main thread, and render requests are capped.
    private volatile boolean renderEventsEnabled;
    private volatile long lastEventRenderAt;
    private String[] lastEventReadings;
    private String lastEventLatency;
    private volatile long nextGraphAt;
    private long lastSafetyRefreshAt;
    private long scheduledFallbackAt;
    private long nextSessionDurationAt; // main thread; shares the existing visible watchdog

    private final ForegroundRefreshCoalescer sampleRefresh = new ForegroundRefreshCoalescer(
            task -> handler.postAtTime(task, OverlayRefreshPolicy.eventAt(
                    android.os.SystemClock.uptimeMillis(), lastEventRenderAt, nextGraphAt)),
            handler::removeCallbacks, this::renderPublishedValues);
    private final Runnable overlaySampleListener = () -> {
        if (renderEventsEnabled) sampleRefresh.request();
    };

    private boolean confirmedHiddenWindow() {
        return profileWindowHidden && overlay != null && overlayRoot != null
                && overlay.getVisibility() == View.INVISIBLE
                && overlayRoot.getVisibility() == View.VISIBLE
                && overlayRoot.isAttachedToWindow();
    }

    private void updateRenderEventGate() {
        boolean active = attached && !serviceDestroyed && screenInteractive;
        hiddenRecoveryEnabled = active && confirmedHiddenWindow();
        renderEventsEnabled = active && !hiddenRecoveryEnabled;
        if (!renderEventsEnabled) {
            stopSurfaceSession();
            sampleRefresh.cancelPending();
        }
        if (!hiddenRecoveryEnabled) confidenceRefresh.cancelPending();
    }

    private void renderPublishedValues() {
        if (!renderEventsEnabled || !attached || serviceDestroyed || !screenInteractive) return;
        long now = android.os.SystemClock.uptimeMillis();
        if (OverlayRefreshPolicy.eventAt(now, lastEventRenderAt, nextGraphAt) > now) {
            sampleRefresh.request();
            return;
        }
        lastEventRenderAt = now;
        try {
            updateSessionDurationElement();
            if (surfaceSession != null) renderSurfaceResolution();
            String[] readings = readOverlayValues();
            String latency = internetLatency.value();
            FramePeakStream stream = OverlayMetricsStore.graph;
            boolean graphDue = graphEnabled && ((stream != null && stream.ready())
                    || (nextGraphAt != 0 && now >= nextGraphAt));
            if (!graphDue && readings == lastEventReadings
                    && java.util.Objects.equals(latency, lastEventLatency)) return;
            if (graphDue) nextGraphAt = now + OverlayRefreshPolicy.GRAPH_MS;
            P9Profile.Stamp renderStart = P9Profile.mark(profilingPrefs != null
                    && profilingPrefs.getBoolean(PerformanceTimings.PREF, false));
            refreshOverlay(readings, graphDue);
            lastSafetyRefreshAt = now;
            lastEventReadings = readings;
            lastEventLatency = latency;
            // The full event refresh already satisfied the visible watchdog.
            // Move only a still-future watchdog; preserve immediate recovery,
            // attachment checks and the independent hidden-window cadence.
            if (renderEventsEnabled && overlayRoot != null && overlayRoot.isAttachedToWindow()
                    && !confirmedHiddenWindow()) {
                long after = android.os.SystemClock.uptimeMillis();
                long deadline = OverlayRefreshPolicy.afterVisibleRender(after,
                        scheduledFallbackAt, lastSafetyRefreshAt, graphEnabled, nextGraphAt);
                if (deadline > after) deadline = durationDeadline(deadline);
                if (deadline != scheduledFallbackAt) postFallbackAt(deadline);
            }
            if (renderStart != null) runtimeProfile.record("overlay/event"
                    + (graphDue ? "/graph-tick" : "/refresh"), renderStart, P9Profile.mark(true));
        } catch (RuntimeException error) {
            android.util.Log.w("OnyxOverlayVisibility", "Event rendering failed; fallback will retry", error);
        }
    }

    // Safety refresh remains independent of publication. A confirmed hidden
    // window skips sample-driven rendering, but recovery/profile events stay live.
    private void scheduleOverlayRefresh() {
        if (!attached || serviceDestroyed || !screenInteractive) {
            cancelFallback();
            return;
        }
        long now = android.os.SystemClock.uptimeMillis();
        boolean hidden = confirmedHiddenWindow();
        ForegroundProfileState.Snapshot foreground = OverlayProfileStore.foregroundSnapshot();
        long age = android.os.SystemClock.elapsedRealtime() - foreground.timestamp;
        boolean fresh = !foreground.pkg.isEmpty() && foreground.timestamp > 0 && age >= 0 && age <= 3000;
        if (!hidden && graphEnabled && nextGraphAt == 0)
            nextGraphAt = now + OverlayRefreshPolicy.GRAPH_MS;
        long deadline = OverlayRefreshPolicy.fallbackAt(now, lastSafetyRefreshAt,
                hidden, fresh, graphEnabled, nextGraphAt);
        postFallbackAt(hidden ? deadline : durationDeadline(deadline));
    }

    private void cancelFallback() {
        handler.removeCallbacks(updater);
        scheduledFallbackAt = 0;
    }

    private void postFallbackAt(long deadline) {
        if (scheduledFallbackAt == deadline) return;
        cancelFallback();
        if (handler.postAtTime(updater, deadline)) scheduledFallbackAt = deadline;
    }

    private void requestImmediateOverlayRefresh() {
        lastSafetyRefreshAt = 0;
        postFallbackAt(android.os.SystemClock.uptimeMillis());
    }

    // Full safety refresh and time-based graph maintenance. Graph points do not
    // depend on how many sample or FPS events happen to arrive.
    private final Runnable updater = new Runnable() {
        @Override public void run() {
            scheduledFallbackAt = 0;
            if (!attached || serviceDestroyed || !screenInteractive) return;
            // addView assigns a parent before the first traversal attaches it.
            // Do not mistake that normal startup interval for window loss.
            if (overlayRoot != null && !overlayRoot.isAttachedToWindow()
                    && overlayRoot.getParent() == null) {
                handler.removeCallbacks(reattachOverlayRunnable);
                handler.post(reattachOverlayRunnable);
                return;
            }
            long now = android.os.SystemClock.uptimeMillis();
            try {
                // A recent event already performed a full visible refresh. The
                // safety timer must not duplicate it unless a graph point is due.
                boolean graphDue = !confirmedHiddenWindow() && graphEnabled
                        && nextGraphAt != 0 && now >= nextGraphAt;
                // A duration-only deadline updates text, not the hardware/graph refresh.
                updateSessionDurationElement();
                if (!confirmedHiddenWindow() && !graphDue
                        && lastSafetyRefreshAt != 0
                        && now - lastSafetyRefreshAt < OverlayRefreshPolicy.VISIBLE_FALLBACK_MS) return;
                boolean addPoint = graphDue;
                // Even a failed attempt must not spin on an expired deadline.
                lastSafetyRefreshAt = now;
                P9Profile.Stamp renderStart = P9Profile.mark(profilingPrefs != null
                        && profilingPrefs.getBoolean(PerformanceTimings.PREF, false));
                if (addPoint) nextGraphAt = now + OverlayRefreshPolicy.GRAPH_MS;
                String[] readings = readOverlayValues();
                String latency = internetLatency.value();
                refreshOverlay(readings, addPoint);
                lastEventRenderAt = now;
                lastEventReadings = readings;
                lastEventLatency = latency;
                if (renderStart != null)
                    runtimeProfile.record("overlay/" + (profileWindowHidden ? "hidden" : "visible")
                            + (addPoint ? "/graph-tick" : "/refresh"), renderStart, P9Profile.mark(true));
                logHiddenHeartbeat();
            } catch (RuntimeException error) {
                android.util.Log.w("OnyxOverlayVisibility", "Overlay refresh failed; retrying", error);
            } finally {
                updateRenderEventGate();
                scheduleOverlayRefresh();
            }
        }
    };

    // Instant refresh when a setting changes (no graph point added)
    private boolean prefRefreshPending = false;

    private boolean graphEnabled;

    private boolean updateGraphEnabled(boolean enabled, boolean addPoint) {
        if (graphEnabled == enabled) return addPoint && enabled;
        graphEnabled = enabled;
        OverlayMetricsStore.graph = enabled ? new FramePeakStream() : null;
        fpsWindow.reset();
        frameHistory.clear();
        nextGraphAt = enabled ? android.os.SystemClock.uptimeMillis() + OverlayRefreshPolicy.GRAPH_MS : 0;
        scheduleOverlayRefresh();
        if (frameTimeGraph != null) frameTimeGraph.invalidate();
        if (customOverlayView != null) customOverlayView.invalidate();
        return false;
    }

    // Instant refresh when a setting changes (no graph point added)
    private final Runnable prefRefresh = () -> {
        prefRefreshPending = false;
        if (attached && screenInteractive && !serviceDestroyed) refreshOverlay(readOverlayValues(), false);
    };

    // Field (not a local) on purpose: SharedPreferences holds listeners weakly
    private final SharedPreferences.OnSharedPreferenceChangeListener prefListener =
            (prefs, key) -> {
                if (prefs == sessionPrefs) {
                    // Battery endpoints and session metadata are not visual state.
                    // Their acquisition and persistence remain unchanged.
                    if (!OverlayRefreshPolicy.sessionPreferenceAffectsOverlay(key)) return;
                    if (!serviceDestroyed && customOverlayView != null
                            && (key == null || "recording".equals(key))) {
                        customOverlayView.setRecordingStatus(sessionPrefs.getBoolean("recording", false));
                    }
                    refreshNotification();
                    syncScreenState();
                    if (!overlayEnabled() && !sessionPrefs.getBoolean("recording", false))
                        handler.post(this::parkHiddenIfIdle);
                }
                if (!attached || !screenInteractive || serviceDestroyed) return;
                // Throttle: at most one refresh per ~16 ms, even during a fast drag
                if (!prefRefreshPending) {
                    prefRefreshPending = true;
                    handler.postDelayed(prefRefresh, 16);
                }
            };

    private void refreshOverlay(String[] readings, boolean addToGraph) {
        refreshOverlay(readings, addToGraph, OverlayProfileStore.foregroundSnapshot().pkg);
    }

    private void refreshOverlay(String[] readings, boolean addToGraph, String confirmed) {
        // Appearance, interaction and graph reset use the same confirmed snapshot.
        effectiveOverlay = OverlayProfileStore.resolve(this, confirmed);
        updateInteractionContext();
        if (!confirmed.isEmpty() && !confirmed.equals(graphPackage)) {
            graphPackage = confirmed;
            if (graphEnabled) OverlayMetricsStore.graph = new FramePeakStream();
            boolean graphChanged = graphEnabled && frameHistory.size() != 0;
            fpsWindow.reset();
            frameHistory.clear();
            if (graphChanged) {
                if (frameTimeGraph != null) frameTimeGraph.invalidate();
                if (customOverlayView != null) customOverlayView.invalidate();
            }
            addToGraph = false;
        }
        if (overlayRoot != null && effectiveOverlay.hidden) {
            stopSurfaceSession();
            internetLatency.setActive(false);
            updateGraphEnabled(false, false);
            if (!profileWindowHidden || overlay.getVisibility() != View.INVISIBLE) {
                if (setProfileWindowHidden(true)) {
                    if (getSharedPreferences("app_settings", MODE_PRIVATE).getBoolean(PerformanceTimings.PREF, false))
                        android.util.Log.i("OnyxOverlayVisibility", "Hidden by app profile: " + confirmed);
                }
            }
            if (!OverlayMetricsStore.isAppSamplingNeeded()
                    && (!backgroundSamplingEnabled || !OverlayMetricsStore.isCurrentGeneration(tickGeneration))) {
                startBackgroundSampling();
            }
            return;
        }
        CustomOverlayLayout custom = effectiveOverlay.customLayout();
        internetLatency.setActive(attached && screenInteractive && !serviceDestroyed && !effectiveOverlay.hidden
                && custom != null && custom.elements[CustomOverlayLayout.NETWORK_LATENCY].enabled);
        boolean showGraph = custom != null ? custom.elements[CustomOverlayLayout.GRAPH].enabled
                : effectiveOverlay.getBoolean("show_frame_time_graph", true);
        addToGraph = updateGraphEnabled(showGraph, addToGraph);
        int windowMs = 0;
        if ((showGraph || sessionPrefs.getBoolean("recording", false))
                && profilingPrefs.getBoolean(OverlayPolling.ENABLED, false)
                && (profilingPrefs.getInt(OverlayPolling.METRICS, 0) & MetricMask.FPS) != 0) {
            windowMs = OverlayPolling.interval(profilingPrefs.getInt(OverlayPolling.INTERVAL, 500));
        }
        long graphNow = android.os.SystemClock.uptimeMillis();
        readings = fpsWindow.apply(readings, graphNow, windowMs,
                OverlayMetricsStore.displayScope());
        if (showGraph && fpsWindow.deadline() != 0) {
            // Leave the stream undrained between ticks so it retains the slowest frame.
            nextGraphAt = fpsWindow.deadline();
            addToGraph = fpsWindow.due();
        }
        FramePeakStream stream = showGraph ? OverlayMetricsStore.graph : null;
        boolean graphChanged = addToGraph && stream != null && stream.drain(frameHistory, graphNow);
        if (stream != null && windowMs > 0 && !"--".equals(readings[0]) && !"0".equals(readings[0])) {
            int rate = stream.fps(readings[11], graphNow);
            if (rate > 0) {
                String text = Integer.toString(rate);
                if (!text.equals(readings[0])) {
                    readings = readings.clone();
                    readings[0] = text;
                }
            }
        }
        if (custom != null) {
            refreshCustomOverlay(custom, readings, graphChanged);
            restoreInteractionPosition();
            return;
        }
        stopSurfaceSession();
        String fps = readings[0];
        String temperature = readings[1];
        String frameTime = readings[2];
        String cpu = readings[3];
        String gpu = readings[4];
        boolean ramGb = effectiveOverlay.getBoolean(OverlayProfileStore.RAM_GB, false);
        String ram = ramGb ? (readings.length > OverlayMetricsStore.RAM_GB_INDEX
                ? readings[OverlayMetricsStore.RAM_GB_INDEX] : "-- GB") : readings[5];
        String cpuFreq = readings.length > 12 ? readings[12] : "-- GHz";
        String gpuFreq = readings.length > 13 ? readings[13] : "-- MHz";
        int thermalStatus;
        try {
            thermalStatus = Integer.parseInt(readings[6]);
        } catch (Exception ignored) {
            thermalStatus = ThermalStatusReader.UNAVAILABLE;
        }

        boolean showFps = effectiveOverlay.getBoolean("show_fps", true);
        boolean showTemperature =
                effectiveOverlay.getBoolean("show_temperature", true);
        boolean showCpu = effectiveOverlay.getBoolean("show_cpu", true)
                && overlayMetricAvailable(HardwarePathProfile.CPU_USAGE);
        boolean showCpuFreq = effectiveOverlay.getBoolean("show_cpu_freq", true)
                && overlayMetricAvailable(HardwarePathProfile.CPU_FREQUENCY);
        boolean showGpu = effectiveOverlay.getBoolean("show_gpu", true)
                && overlayMetricAvailable(HardwarePathProfile.GPU_LOAD);
        boolean showGpuFreq = effectiveOverlay.getBoolean("show_gpu_freq", true)
                && overlayMetricAvailable(HardwarePathProfile.GPU_FREQUENCY);
        boolean showRam = effectiveOverlay.getBoolean("show_ram", true);
        boolean hasCpu = showCpu || showCpuFreq;
        boolean hasGpu = showGpu || showGpuFreq;
        int opacity = effectiveOverlay.getInt("overlay_opacity", 85);
        int scalePercent = effectiveOverlay.getInt("overlay_scale", 100);
        int style = effectiveOverlay.getInt("overlay_style", STYLE_CLASSIC);

        int layoutMode = showGraph ? 1 : (hasCpu || hasGpu || showRam ? 2 : 3);

        int layoutConfig =
                (showFps ? 1 : 0)
                        | (showTemperature ? 2 : 0)
                        | (showGraph ? 4 : 0)
                        | (showCpu ? 8 : 0)
                        | (showGpu ? 16 : 0)
                        | (showRam ? 32 : 0)
                        | (showCpuFreq ? 64 : 0)
                        | (showGpuFreq ? 128 : 0)
                        | (showRam && ramGb ? 256 : 0);

        boolean scaleChanged = scalePercent != currentScale
                || scaleScreenWidth != displayWidth
                || scaleScreenHeight != displayHeight;

        if (!selectedOverlayFont().equals(currentFontId)
                || style != currentStyle
                || layoutMode != currentLayoutMode
                || layoutConfig != currentLayoutConfig
                || effectiveOverlay.getInt("overlay_accent_color",
                Color.rgb(69, 168, 245)) != overlayAccentColor
                || effectiveOverlay.getInt("overlay_text_color",
                Color.WHITE) != overlayTextColor
                || effectiveOverlay.getInt("overlay_background_color",
                Color.rgb(20, 25, 32)) != overlayBackgroundColor) {

            buildOverlayLayout(
                    showFps,
                    showTemperature,
                    showGraph,
                    showCpu,
                    showGpu,
                    showRam);

            applyScale(scalePercent);

            currentLayoutConfig = layoutConfig;
            currentOpacity = opacity;

            // applyScale already updates the attached WRAP_CONTENT window.
            // Avoid measuring the discarded layout or relaying the same params.
        } else if (scaleChanged) {
            applyScale(scalePercent);
        }

        if (opacity != currentOpacity && overlayBackground != null) {
            updateLegacyBackgroundOpacity(opacity);
        }

        recording = sessionPrefs.getBoolean("recording", false);

        updateRecordingBorder(false);

        if (fpsView != null) {
            fpsView.setVisibility(showFps ? View.VISIBLE : View.GONE);
        }

        if (temperatureView != null) {
            temperatureView.setVisibility(
                    showTemperature ? View.VISIBLE : View.GONE);
        }

        if (frameTimeView != null) {
            frameTimeView.setVisibility(showGraph ? View.VISIBLE : View.GONE);
        }

        if (frameTimeGraph != null) {
            frameTimeGraph.setVisibility(showGraph ? View.VISIBLE : View.GONE);
        }

        if (cpuView != null) {
            cpuView.setVisibility(hasCpu ? View.VISIBLE : View.GONE);
        }
        if (cpuFreqView != null) {
            cpuFreqView.setVisibility(showCpuFreq ? View.VISIBLE : View.GONE);
        }
        if (gpuView != null) {
            gpuView.setVisibility(hasGpu ? View.VISIBLE : View.GONE);
        }
        if (gpuFreqView != null) {
            gpuFreqView.setVisibility(showGpuFreq ? View.VISIBLE : View.GONE);
        }
        if (ramView != null) {
            ramView.setVisibility(showRam ? View.VISIBLE : View.GONE);
        }

        // Text is re-applied after a rebuild, so nothing flashes back to "--"
        setTextIfChanged(fpsView, fps);
        if (fpsLabelView != null && !"FPS".contentEquals(fpsLabelView.getText())) {
            fpsLabelView.setText("FPS");
            fpsLabelView.setContentDescription("Frames per second");
        }
        setTextIfChanged(temperatureView, temperature);
        if (batteryIconView != null
                && !Integer.valueOf(thermalStatus).equals(batteryIconView.getTag())) {
            batteryIconView.setTag(thermalStatus);
            int thermalLevel = ThermalStatusReader.overlayLevel(thermalStatus);
            if (thermalLevel > 0) {
                batteryIconView.setImageResource(R.drawable.ic_thermal_flame);
                int flameColor = thermalLevel == 1
                        ? Color.rgb(255, 152, 0)
                        : Color.rgb(244, 67, 54);
                batteryIconView.setImageTintList(
                        android.content.res.ColorStateList.valueOf(flameColor));
                batteryIconView.setContentDescription(
                        "Android thermal status: " + ThermalStatusReader.label(thermalStatus));
            } else {
                batteryIconView.setImageResource(R.drawable.ic_battery_temp);
                batteryIconView.setImageTintList(null);
                batteryIconView.setContentDescription(
                        thermalStatus == ThermalStatusReader.UNAVAILABLE
                                ? "Android thermal status unavailable"
                                : "Normal Android thermal status");
            }
        }

        setMetricLabel(0, cpuView, showCpu ? "CPU " : "", showCpu ? cpu : "CPU");
        setMetricLabel(1, cpuFreqView, "@ ", cpuFreq);
        setMetricLabel(2, gpuView, showGpu ? "GPU " : "", showGpu ? gpu : "GPU");
        setMetricLabel(3, gpuFreqView, "@ ", gpuFreq);
        setMetricLabel(4, ramView, "RAM ", ram);
        restoreInteractionPosition();

        restoreOverlayVisibility();

        if (graphChanged && frameTimeGraph != null) frameTimeGraph.invalidate();
        setTextIfChanged(frameTimeView, graphLabel(frameTime));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        internetLatency.initialize(getApplicationContext());
        serviceAlive = true;
        NotificationManager notificationManager = getSystemService(NotificationManager.class);
        if (notificationManager != null) notificationManager.cancel(IDLE_NOTIFICATION_ID);

        overlayPrefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        profilingPrefs = getSharedPreferences("app_settings", MODE_PRIVATE);
        effectiveOverlay = OverlayProfileStore.global(this);
        sessionPrefs = openSessionState(this);
        armed = OverlayProfileStore.watchEnabled(this);
        if (armed && !overlayEnabled()) automation.manualHide(overlayPrefs.getString(MANUAL_HIDE, ""));
        if (overlayEnabled() && armed && overlayPrefs.getBoolean("auto_started", false))
            automation.restore(overlayPrefs.getBoolean("auto_persist", false));
        monitoringEngine = new MonitoringEngine(getApplicationContext());
        overlayMetricsStore = new OverlayMetricsStore(getApplicationContext());
        sessionRecorder = new OverlaySessionRecorder(getApplicationContext());
        android.content.IntentFilter screenFilter = new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF);
        screenFilter.addAction(Intent.ACTION_SCREEN_ON);
        screenFilter.addAction(Intent.ACTION_USER_PRESENT);
        androidx.core.content.ContextCompat.registerReceiver(this, screenReceiver, screenFilter,
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED);
        screenReceiverRegistered = true;
        screenInteractive = ScreenSamplingState.interactive(this);
        monitoringEngine.setScreenSuspended(!screenAllowsSampling());
        Shizuku.addBinderDeadListener(backgroundBinderDeadListener);

        overlayPrefs.registerOnSharedPreferenceChangeListener(prefListener);
        OverlayProfileStore.prefs(this).registerOnSharedPreferenceChangeListener(prefListener);
        sessionPrefs.registerOnSharedPreferenceChangeListener(prefListener);
        getSharedPreferences("app_settings", MODE_PRIVATE)
                .registerOnSharedPreferenceChangeListener(notificationAccentListener);

        createChannel();
        Notification notification = buildOverlayNotification();

        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                    NOTIFICATION_ID,
                    notification,
                    android.content.pm.ServiceInfo
                            .FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }

        foregroundNotificationStarted = true;
        // The start intent carries the initiating Activity's display. Wait for
        // onStartCommand rather than creating a phone window in onCreate.
        overlayDisplayManager = (android.hardware.display.DisplayManager) getSystemService(DISPLAY_SERVICE);
        if (overlayDisplayManager != null) overlayDisplayManager.registerDisplayListener(geometryListener, handler);
    }

    static final String ACTION_WATCH = "com.onyx.perfmonitor.WATCH_PROFILES";
    private static final String PAUSE_WATCH = "com.onyx.perfmonitor.PAUSE_WATCH";
    private final OverlayAutomation automation = new OverlayAutomation();
    private volatile boolean armed;
    private boolean watchBusy, watchPending, watchReady;
    private int watchOwner, watchMisses;
    private final OverlayMetricsStore.TaskObserver recordingObserver = (owner, scope, pkg) ->
            handler.post(() -> {
                if (armed && screenInteractive && !serviceDestroyed && !attached && !overlayEnabled()
                        && sessionPrefs.getBoolean("recording", false)
                        && OverlayMetricsStore.isCurrentGeneration(owner) && scope == OverlayMetricsStore.displayScope())
                    applyAuto(pkg);
            });
    private void updateRecordingObserver() {
        if (armed && !serviceDestroyed && !overlayEnabled() && sessionPrefs.getBoolean("recording", false))
            OverlayMetricsStore.recordingObserver = recordingObserver;
        else if (OverlayMetricsStore.recordingObserver == recordingObserver)
            OverlayMetricsStore.recordingObserver = null;
    }
    private final Runnable evaluateAuto = () -> {
        if (!armed || serviceDestroyed || !screenInteractive || !attached) return;
        ForegroundProfileState.Snapshot snapshot = OverlayProfileStore.foregroundSnapshot();
        if (snapshot.timestamp > 0) applyAuto(snapshot.pkg);
    };
    private final Runnable renewWatch = () -> checkWatch();
    private boolean taskQueued;
    private final Runnable taskChange = () -> {
        taskQueued = false;
        checkWatch();
    };
    private final ForegroundRefreshCoalescer taskSignals = new ForegroundRefreshCoalescer(
            handler::post, handler::removeCallbacks, () -> {
                if (!taskQueued) { taskQueued = true; handler.postDelayed(taskChange, 160); }
            });

    private boolean canWatch() {
        return armed && !serviceDestroyed && screenInteractive && !overlayEnabled() && !attached
                && !sessionPrefs.getBoolean("recording", false)
                && !OverlayMetricsStore.isAppSamplingNeeded();
    }

    private void stopWatch() {
        handler.removeCallbacks(renewWatch);
        handler.removeCallbacks(taskChange);
        taskSignals.cancelPending();
        taskQueued = false;
        watchPending = watchReady = false;
        watchMisses = 0;
        if (watchOwner == 0) return;
        int previous = watchOwner;
        watchOwner = 0;
        OverlayMetricsStore.releaseServiceSampling(previous);
        monitoringEngine.stopOwnedSampling();
    }

    private void syncWatch() {
        updateRecordingObserver();
        if (!canWatch()) {
            stopWatch();
            return;
        }
        if (watchOwner != 0 && OverlayMetricsStore.isCurrentGeneration(watchOwner)) return;
        stopWatch();
        if (backgroundSamplingEnabled) stopBackgroundSampling();
        watchOwner = OverlayMetricsStore.claimServiceSampling();
        if (watchOwner != 0) checkWatch();
    }

    // Each 12 s lease renewal doubles as a fresh task read, even after a lost callback.
    private void checkWatch() {
        if (!canWatch()) return;
        if (!OverlayMetricsStore.isCurrentGeneration(watchOwner)) {
            syncWatch();
            return;
        }
        handler.removeCallbacks(renewWatch);
        if (watchBusy) { watchPending = true; return; }
        watchBusy = true;
        int owner = watchOwner;
        int display = resolveDisplayTarget();
        samplingExecutor.execute(() -> {
            MonitoringEngine.WatchResult current = null;
            try {
                current = monitoringEngine.watchTasks(owner, display, taskSignals::request);
            } catch (Exception | LinkageError ignored) { /* recover on the next lease */ }
            if (!OverlayMetricsStore.isCurrentGeneration(owner)) monitoringEngine.stopOwnedSampling();
            final MonitoringEngine.WatchResult result = current;
            handler.post(() -> {
                watchBusy = false;
                if (serviceDestroyed) return;
                if (!canWatch() || owner != watchOwner || !OverlayMetricsStore.isCurrentGeneration(owner)) {
                    if (canWatch() && watchOwner != 0) checkWatch();
                    return;
                }
                if ("SHIZUKU".equals(monitoringEngine.getMonitoringMode())
                        && !monitoringEngine.hasLiveShizukuService()) {
                    try { ensureBackgroundShizukuBinding(); } catch (RuntimeException ignored) { }
                }
                String pkg = result != null && result.current() ? result.pkg : "";
                boolean ready = ForegroundLookupPolicy.realApp(pkg);
                watchReady = ready;
                watchMisses = ready ? 0 : Math.min(10, watchMisses + 1);
                refreshNotification();
                boolean sameDisplay = display == resolveDisplayTarget();
                // Even a superseded read can prove a manual hide's app was exited.
                if (ready && sameDisplay && watchPending) {
                    automation.observe(pkg);
                    syncManualHide();
                }
                if (watchPending || !sameDisplay) {
                    watchPending = false;
                    checkWatch();
                    return;
                }
                if (ready) applyAuto(pkg);
                if (canWatch() && owner == watchOwner)
                    handler.postDelayed(renewWatch, ready ? 6000 : watchMisses < 4 ? 1000 : 10000);
            });
        });
    }

    // Preserve an intentional hide across sticky process recreation, but never
    // write on ordinary renewals or treat a failed attachment as a user action.
    private void syncManualHide() {
        String pkg = automation.suppressedPackage();
        if (pkg.equals(overlayPrefs.getString(MANUAL_HIDE, ""))) return;
        if (pkg.isEmpty()) overlayPrefs.edit().remove(MANUAL_HIDE).apply();
        else overlayPrefs.edit().putString(MANUAL_HIDE, pkg).apply();
    }

    private void applyAuto(String pkg) {
        if (!ForegroundLookupPolicy.realApp(pkg) || !armed) return;
        boolean enabled = overlayEnabled();
        // Rendering independently handles per-app visibility and appearance.
        if (enabled && (!automation.owned() || automation.keep())) return;
        OverlayProfileStore.Config config = OverlayProfileStore.resolve(this, pkg);
        OverlayAutomation.Action action = automation.update(pkg, enabled,
                !config.hidden && config.getBoolean(OverlayProfileStore.AUTO, false),
                !enabled && config.getBoolean(OverlayProfileStore.KEEP, false), android.os.SystemClock.elapsedRealtime());
        syncManualHide();
        if (action == OverlayAutomation.Action.HIDE) {
            hideOverlay();
        } else if (action == OverlayAutomation.Action.SHOW) {
            if (!android.provider.Settings.canDrawOverlays(this)) {
                armed = false;
                stopWatch();
                parkHiddenIfIdle();
                return;
            }
            stopWatch();
            OverlayProfileStore.publishForeground(pkg);
            overlayPrefs.edit().putBoolean("overlay_enabled", true).putBoolean("auto_started", true)
                    .putBoolean("auto_persist", automation.keep()).apply();
            migrateOverlay(overlayRecordingActive() ? overlayDisplayId : resolveDisplayTarget());
            if (attached) {
                startBackgroundSampling();
                refreshNotification();
                sendOverlayStateChanged();
            } else automation.attachmentFailed(pkg, android.os.SystemClock.elapsedRealtime());
        }
    }

    private boolean overlayEnabled() {
        return !serviceDestroyed && overlayPrefs != null && overlayPrefs.getBoolean("overlay_enabled", false);
    }

    private int resolveDisplayTarget() {
        android.view.Display display = OverlayDisplayTarget.resolve(this, activityDisplayHint);
        return display == null ? android.view.Display.DEFAULT_DISPLAY : display.getDisplayId();
    }

    private void bindOverlayDisplay(int id) {
        android.view.Display display = overlayDisplayManager == null ? null : overlayDisplayManager.getDisplay(id);
        if (display == null && id != android.view.Display.DEFAULT_DISPLAY)
            throw new IllegalStateException("Display disappeared: " + id);
        overlayDisplayId = id;
        displayRefreshRateDirty = true;
        cachedDisplayRefreshRate = "-- Hz";
        DisplayDiagnostics.event("Binding target: " + DisplayDiagnostics.describe(display));
        overlayWindowContext = createOverlayContext(display);
        windowManager = (WindowManager) overlayContext().getSystemService(WINDOW_SERVICE);
        readDisplayGeometry();
        DisplayDiagnostics.bound(id, overlayWindowContext, windowManager, displayWidth, displayHeight, displayDensityDpi);
        updateMonitoringDisplay();
        android.util.Log.i("OnyxDisplay", "attach display=" + overlayDisplayId
                + " density=" + displayDensityDpi + " bounds=" + displayWidth + "x" + displayHeight);
    }

    private void updateMonitoringDisplay() {
        if (!overlayEnabled() || overlayDisplayManager == null) return;
        boolean multiple = overlayDisplayId != android.view.Display.DEFAULT_DISPLAY;
        for (android.view.Display display : overlayDisplayManager.getDisplays()) {
            if (display.getDisplayId() != android.view.Display.DEFAULT_DISPLAY && display.isValid()
                    && (display.getFlags() & android.view.Display.FLAG_PRIVATE) == 0) {
                multiple = true;
                break;
            }
        }
        OverlayMetricsStore.setDisplayScope(multiple ? overlayDisplayId : -1);
    }

    // Only window/UI state is replaced; sampling generations, helpers and the
    // recorder are deliberately left alone. All calls run on the main looper.
    private void detachDisplayWindows() {
        cancelFallback();
        handler.removeCallbacks(prefRefresh);
        prefRefreshPending = false;
        handler.removeCallbacks(restoreAfterSizeChange);
        handler.removeCallbacks(reattachOverlayRunnable);
        reattachAttempts = 0;
        dragGesture.cancel();
        setAttached(false);
        removeInteractionWindow();
        interactionRetryAttempts = 0;
        if (overlayRoot != null && windowManager != null) {
            try { windowManager.removeViewImmediate(overlayRoot); }
            catch (RuntimeException ignored) {}
        }
        overlayRoot = null;
        overlay = null;
        overlayParams = null;
        overlayWindowContext = null;
        windowManager = null;
        profileWindowHidden = false;
        currentCustomLayout = null;
        customOverlayView = null;
        frameTimeGraph = null;
        currentStyle = -1;
        currentLayoutMode = -1;
        currentLayoutConfig = -1;
        currentOpacity = -1;
        baseOverlayWidth = 0;
        baseOverlayHeight = 0;
        positionDirty = true;
    }

    private boolean tryAttachDisplay(int id) {
        try {
            bindOverlayDisplay(id);
            return attachOverlay();
        } catch (RuntimeException error) {
            DisplayDiagnostics.error("Bind display " + id, error);
            android.util.Log.w("OnyxDisplay", "Could not bind display=" + id, error);
            return false;
        }
    }

    private void migrateOverlay(int target) {
        if (!overlayEnabled() || (attached && overlayDisplayId == target)) return;
        int previous = overlayDisplayId;
        DisplayDiagnostics.event("Migration requested: " + previous + " -> " + target);
        detachDisplayWindows();
        if (!tryAttachDisplay(target)) {
            DisplayDiagnostics.event("Attachment failed for display " + target
                    + (target == android.view.Display.DEFAULT_DISPLAY ? "; no fallback" : "; falling back to phone"));
            detachDisplayWindows();
            if (target == android.view.Display.DEFAULT_DISPLAY
                    || !tryAttachDisplay(android.view.Display.DEFAULT_DISPLAY)) {
                detachDisplayWindows();
                failOverlayAttachment();
                return;
            }
        }
        syncScreenState();
        android.util.Log.i("OnyxDisplay", "migration " + previous + " -> " + overlayDisplayId
                + " recording=" + sessionPrefs.getBoolean("recording", false));
    }

    private Context createOverlayContext(android.view.Display display) {
        if (display == null) return this;
        // A service can inherit the process's current Activity configuration.
        // Bind even Display 0 explicitly, never rely on that configuration.
        if (Build.VERSION.SDK_INT >= 31)
            return createWindowContext(display, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        Context displayContext = createDisplayContext(display);
        return Build.VERSION.SDK_INT >= 30
                ? displayContext.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
                : displayContext;
    }

    private void readDisplayGeometry() {
        android.util.DisplayMetrics metrics = overlayContext().getResources().getDisplayMetrics();
        displayDensityDpi = metrics.densityDpi;
        int width = metrics.widthPixels, height = metrics.heightPixels;
        if (windowManager != null && Build.VERSION.SDK_INT >= 30) {
            android.graphics.Rect bounds = windowManager.getCurrentWindowMetrics().getBounds();
            if (bounds.width() > 0 && bounds.height() > 0) {
                width = bounds.width(); height = bounds.height();
            }
        } else if (overlayDisplayManager != null) {
            android.view.Display d = overlayDisplayManager.getDisplay(overlayDisplayId);
            if (d != null) {
                android.graphics.Point size = new android.graphics.Point();
                d.getRealSize(size);
                if (size.x > 0 && size.y > 0) { width = size.x; height = size.y; }
            }
        }
        displayWidth = Math.max(1, width);
        displayHeight = Math.max(1, height);
    }

    private void refreshDisplayGeometry() {
        if (serviceDestroyed || !attached || overlayRoot == null) return;
        int width = displayWidth, height = displayHeight, density = displayDensityDpi;
        try { readDisplayGeometry(); }
        catch (RuntimeException error) { return; }
        if (width == displayWidth && height == displayHeight && density == displayDensityDpi) return;
        stopSurfaceSession();
        updateDisplayResolution();
        dragGesture.cancel();
        positionDirty = true;
        if (density != displayDensityDpi) {
            currentLayoutConfig = -1;
            currentStyle = -1;
            currentCustomLayout = null;
        }
        android.util.Log.i("OnyxDisplay", "geometry display=" + overlayDisplayId
                + " density=" + displayDensityDpi + " bounds=" + displayWidth + "x" + displayHeight);
        if (screenInteractive) {
            handler.removeCallbacks(prefRefresh);
            prefRefreshPending = false;
            handler.post(prefRefresh);
        }
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        // Display and resource configuration callbacks can arrive in either order.
        refreshDisplayGeometry();
    }

    private PendingIntent notificationAction(String action, int requestCode) {
        Intent intent = new Intent(this, FloatingFpsService.class).setAction(action);
        return PendingIntent.getService(this, requestCode, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private long activeSessionStartElapsedMs() {
        if (!sessionPrefs.getBoolean("recording", false)) return -1;
        String owner = sessionPrefs.getString("owner", SESSION_OWNER_NONE);
        if (SESSION_OWNER_APP.equals(owner)) return sessionPrefs.getLong("start_elapsed_ms", -1);
        if (SESSION_OWNER_OVERLAY.equals(owner) && sessionRecorder != null && !hasPendingRecordingStart())
            return sessionRecorder.activeStartElapsedMs();
        return -1;
    }

    private long benchmarkDeadline() {
        int minutes = BenchmarkTimer.selected(overlayPrefs);
        if (minutes == 0) return 0;
        long start = activeSessionStartElapsedMs();
        return start < 0 ? 0 : start + minutes * 60_000L;
    }

    private Notification buildOverlayNotification() {
        boolean activeRecording = sessionPrefs.getBoolean("recording", false);
        boolean enabled = overlayEnabled();
        String status = !enabled ? (activeRecording ? "Overlay hidden · Recording continues" : "Overlay hidden")
                : !attached ? "Performance overlay starting"
                : fullOpacity ? "Full opacity · Drag or tap to record"
                : overlayLocked ? "Locked · Touch-through enabled" : "Unlocked · Drag or tap to record";
        if (armed && !enabled && !activeRecording)
            status = watchReady ? "Auto-start · Watching for selected apps"
                    : "Auto-start · Waiting for a supported task listener";
        long deadline = benchmarkDeadline();
        if (deadline > 0) status = enabled ? "Benchmark recording" : "Overlay hidden · Benchmark recording";
        else if (activeRecording && enabled) status += " · Recording";
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 71, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setContentTitle("ONYX Performance Monitor")
                .setContentText(status)
                .setStyle(new Notification.BigTextStyle().bigText(status))
                .setSmallIcon(R.drawable.ic_onyx_notification)
                .setColor(AppColors.accent(this))
                .setContentIntent(content)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setShowWhen(false)
                .setOnlyAlertOnce(true)
                .setOngoing(true);
        if (deadline > 0) {
            builder.setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
                    .setWhen(System.currentTimeMillis() + deadline - android.os.SystemClock.elapsedRealtime());
        }
        builder.addAction(new Notification.Action.Builder(
                enabled ? R.drawable.ic_overlay_hide : R.drawable.ic_overlay_show,
                enabled ? "Hide overlay" : "Show overlay",
                notificationAction(enabled ? ACTION_HIDE_OVERLAY : ACTION_SHOW_OVERLAY,
                        enabled ? 77 : 78)).build());
        if (attached) {
            if (!fullOpacity) builder.addAction(new Notification.Action.Builder(
                    overlayLocked ? R.drawable.ic_overlay_unlock : R.drawable.ic_overlay_lock,
                    overlayLocked ? "Unlock" : "Lock",
                    notificationAction(overlayLocked ? ACTION_UNLOCK_OVERLAY : ACTION_LOCK_OVERLAY,
                            overlayLocked ? 73 : 72)).build());
        }
        if (attached || activeRecording) {
            builder.addAction(new Notification.Action.Builder(
                    activeRecording ? R.drawable.ic_overlay_record_stop : R.drawable.ic_overlay_record,
                    activeRecording ? "Stop recording" : "Start recording",
                    notificationAction(activeRecording ? ACTION_NOTIFICATION_STOP : ACTION_NOTIFICATION_START,
                            activeRecording ? 75 : 74)).build());
        }
        if (armed && !enabled && !activeRecording)
            builder.addAction(new Notification.Action.Builder(R.drawable.ic_overlay_hide,
                    "Pause until ONYX opens", notificationAction(PAUSE_WATCH, 79)).build());
        return builder.build();
    }

    private void refreshNotification() {
        if (serviceDestroyed || !foregroundNotificationStarted) return;
        String state = armed + ":" + watchReady + ":" + overlayEnabled() + ":" + attached + ":" + fullOpacity + ":" + overlayLocked + ":"
                + sessionPrefs.getBoolean("recording", false) + ":" + benchmarkDeadline() + ":" + AppColors.accent(this);
        if (state.equals(notificationState)) return;
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        try {
            manager.notify(NOTIFICATION_ID, buildOverlayNotification());
            notificationState = state;
        } catch (RuntimeException error) {
            android.util.Log.w("FloatingFpsService", "Could not update overlay notification", error);
        }
    }

    private void sendOverlayStateChanged() {
        OverlayTileService.requestSync(this);
        sendBroadcast(new Intent(ACTION_OVERLAY_STATE_CHANGED).setPackage(getPackageName()));
    }

    private void hideOverlay() {
        if (!overlayEnabled() && !attached) {
            parkHiddenIfIdle();
            return;
        }
        overlayPrefs.edit().putBoolean("overlay_enabled", false)
                .remove("auto_started").remove("auto_persist").apply();
        detachDisplayWindows();
        updateRecordingObserver();
        // Recording ownership, generation, selected display and file remain intact.
        if (!overlayRecordingActive()) {
            OverlayMetricsStore.setDisplayScope(-1);
            OverlayProfileStore.clearForeground();
            stopBackgroundSampling();
        }
        refreshNotification();
        sendOverlayStateChanged();
        parkHiddenIfIdle();
    }

    private void parkHiddenIfIdle() {
        if (serviceDestroyed || overlayEnabled() || sessionPrefs.getBoolean("recording", false)
                || parkingHidden) return;
        if (armed) {
            syncWatch();
            refreshNotification();
            return;
        }
        parkingHidden = true;
        if (backgroundSamplingEnabled) stopBackgroundSampling();
        // Wait for the serialized recorder STOP/finalization before ending
        // the service. Do not retain a foreground service merely for a shortcut.
        try {
            samplingExecutor.execute(() -> handler.post(() -> {
                parkingHidden = false;
                if (serviceDestroyed || armed || overlayEnabled() || sessionPrefs.getBoolean("recording", false)) return;
                postIdleNotification();
                stopSelf();
            }));
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            parkingHidden = false;
            if (!serviceDestroyed && !overlayEnabled() && !sessionPrefs.getBoolean("recording", false)) {
                postIdleNotification();
                stopSelf();
            }
        }
    }

    private void postIdleNotification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null) return;
        Intent show = new Intent(this, FloatingFpsService.class).setAction(ACTION_SHOW_OVERLAY)
                .putExtra(OverlayDisplayTarget.EXTRA_DISPLAY_ID, activityDisplayHint);
        PendingIntent action = Build.VERSION.SDK_INT >= 26
                ? PendingIntent.getForegroundService(this, 79, show,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE)
                : PendingIntent.getService(this, 79, show,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 71,
                new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setContentTitle("ONYX Performance Monitor")
                .setContentText("Overlay hidden · Tap Show overlay to resume")
                .setSmallIcon(R.drawable.ic_onyx_notification)
                .setColor(AppColors.accent(this))
                .setContentIntent(open)
                .setShowWhen(false)
                .setOnlyAlertOnce(true)
                .setOngoing(false)
                .addAction(new Notification.Action.Builder(R.drawable.ic_overlay_show, "Show overlay", action).build());
        try { manager.notify(IDLE_NOTIFICATION_ID, builder.build()); }
        catch (RuntimeException ignored) {}
    }

    private float maximumTouchThroughOpacity() {
        if (Build.VERSION.SDK_INT < 31) return 1f;
        try {
            android.hardware.input.InputManager manager =
                    getSystemService(android.hardware.input.InputManager.class);
            if (manager != null) return manager.getMaximumObscuringOpacityForTouch();
        } catch (RuntimeException ignored) {}
        return .8f;
    }

    /** Separate input surface only when the visual rectangle exceeds the configured touch area.
     * The visual surface stays NOT_TOUCHABLE at Android's permitted obscuring opacity.
     * All input operations run on the service UI thread, never the sampling worker. */
    private int interactionRetryAttempts;
    private long interactionAttachDeadline;
    private final Runnable retryInteractionWindow = this::syncInteractionWindow;

    private void scheduleInteractionRetry() {
        if (serviceDestroyed || interactionRetryAttempts >= 5) return;
        handler.removeCallbacks(retryInteractionWindow);
        handler.postDelayed(retryInteractionWindow, 250L << interactionRetryAttempts++);
    }

    private void syncInteractionWindow() {
        if (!separateTouch || overlayLocked || profileWindowHidden || !attached || serviceDestroyed
                || currentCustomLayout == null || customVisualBounds == null || overlayRoot == null
                || !overlayRoot.isAttachedToWindow() || overlayTouchListener == null) {
            removeInteractionWindow();
            interactionRetryAttempts = 0;
            return;
        }
        if (interactionWindow != null && !interactionWindow.isAttachedToWindow()) {
            // addView is asynchronous; allow the first traversal to attach the view.
            if (android.os.SystemClock.uptimeMillis() < interactionAttachDeadline) return;
            removeInteractionWindow();
            scheduleInteractionRetry();
            return;
        }
        float scale = overlay.getScaleX();
        int offsetX = Math.round(dp(currentCustomLayout.touchX - customVisualBounds.left) * scale);
        int offsetY = Math.round(dp(currentCustomLayout.touchY - customVisualBounds.top) * scale);
        int right = Math.round(dp(currentCustomLayout.touchX - customVisualBounds.left + currentCustomLayout.width) * scale);
        int bottom = Math.round(dp(currentCustomLayout.touchY - customVisualBounds.top + currentCustomLayout.height) * scale);
        int w = Math.max(1, right - offsetX), h = Math.max(1, bottom - offsetY);
        int tx = overlayParams.x + offsetX, ty = overlayParams.y + offsetY;
        try {
            if (interactionWindow == null) {
                View view = new View(overlayContext());
                view.setBackgroundColor(Color.TRANSPARENT);
                view.setOnTouchListener(overlayTouchListener);
                WindowManager.LayoutParams params = new WindowManager.LayoutParams(w, h,
                        overlayParams.type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT);
                OverlayWindowLayout.apply(params);
                params.x = tx; params.y = ty;
                params.setTitle("ONYX interaction area");
                view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                    @Override public void onViewAttachedToWindow(View v) {
                        if (interactionWindow != v) return;
                        interactionRetryAttempts = 0;
                        handler.removeCallbacks(retryInteractionWindow);
                        // A profile or drag may have changed geometry while attaching.
                        handler.post(retryInteractionWindow);
                    }
                    @Override public void onViewDetachedFromWindow(View v) {
                        if (interactionWindow != v) return;
                        interactionWindow = null;
                        interactionParams = null;
                        scheduleInteractionRetry();
                    }
                });
                interactionWindow = view;
                interactionParams = params;
                interactionAttachDeadline = android.os.SystemClock.uptimeMillis() + 1000;
                windowManager.addView(view, params);
                if (!view.isAttachedToWindow()) {
                    handler.removeCallbacks(retryInteractionWindow);
                    handler.postDelayed(retryInteractionWindow, 1000);
                }
            } else if (interactionParams.x != tx || interactionParams.y != ty
                    || interactionParams.width != w || interactionParams.height != h) {
                interactionParams.x = tx; interactionParams.y = ty;
                interactionParams.width = w; interactionParams.height = h;
                windowManager.updateViewLayout(interactionWindow, interactionParams);
            }
        } catch (RuntimeException error) {
            removeInteractionWindow();
            android.util.Log.w("FloatingFpsService", "Could not attach interaction area", error);
            scheduleInteractionRetry();
        }
    }

    private void removeInteractionWindow() {
        handler.removeCallbacks(retryInteractionWindow);
        View view = interactionWindow;
        interactionWindow = null;
        interactionParams = null;
        if (view != null && windowManager != null) {
            try { windowManager.removeViewImmediate(view); }
            catch (RuntimeException ignored) {}
        }
    }

    private void configureOverlayLock(boolean locked) {
        // A split visual window must pass through touches outside the input window.
        overlayParams.flags = OverlayInteractionPolicy.flags(overlayParams.flags, locked || separateTouch, profileWindowHidden);
        overlayParams.alpha = OverlayInteractionPolicy.alpha(locked || separateTouch, profileWindowHidden, maximumTouchThroughOpacity());
    }

    private float renderWindowAlpha() {
        if (overlayParams == null) return 1f;
        return profileWindowHidden
                ? OverlayInteractionPolicy.alpha(overlayLocked || separateTouch, maximumTouchThroughOpacity())
                : overlayParams.alpha;
    }

    private boolean applyOverlayLock(boolean wanted, OverlayProfileStore.Config config) {
        if (serviceDestroyed || overlayParams == null) return false;
        boolean nextFullOpacity = config.getBoolean(OverlayInteractionPolicy.FULL_OPACITY, false);
        boolean nextSeparateTouch = OverlayInteractionPolicy.separateTouch(nextFullOpacity,
                currentCustomLayout != null && customVisualBounds != null
                        && currentCustomLayout.needsSeparateTouch(customVisualBounds));
        wanted = OverlayInteractionPolicy.effectiveLock(nextFullOpacity, wanted);
        if (wanted == overlayLocked && nextFullOpacity == fullOpacity && nextSeparateTouch == separateTouch) return true;
        boolean previousFullOpacity = fullOpacity, previousSeparateTouch = separateTouch;
        boolean previousLocked = overlayLocked;
        int previousFlags = overlayParams.flags;
        float previousAlpha = overlayParams.alpha;
        fullOpacity = nextFullOpacity;
        separateTouch = nextSeparateTouch;
        configureOverlayLock(wanted);
        try {
            if (attached && overlayRoot != null) windowManager.updateViewLayout(overlayRoot, overlayParams);
            overlayLocked = wanted;
            syncInteractionWindow();
            currentOpacity = -1;
            if (customOverlayView != null) {
                customOverlayView.setWindowOpacity(renderWindowAlpha());
                if (currentCustomLayout != null && !currentCustomLayout.hasBackgroundImage() && overlayBackground != null)
                    overlayBackground.setColor(compensatedColor(overlayBackgroundColor));
            }
            if (customOverlayView == null && overlayBackground != null) {
                updateLegacyBackgroundOpacity(effectiveOverlay.getInt("overlay_opacity", 85));
            }
            if (dragGesture.active()) positionDirty = true;
            dragGesture.cancel();
            refreshNotification();
            return true;
        } catch (RuntimeException error) {
            overlayParams.flags = previousFlags;
            overlayParams.alpha = previousAlpha;
            fullOpacity = previousFullOpacity;
            separateTouch = previousSeparateTouch;
            overlayLocked = previousLocked;
            try {
                if (attached && overlayRoot != null) windowManager.updateViewLayout(overlayRoot, overlayParams);
                syncInteractionWindow();
                if (customOverlayView != null) customOverlayView.setWindowOpacity(renderWindowAlpha());
                currentOpacity = -1;
            } catch (RuntimeException rollbackError) {
                handler.removeCallbacks(reattachOverlayRunnable);
                handler.post(reattachOverlayRunnable);
            }
            android.util.Log.w("FloatingFpsService", "Could not change overlay touch mode", error);
            return false;
        }
    }

    private String positionKey() {
        return OverlayProfileStore.positionKey(overlayDisplayId != android.view.Display.DEFAULT_DISPLAY,
                displayWidth > displayHeight);
    }

    private void updateInteractionContext() {
        OverlayProfileStore.Config config = effectiveOverlay;
        activeInteractionConfig = config;
        String key = positionKey();
        if (!interactionPackage.equals(config.profilePackage) || !interactionPositionKey.equals(key)) {
            interactionPackage = config.profilePackage;
            interactionPositionKey = key;
            positionDirty = true;
            dragGesture.cancel();
        }
        applyOverlayLock(config.getBoolean(PREF_OVERLAY_LOCKED, false), config);
    }

    private int travelX() {
        return OverlayPosition.travel(displayWidth,
                Math.round(overlay.getMeasuredWidth() * overlay.getScaleX()));
    }

    private int travelY() {
        return OverlayPosition.travel(displayHeight,
                Math.round(overlay.getMeasuredHeight() * overlay.getScaleY()));
    }

    private void measureOverlayForPosition() {
        overlay.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
    }

    private void restoreInteractionPosition() {
        restoreInteractionPosition(true);
    }

    // Called only when the normal Android layout pass changes the scaled size.
    // The child is already measured, so this path does not measure again.
    private final Runnable restoreAfterSizeChange = () -> {
        if (!serviceDestroyed && attached && overlayRoot != null
                && !profileWindowHidden && overlayRoot.getVisibility() == View.VISIBLE) {
            restoreInteractionPosition(false);
        }
    };

    private void restoreInteractionPosition(boolean measure) {
        if (overlay == null || overlayParams == null || dragGesture.active() || activeInteractionConfig == null) return;
        int saved = activeInteractionConfig.getInt(interactionPositionKey, OverlayPosition.UNSET);
        if (!positionDirty && restoredPosition == saved) return;
        if (measure) measureOverlayForPosition();
        int nextX = OverlayPosition.valid(saved) ? OverlayPosition.x(saved, travelX()) : dp(12);
        int nextY = OverlayPosition.valid(saved) ? OverlayPosition.y(saved, travelY()) : dp(140);
        x = Math.min(nextX, travelX());
        y = Math.min(nextY, travelY());
        if (overlayParams.x != x || overlayParams.y != y) {
            overlayParams.x = x;
            overlayParams.y = y;
            safeUpdateOverlayLayout();
        }
        syncInteractionWindow();
        restoredPosition = saved;
        positionDirty = false;
    }

    private void rememberDraggedPosition() {
        if (!dragPackage.equals(interactionPackage) || !dragPositionKey.equals(positionKey())) return;
        measureOverlayForPosition();
        int saved = OverlayPosition.pack(x, y, travelX(), travelY());
        OverlayProfileStore.saveInteraction(this, dragPackage, dragPositionKey, saved);
        // Avoid reading an old cached snapshot if a layout callback is already queued.
        activeInteractionConfig = OverlayProfileStore.resolve(this, interactionPackage);
        restoredPosition = saved;
        positionDirty = false;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL,
                    "Floating performance overlay",
                    NotificationManager.IMPORTANCE_LOW);

            channel.setDescription(
                    "Keeps the performance overlay available over games");

            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE))
                    .createNotificationChannel(channel);
        }
    }

    private void setOverlayTextSize(TextView view, float baseDp) {
        view.setTextSize(
                android.util.TypedValue.COMPLEX_UNIT_PX,
                baseDp * overlayContentScale
                        * overlayContext().getResources().getDisplayMetrics().density);
    }

    private LinearLayout makeColumn(int width, int height) {
        LinearLayout column = new LinearLayout(overlayContext());
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_VERTICAL);
        column.setClipChildren(false);
        column.setClipToPadding(false);
        column.setLayoutParams(new LinearLayout.LayoutParams(width, height));
        return column;
    }

    // Fixed-height slot; child positioned by gravity
    private FrameLayout cell(View child, int height, int gravity) {
        FrameLayout cell = new FrameLayout(overlayContext());
        cell.setClipChildren(false);
        cell.setClipToPadding(false);
        cell.addView(child, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                gravity));
        cell.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, height));
        return cell;
    }

    private FrameLayout cell(View child, int height) {
        return cell(child, height, Gravity.CENTER);
    }

    // Same, but with a thin horizontal divider along the bottom edge
    private FrameLayout cellWithBottomLine(View child, int height, int gravity) {
        FrameLayout c = cell(child, height, gravity);
        View line = new View(overlayContext());
        line.setBackgroundColor(DIVIDER);
        c.addView(line, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, dpScaled(1)),
                Gravity.BOTTOM));
        return c;
    }

    private TextView createMetricView(String text) {
        TextView view = new TextView(overlayContext());

        view.setText(text);
        setOverlayTextSize(view, 10);
        view.setTypeface(overlayFont, Typeface.BOLD);
        overlayTextColor = effectiveOverlay.getInt(
                "overlay_text_color",
                Color.WHITE
        );

        view.setTextColor(overlayTextColor);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setSingleLine(true);

        return view;
    }

    private void buildOverlayLayout(
            boolean showFps, boolean showTemperature, boolean showGraph,
            boolean showCpu, boolean showGpu, boolean showRam) {

        updateOverlayFont();
        currentStyle = effectiveOverlay.getInt("overlay_style", STYLE_CLASSIC);
        CustomOverlayLayout custom = effectiveOverlay.customLayout();
        if (custom != null) {
            buildCustomLayout(custom);
            return;
        }
        customOverlayView = null;
        currentCustomLayout = null;
        customVisualBounds = null;
        separateTouch = false;

        if (currentStyle == STYLE_STRIP) {
            buildStripLayout(showFps, showTemperature, showGraph, showCpu, showGpu, showRam);
        } else {
            buildClassicLayout(showFps, showTemperature, showGraph, showCpu, showGpu, showRam);
        }
    }

    private void buildCustomLayout(CustomOverlayLayout layout) {
        updateOverlayFont();
        currentCustomLayout = layout;
        customVisualBounds = layout.visualBounds();
        separateTouch = OverlayInteractionPolicy.separateTouch(fullOpacity, layout.needsSeparateTouch(customVisualBounds));
        currentStyle = effectiveOverlay.getInt("overlay_style", STYLE_CLASSIC);
        currentLayoutConfig = -1;
        currentLayoutMode = -1;
        overlay.removeAllViews();
        overlay.setPadding(0, 0, 0, 0);
        overlay.setMinimumWidth(0);
        overlay.setMinimumHeight(0);
        frameTimeGraph = null;
        overlayAccentColor = layout.accentColor;
        overlayTextColor = layout.textColor;
        currentCustomOpacityOverride = effectiveOverlay.customBackgroundOpacity();
        overlayBackgroundColor = layout.backgroundColor(currentCustomOpacityOverride);
        currentOpacity = -1;
        resolutionWidth = resolutionHeight = 0;
        customOverlayView = new CustomOverlayView(overlayContext());
        customOverlayView.setOverlayFont(overlayFont);
        customOverlayView.setWindowOpacity(renderWindowAlpha());
        customOverlayView.setBackgroundOpacityOverride(currentCustomOpacityOverride);
        customOverlayView.configure(layout, overlayAccentColor, overlayTextColor, overlayBackgroundColor);
        customOverlayView.setRecordingStatus(sessionPrefs.getBoolean("recording", false));
        overlay.addView(customOverlayView, new LinearLayout.LayoutParams(dp(customVisualBounds.width()), dp(customVisualBounds.height())));
        // Image opacity is applied once by the shared canvas renderer. Do not
        // draw the saved solid color behind an image or its transparent margins.
        if (layout.independentInteraction) {
            overlayBackground = null;
            overlay.setBackground(null);
            customOverlayView.setRecordingOutline(recording);
        } else {
            overlayBackground = background(layout.hasBackgroundImage() ? Color.TRANSPARENT : compensatedColor(overlayBackgroundColor));
            overlayBackground.setCornerRadius(dp(layout.backgroundRadius()));
            updateRecordingBorder(false);
            overlay.setBackground(overlayBackground);
        }
        // GradientDrawable must not impose internal padding.
        overlay.setPadding(0, 0, 0, 0);
    }

    // Reuse the display listener already registered for geometry and sleep.
    // No hardware sample, shell request or independent refresh timer is needed.
    private void updateDisplayResolution() {
        if (customOverlayView == null || currentCustomLayout == null
                || !currentCustomLayout.elements[CustomOverlayLayout.DISPLAY_RESOLUTION].enabled) return;
        if (resolutionWidth != displayWidth || resolutionHeight != displayHeight) {
            resolutionWidth = displayWidth;
            resolutionHeight = displayHeight;
            customOverlayView.setDisplayResolution(SurfaceResolution.size(displayWidth, displayHeight));
        }
    }

    private void stopSurfaceSession() {
        if (surfaceSession == null) return;
        if (OverlayMetricsStore.surfaceSession == surfaceSession) OverlayMetricsStore.surfaceSession = null;
        surfaceSession.close();
        surfaceSession = null;
        if (customOverlayView != null) customOverlayView.setSurfaceResolution(SurfaceResolution.NA);
    }

    private void renderSurfaceResolution() {
        if (customOverlayView == null || surfaceSession == null) return;
        ForegroundProfileState.Snapshot fg = OverlayProfileStore.foregroundSnapshot();
        OverlayMetricsStore.SampleSnapshot snapshot = OverlayMetricsStore.readSampleSnapshot();
        String value = snapshot != null && OverlayMetricsStore.isCurrentGeneration(snapshot.generation)
                && fg.timestamp > 0
                ? surfaceSession.value(fg.pkg, fg.changedAt, snapshot.generation) : SurfaceResolution.NA;
        customOverlayView.setSurfaceResolution(value);
    }

    private void updateResolutionElements(CustomOverlayLayout layout) {
        updateDisplayResolution();
        if (!renderEventsEnabled || !layout.elements[CustomOverlayLayout.SURFACE_RESOLUTION].enabled) {
            stopSurfaceSession();
            return;
        }
        if (surfaceSession == null) {
            surfaceSession = new SurfaceResolutionSession(overlayDisplayId,
                    android.os.SystemClock.elapsedRealtimeNanos(), android.os.SystemClock::elapsedRealtime,
                    overlaySampleListener, ResolutionQuery.worker("OnyxResolution"));
            OverlayMetricsStore.surfaceSession = surfaceSession;
        }
        renderSurfaceResolution();
    }

    private void updateDisplayRefreshRateElement() {
        if (customOverlayView == null || currentCustomLayout == null || !screenInteractive
                || !currentCustomLayout.elements[CustomOverlayLayout.SCREEN_REFRESH_RATE].enabled) return;
        if (displayRefreshRateDirty) {
            float hz = Float.NaN;
            try {
                android.view.Display display = overlayDisplayManager == null ? null
                        : overlayDisplayManager.getDisplay(overlayDisplayId);
                if (display != null && display.isValid()) hz = display.getRefreshRate();
            } catch (RuntimeException ignored) { }
            cachedDisplayRefreshRate = DisplayRefreshRate.format(hz);
            displayRefreshRateDirty = false;
        }
        customOverlayView.setDisplayRefreshRate(cachedDisplayRefreshRate);
    }

    private boolean hasSessionDurationElement() {
        return customOverlayView != null && currentCustomLayout != null
                && currentCustomLayout.elements[CustomOverlayLayout.SESSION_DURATION].enabled;
    }

    private long durationDeadline(long fallback) {
        if (!hasSessionDurationElement() || nextSessionDurationAt == 0
                || confirmedHiddenWindow() || !screenInteractive) return fallback;
        return Math.min(fallback, nextSessionDurationAt);
    }

    private void updateSessionDurationElement() {
        nextSessionDurationAt = 0;
        if (!hasSessionDurationElement() || !screenInteractive || confirmedHiddenWindow()) return;
        long start = activeSessionStartElapsedMs();
        long elapsedNow = android.os.SystemClock.elapsedRealtime();
        customOverlayView.setSessionDuration(SessionDuration.seconds(start, elapsedNow));
        long delay = SessionDuration.nextDelay(start, elapsedNow);
        if (delay > 0) nextSessionDurationAt = android.os.SystemClock.uptimeMillis() + delay;
    }

    private void refreshCustomOverlay(CustomOverlayLayout layout, String[] readings, boolean graphChanged) {
        int style = effectiveOverlay.getInt("overlay_style", STYLE_CLASSIC);
        int scale = effectiveOverlay.getInt("overlay_scale", 100);
        boolean rebuild = customOverlayView == null || layout != currentCustomLayout || style != currentStyle
                || !selectedOverlayFont().equals(currentFontId);
        if (rebuild) {
            buildCustomLayout(layout);
            displayRefreshRateDirty = true;
            applyScale(scale);
        } else if (scale != currentScale
                || scaleScreenWidth != displayWidth
                || scaleScreenHeight != displayHeight) {
            applyScale(scale);
        }
        int opacityOverride = effectiveOverlay.customBackgroundOpacity();
        if (opacityOverride != currentCustomOpacityOverride) {
            currentCustomOpacityOverride = opacityOverride;
            overlayBackgroundColor = layout.backgroundColor(opacityOverride);
            customOverlayView.setBackgroundOpacityOverride(opacityOverride);
            if (overlayBackground != null && !layout.hasBackgroundImage())
                overlayBackground.setColor(compensatedColor(overlayBackgroundColor));
        }
        recording = sessionPrefs.getBoolean("recording", false);
        customOverlayView.setRecordingStatus(recording);
        updateRecordingBorder(!layout.elements[CustomOverlayLayout.BACKGROUND].enabled);
        String label = graphLabel(readings[2]);
        if (!java.util.Objects.equals(label, readings[2])) {
            readings = readings.clone();
            readings[2] = label;
        }
        customOverlayView.setRamGb(effectiveOverlay.getBoolean(OverlayProfileStore.RAM_GB, false));
        customOverlayView.setInternetLatency(internetLatency.value());
        updateDisplayRefreshRateElement();
        customOverlayView.setReadings(readings, frameHistory, graphChanged);
        restoreOverlayVisibility();
        updateResolutionElements(layout);
        updateSessionDurationElement();
        if (nextSessionDurationAt != 0 && (scheduledFallbackAt == 0
                || nextSessionDurationAt < scheduledFallbackAt)) scheduleOverlayRefresh();
    }

    private boolean setProfileWindowHidden(boolean hidden) {
        if (overlayRoot == null || overlay == null || overlayParams == null) return false;
        if (hidden) {
            removeInteractionWindow();
            // Retain the attached root and its measured size; suppress all
            // rendered content, touches, and drag state while auto-hidden.
            overlay.setVisibility(View.INVISIBLE);
            dragGesture.cancel();
        }
        if (profileWindowHidden == hidden
                && overlayRoot.getVisibility() == View.VISIBLE
                && (hidden || overlay.getVisibility() == View.VISIBLE)) return true;
        boolean previousHidden = profileWindowHidden;
        int previousFlags = overlayParams.flags;
        float previousAlpha = overlayParams.alpha;
        profileWindowHidden = hidden;
        configureOverlayLock(overlayLocked);
        try {
            overlayRoot.setVisibility(View.VISIBLE);
            if (attached && overlayRoot.isAttachedToWindow()) {
                windowManager.updateViewLayout(overlayRoot, overlayParams);
            }
        } catch (RuntimeException error) {
            profileWindowHidden = previousHidden;
            overlayParams.flags = previousFlags;
            overlayParams.alpha = previousAlpha;
            android.util.Log.w("OnyxOverlayVisibility", "Could not update hidden window; retrying", error);
            return false;
        }
        if (!hidden) {
            overlay.setVisibility(View.VISIBLE);
            overlayRoot.requestLayout();
        }
        syncInteractionWindow();
        // An event can reveal the overlay while a slow hidden tick is pending.
        // Restart visible cadence now rather than wait for that old deadline.
        updateRenderEventGate();
        if (previousHidden != hidden) scheduleOverlayRefresh();
        return true;
    }

    private void restoreOverlayVisibility() {
        if (overlayRoot == null || overlay == null
                || (!profileWindowHidden && overlay.getVisibility() == View.VISIBLE
                    && overlayRoot.getVisibility() == View.VISIBLE)) return;
        if (!setProfileWindowHidden(false)) return;
        if (getSharedPreferences("app_settings", MODE_PRIVATE).getBoolean(PerformanceTimings.PREF, false))
            android.util.Log.i("OnyxOverlayVisibility", "Visible after profile switch: "
                    + OverlayProfileStore.lastConfirmedPackage());
        if (attached && !overlayRoot.isAttachedToWindow()) {
            handler.removeCallbacks(reattachOverlayRunnable);
            handler.post(reattachOverlayRunnable);
        }
    }

    private void logHiddenHeartbeat() {
        if (!profileWindowHidden || !getSharedPreferences("app_settings", MODE_PRIVATE)
                .getBoolean(PerformanceTimings.PREF, false)) return;
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastHiddenHeartbeatMs != 0 && now - lastHiddenHeartbeatMs < 5000) return;
        lastHiddenHeartbeatMs = now;
        android.util.Log.d("OnyxOverlayVisibility", "hidden heartbeat: attached="
                + (overlayRoot != null && overlayRoot.isAttachedToWindow())
                + " sampling=" + backgroundSamplingEnabled
                + " generation=" + tickGeneration
                + " current=" + OverlayMetricsStore.isCurrentGeneration(tickGeneration)
                + " appOwner=" + OverlayMetricsStore.isAppSamplingNeeded()
                + " sampleStartAgeMs=" + (lastBackgroundSampleStartMs == 0
                        ? -1 : now - lastBackgroundSampleStartMs)
                + " sampleFinishAgeMs=" + (lastBackgroundSampleFinishMs == 0
                        ? -1 : now - lastBackgroundSampleFinishMs));
    }

    private void buildStripLayout(
            boolean showFps, boolean showTemperature, boolean showGraph,
            boolean showCpu, boolean showGpu, boolean showRam) {

        overlay.removeAllViews();
        overlay.setClipChildren(false);
        overlay.setClipToPadding(false);

        // Strip mode always keeps the larger FPS number and its label.
        final boolean compactFps = false;

        overlayAccentColor = effectiveOverlay.getInt(
                "overlay_accent_color", Color.rgb(69, 168, 245));

        // views (always created, the updater touches all of them)
        fpsView = createMetricView("--");
        fpsView.setIncludeFontPadding(false);
        setOverlayTextSize(fpsView, compactFps ? 14 : 17);
        fpsView.setGravity(Gravity.CENTER);
        fpsView.setTextColor(overlayAccentColor);

        fpsLabelView = createMetricView("FPS");
        TextView fpsLabel = fpsLabelView;
        setOverlayTextSize(fpsLabel, 5);
        fpsLabel.setTranslationY(-dpScaled(9));

        temperatureView = createMetricView("--°C");
        temperatureView.setGravity(Gravity.CENTER);

        batteryIconView = new ImageView(overlayContext());
        batteryIconView.setImageResource(R.drawable.ic_battery_temp);
        batteryIconView.setScaleType(ImageView.ScaleType.FIT_CENTER);

        frameTimeView = createMetricView("--.- ms");
        setOverlayTextSize(frameTimeView, 7);
        frameTimeView.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        frameTimeGraph = new FrameTimeGraphView(overlayContext());

        cpuView = createMetricView("CPU --%");
        gpuView = createMetricView("GPU --%");
        ramView = createMetricView(effectiveOverlay.getBoolean(OverlayProfileStore.RAM_GB, false) ? "RAM -- GB" : "RAM --%");
        setOverlayTextSize(cpuView, 8);
        setOverlayTextSize(gpuView, 8);
        setOverlayTextSize(ramView, 8);
        cpuView.setGravity(Gravity.CENTER);
        gpuView.setGravity(Gravity.CENTER);
        ramView.setGravity(Gravity.CENTER);

        final boolean showCpuFreq = effectiveOverlay.getBoolean("show_cpu_freq", true)
                && overlayMetricAvailable(HardwarePathProfile.CPU_FREQUENCY);
        final boolean showGpuFreq = effectiveOverlay.getBoolean("show_gpu_freq", true)
                && overlayMetricAvailable(HardwarePathProfile.GPU_FREQUENCY);
        final boolean hasCpu = showCpu || showCpuFreq;
        final boolean hasGpu = showGpu || showGpuFreq;

        int freqColor = Color.argb(175,
                Color.red(overlayTextColor),
                Color.green(overlayTextColor),
                Color.blue(overlayTextColor));

        cpuFreqView = createMetricView("@ --.-- GHz");
        setOverlayTextSize(cpuFreqView, 6);
        cpuFreqView.setTextColor(freqColor);
        cpuFreqView.setGravity(Gravity.CENTER);

        gpuFreqView = createMetricView("@ --- MHz");
        setOverlayTextSize(gpuFreqView, 6);
        gpuFreqView.setTextColor(freqColor);
        gpuFreqView.setGravity(Gravity.CENTER);

        if (!showCpu && showCpuFreq) {
            setOverlayTextSize(cpuView, 6);
            cpuView.setText("CPU");
            cpuView.setGravity(Gravity.START);
        }
        if (!showGpu && showGpuFreq) {
            setOverlayTextSize(gpuView, 6);
            gpuView.setText("GPU");
            gpuView.setGravity(Gravity.START);
        }

        // fixed widths so values don't make the strip jitter
        int fpsNumW = (int) Math.ceil(fpsView.getPaint().measureText("000"));
        int tempTextW = (int) Math.ceil(
                temperatureView.getPaint().measureText("88.8°C")) + dpScaled(2);
        int slot = (int) Math.ceil(Math.max(
                cpuView.getPaint().measureText("CPU 100%"),
                Math.max(gpuView.getPaint().measureText("GPU 100%"),
                        ramView.getPaint().measureText(effectiveOverlay.getBoolean(OverlayProfileStore.RAM_GB, false) ? "RAM 99.9 GB" : "RAM 100%")))) + dpScaled(2);
        if (showCpuFreq || showGpuFreq) {
            int freqSlot = (int) Math.ceil(Math.max(
                    cpuFreqView.getPaint().measureText("@ 4.80 GHz"),
                    gpuFreqView.getPaint().measureText("@ 1200 MHz"))) + dpScaled(2);
            slot = Math.max(slot, freqSlot);
        }

        overlayContent = new LinearLayout(overlayContext());
        overlayContent.setOrientation(LinearLayout.HORIZONTAL);
        overlayContent.setGravity(Gravity.CENTER_VERTICAL);
        overlayContent.setClipChildren(false);
        overlayContent.setClipToPadding(false);
        overlayContent.setMinimumHeight(dpScaled(28));

        // section 1: FPS + temp
        if (showFps || showTemperature) {
            LinearLayout left = new LinearLayout(overlayContext());
            left.setOrientation(LinearLayout.HORIZONTAL);
            left.setGravity(Gravity.CENTER_VERTICAL);
            left.setClipChildren(false);

            if (showFps) {
                LinearLayout fpsRow = new LinearLayout(overlayContext());
                fpsRow.setOrientation(LinearLayout.HORIZONTAL);
                fpsRow.setGravity(Gravity.CENTER_VERTICAL);
                fpsRow.setClipChildren(false);
                fpsRow.addView(fpsView, new LinearLayout.LayoutParams(
                        fpsNumW, ViewGroup.LayoutParams.WRAP_CONTENT));
                if (!compactFps) {
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT);
                    lp.leftMargin = dpScaled(2);
                    fpsRow.addView(fpsLabel, lp);
                }
                left.addView(fpsRow);
            }

            if (showTemperature) {
                LinearLayout tempRow = new LinearLayout(overlayContext());
                tempRow.setOrientation(LinearLayout.HORIZONTAL);
                tempRow.setGravity(Gravity.CENTER_VERTICAL);
                tempRow.addView(batteryIconView, new LinearLayout.LayoutParams(
                        dpScaled(11), dpScaled(10)));
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                        tempTextW, ViewGroup.LayoutParams.WRAP_CONTENT);
                tp.leftMargin = dpScaled(1);
                tempRow.addView(temperatureView, tp);

                LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                rp.leftMargin = showFps ? dpScaled(10) : 0;
                left.addView(tempRow, rp);
            }
            addStripSection(left);
        }

        // section 2: graph with ms on top
        if (showGraph) {
            int graphW = dpScaled(80);
            FrameLayout graphBlock = new FrameLayout(overlayContext());
            graphBlock.setClipChildren(false);
            graphBlock.addView(frameTimeGraph, new FrameLayout.LayoutParams(
                    graphW, dpScaled(18), Gravity.BOTTOM));
            graphBlock.addView(frameTimeView, new FrameLayout.LayoutParams(
                    graphW, dpScaled(12), Gravity.TOP));
            graphBlock.setLayoutParams(new LinearLayout.LayoutParams(
                    graphW, dpScaled(28)));
            addStripSection(graphBlock);
        }

        // section 3: CPU · GPU
        if (hasCpu || hasGpu || showRam) {
            LinearLayout stats = new LinearLayout(overlayContext());
            stats.setOrientation(LinearLayout.HORIZONTAL);
            stats.setGravity(Gravity.CENTER_VERTICAL);
            stats.setClipChildren(false);

            if (hasCpu) {
                stats.addView(
                        makeMetricSlot(cpuView, cpuFreqView, showCpu, showCpuFreq),
                        new LinearLayout.LayoutParams(
                                slot, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            if (hasCpu && hasGpu) {
                TextView dot = createMetricView("·");
                dot.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams dp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT);
                dp.leftMargin = dpScaled(4);
                dp.rightMargin = dpScaled(4);
                stats.addView(dot, dp);
            }
            if (hasGpu) {
                stats.addView(
                        makeMetricSlot(gpuView, gpuFreqView, showGpu, showGpuFreq),
                        new LinearLayout.LayoutParams(
                                slot, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            if (showRam) {
                if (hasCpu || hasGpu) addStripSeparator(stats);
                stats.addView(ramView, new LinearLayout.LayoutParams(
                        slot, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            addStripSection(stats);
        }

        currentLayoutMode = showGraph ? 1 : ((hasCpu || hasGpu || showRam) ? 2 : 3);

        overlay.addView(overlayContent);
        overlay.setPadding(dpScaled(8), dpScaled(3), dpScaled(8), dpScaled(3));

        int opacity = effectiveOverlay.getInt("overlay_opacity", 85);
        overlayBackgroundColor = effectiveOverlay.getInt(
                "overlay_background_color", Color.rgb(20, 25, 32));

        overlayBackground = background(Color.argb(
                compensatedBackgroundAlpha(opacity),
                Color.red(overlayBackgroundColor),
                Color.green(overlayBackgroundColor),
                Color.blue(overlayBackgroundColor)));
        overlay.setBackground(overlayBackground);
    }

    private void addStripSeparator(LinearLayout stats) {
        TextView dot = createMetricView("·");
        dot.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        params.leftMargin = dpScaled(4);
        params.rightMargin = dpScaled(4);
        stats.addView(dot, params);
    }

    // Adds a section, with a thin divider before it if it isn't the first
    private void addStripSection(View section) {
        if (overlayContent.getChildCount() > 0) {
            View d = new View(overlayContext());
            d.setBackgroundColor(DIVIDER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    Math.max(1, dpScaled(1)), dpScaled(18));
            lp.leftMargin = dpScaled(6);
            lp.rightMargin = dpScaled(6);
            overlayContent.addView(d, lp);
        }
        overlayContent.addView(section);
    }

    private View makeMetricSlot(
            TextView primary, TextView freq, boolean showLoad, boolean showFreq) {
        if (!showFreq) return primary;
        LinearLayout col = new LinearLayout(overlayContext());
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(showLoad
                ? Gravity.CENTER
                : (Gravity.START | Gravity.CENTER_VERTICAL));
        col.addView(primary, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams freqParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        if (!showLoad) {
            freqParams.leftMargin = dpScaled(4);
        }
        col.addView(freq, freqParams);
        return col;
    }

    private void buildClassicLayout(
            boolean showFps,
            boolean showTemperature,
            boolean showGraph,
            boolean showCpu,
            boolean showGpu,
            boolean showRam) {

        overlay.removeAllViews();
        overlay.setClipChildren(false);
        overlay.setClipToPadding(false);

        final boolean showCpuFreq = effectiveOverlay.getBoolean("show_cpu_freq", true)
                && overlayMetricAvailable(HardwarePathProfile.CPU_FREQUENCY);
        final boolean showGpuFreq = effectiveOverlay.getBoolean("show_gpu_freq", true)
                && overlayMetricAvailable(HardwarePathProfile.GPU_FREQUENCY);
        final boolean hasCpu = showCpu || showCpuFreq;
        final boolean hasGpu = showGpu || showGpuFreq;
        final boolean showCpuGpu = hasCpu || hasGpu;
        final boolean compactFps = showRam && showTemperature;

        // ---------- views (always created; the updater touches all of them) ----------
        overlayAccentColor = effectiveOverlay.getInt(
                "overlay_accent_color", Color.rgb(69, 168, 245));

        fpsView = createMetricView("--");
        setOverlayTextSize(fpsView, compactFps ? 16 : 22);
        fpsView.setGravity(Gravity.CENTER);
        fpsView.setTextColor(overlayAccentColor);

        fpsLabelView = createMetricView("FPS");
        TextView fpsLabel = fpsLabelView;
        setOverlayTextSize(fpsLabel, 6);

        temperatureView = createMetricView("--°C");
        temperatureView.setGravity(Gravity.CENTER);

        batteryIconView = new ImageView(overlayContext());
        batteryIconView.setImageResource(R.drawable.ic_battery_temp);
        batteryIconView.setScaleType(ImageView.ScaleType.FIT_CENTER);

        frameTimeView = createMetricView("--.- ms");
        frameTimeView.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        frameTimeGraph = new FrameTimeGraphView(overlayContext());

        cpuView = createMetricView("CPU --%");
        gpuView = createMetricView("GPU --%");
        int freqColor = Color.argb(175,
                Color.red(overlayTextColor),
                Color.green(overlayTextColor),
                Color.blue(overlayTextColor));

        cpuFreqView = createMetricView("@ --.-- GHz");
        setOverlayTextSize(cpuFreqView, 7);
        cpuFreqView.setTextColor(freqColor);
        cpuFreqView.setGravity(Gravity.CENTER);

        gpuFreqView = createMetricView("@ --- MHz");
        setOverlayTextSize(gpuFreqView, 7);
        gpuFreqView.setTextColor(freqColor);
        gpuFreqView.setGravity(Gravity.CENTER);

        if (!showCpu && showCpuFreq) {
            setOverlayTextSize(cpuView, 6);
            cpuView.setText("CPU");
            cpuView.setGravity(Gravity.START);
        }
        if (!showGpu && showGpuFreq) {
            setOverlayTextSize(gpuView, 6);
            gpuView.setText("GPU");
            gpuView.setGravity(Gravity.START);
        }
        ramView = createMetricView(effectiveOverlay.getBoolean(OverlayProfileStore.RAM_GB, false) ? "RAM -- GB" : "RAM --%");
        cpuView.setGravity(Gravity.CENTER);
        gpuView.setGravity(Gravity.CENTER);
        ramView.setGravity(Gravity.CENTER);

        // ---------- widths, measured from the real font (worst-case text) ----------
        int fpsNumW = (int) Math.ceil(fpsView.getPaint().measureText("000"));
        // The label is always plain "FPS". It sits to the right of the number
        // (raised a bit) and is drawn outside the FPS block, so the number
        // itself stays centered with the battery/temperature row.
        //
        // ADJUST THE LABEL HERE (in dp):
        //   FPS_LABEL_NUDGE_X: + moves the label right, - moves it left
        //   FPS_LABEL_NUDGE_Y: - moves the label up,    + moves it down
        final int FPS_LABEL_NUDGE_X = -9;
        final int FPS_LABEL_NUDGE_Y = -15;
        int fpsLabelW = (int) Math.ceil(fpsLabel.getPaint().measureText("FPS"));
        fpsLabel.setTranslationX((fpsNumW + fpsLabelW) / 2f + dpScaled(FPS_LABEL_NUDGE_X));
        fpsLabel.setTranslationY(dpScaled(FPS_LABEL_NUDGE_Y));
        int fpsRowW = fpsNumW;

        int tempTextW = (int) Math.ceil(
                temperatureView.getPaint().measureText("88.8°C")) + dpScaled(2);
        int tempRowW = dpScaled(11) + dpScaled(1) + tempTextW;

        int ramW = (int) Math.ceil(ramView.getPaint().measureText(effectiveOverlay.getBoolean(OverlayProfileStore.RAM_GB, false) ? "RAM 99.9 GB" : "RAM 100%"))
                + dpScaled(2);
        int freqSlot = (int) Math.ceil(Math.max(
                cpuFreqView.getPaint().measureText("@ 4.80 GHz"),
                gpuFreqView.getPaint().measureText("@ 1200 MHz"))) + dpScaled(2);
        int slot = (int) Math.ceil(Math.max(
                cpuView.getPaint().measureText("CPU 100%"),
                gpuView.getPaint().measureText("GPU 100%"))) + dpScaled(2);
        if (showCpuFreq || showGpuFreq) {
            slot = Math.max(slot, freqSlot);
        }
        int sepMargin = dpScaled(5);
        int sepW = (int) Math.ceil(cpuView.getPaint().measureText("|"))
                + sepMargin * 2;
        int cpuGpuRowW = (hasCpu ? slot : 0) + (hasGpu ? slot : 0)
                + (hasCpu && hasGpu ? sepW : 0);

        int leftW = Math.max(
                Math.max(showFps ? fpsRowW : 0, showTemperature ? tempRowW : 0),
                showRam ? ramW : 0);
        int rightW = showGraph
                ? Math.max(dpScaled(100), showCpuGpu ? cpuGpuRowW : 0)
                : slot;

        // ---------- heights ----------
        int fpsH = dpScaled(compactFps ? 24 : 38);
        int graphH = dpScaled(36);
        int tempH = dpScaled(16);
        int ramH = dpScaled(16);
        int cpuRowH = dpScaled((showCpuFreq || showGpuFreq) ? 26 : 16);

        int lineH = dpScaled(1);
        int lineMargin = dpScaled((showCpuFreq || showGpuFreq) ? 3 : 1);
        int cpuStackItemH = dpScaled(showCpuFreq ? 26 : 18);
        int gpuStackItemH = dpScaled(showGpuFreq ? 26 : 18);
        int stackH = (hasCpu ? cpuStackItemH : 0)
                + (hasGpu ? gpuStackItemH : 0)
                + (hasCpu && hasGpu ? lineH + lineMargin * 2 : 0);

        // Items with a partner in their column share rows; lone items center
        boolean leftTwo = showFps && showTemperature;
        boolean rightTwo = showGraph && showCpuGpu;

        int topH = Math.max(leftTwo ? fpsH : 0, rightTwo ? graphH : 0);
        int botH = Math.max(leftTwo ? tempH : 0, rightTwo ? cpuRowH : 0);

        int leftSingleH = showFps ? fpsH : (showTemperature ? tempH : 0);
        int rightSingleH = showGraph ? graphH : (showCpuGpu ? stackH : 0);

        boolean leftFpsRamPair = showFps && showRam
                && !showTemperature && showGraph && showCpuGpu;
        int leftStackH = leftFpsRamPair
                ? topH + botH
                : (showFps ? fpsH : 0)
                + (showRam ? ramH : 0)
                + (showTemperature ? tempH : 0);
        int contentH = showRam
                ? Math.max(leftStackH, rightTwo ? topH + botH : rightSingleH)
                : Math.max(topH + botH, Math.max(
                leftTwo ? 0 : leftSingleH,
                rightTwo ? 0 : rightSingleH));

        // ---------- left column: FPS over temp ----------
        FrameLayout fpsRow = new FrameLayout(overlayContext());
        fpsRow.setClipChildren(false);
        fpsRow.setClipToPadding(false);
        if (!compactFps) {
            fpsRow.addView(fpsView, new FrameLayout.LayoutParams(
                    fpsNumW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
            fpsRow.addView(fpsLabel, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        }

        LinearLayout tempRow = new LinearLayout(overlayContext());
        tempRow.setOrientation(LinearLayout.HORIZONTAL);
        tempRow.setGravity(Gravity.CENTER_VERTICAL);
        tempRow.setClipChildren(false);
        tempRow.setClipToPadding(false);
        tempRow.addView(batteryIconView, new LinearLayout.LayoutParams(
                dpScaled(11), dpScaled(10)));
        LinearLayout.LayoutParams tempTextParams = new LinearLayout.LayoutParams(
                tempTextW, ViewGroup.LayoutParams.WRAP_CONTENT);
        tempTextParams.leftMargin = dpScaled(1);
        tempRow.addView(temperatureView, tempTextParams);

        leftColumn = makeColumn(leftW, contentH);

        if (showRam) {
            if (leftFpsRamPair) {
                // Mirror the original FPS / battery-temperature pairing:
                // RAM takes the battery-temperature row when temperature is off.
                View fpsContent = compactFps ? fpsView : fpsRow;
                leftColumn.addView(cellWithBottomLine(
                        fpsContent, topH, Gravity.CENTER));
                leftColumn.addView(cell(ramView, botH));
            } else {
                int remaining = (showFps ? 1 : 0) + 1
                        + (showTemperature ? 1 : 0);
                if (showFps) {
                    remaining--;
                    View fpsContent = compactFps ? fpsView : fpsRow;
                    leftColumn.addView(remaining > 0
                            ? cellWithBottomLine(fpsContent, fpsH, Gravity.CENTER)
                            : cell(fpsContent, fpsH));
                }
                if (showTemperature) {
                    remaining--;
                    leftColumn.addView(remaining > 0
                            ? cellWithBottomLine(tempRow, tempH, Gravity.CENTER)
                            : cell(tempRow, tempH));
                }
                remaining--;
                leftColumn.addView(cell(ramView, ramH));
            }
        } else if (leftTwo) {
            leftColumn.addView(cellWithBottomLine(fpsRow, topH, Gravity.CENTER));
            leftColumn.addView(cell(tempRow, botH));
        } else if (showFps) {
            leftColumn.addView(cell(fpsRow, contentH));      // alone: centered
        } else if (showTemperature) {
            leftColumn.addView(cell(tempRow, contentH));     // alone: centered
        }

        // ---------- right column: graph over CPU|GPU, or a centered stack ----------
        rightColumn = makeColumn(rightW, contentH);

        FrameLayout graphBlock = null;

        if (showGraph) {
            graphBlock = new FrameLayout(overlayContext());
            graphBlock.setClipChildren(false);
            graphBlock.addView(frameTimeGraph,
                    new FrameLayout.LayoutParams(rightW, graphH));
            graphBlock.addView(frameTimeView,
                    new FrameLayout.LayoutParams(
                            rightW, dpScaled(14), Gravity.TOP));
        }

        if (showCpuGpu) {
            cpuGpuRow = new LinearLayout(overlayContext());
            cpuGpuRow.setClipChildren(false);
            cpuGpuRow.setClipToPadding(false);

            if (showGraph) {
                // CPU | GPU under the graph
                cpuGpuRow.setOrientation(LinearLayout.HORIZONTAL);
                cpuGpuRow.setGravity(Gravity.CENTER_VERTICAL);

                if (hasCpu) {
                    cpuGpuRow.addView(
                            makeMetricSlot(cpuView, cpuFreqView, showCpu, showCpuFreq),
                            new LinearLayout.LayoutParams(
                                    slot, ViewGroup.LayoutParams.WRAP_CONTENT));
                }

                if (hasCpu && hasGpu) {
                    TextView separator = createMetricView("|");
                    separator.setGravity(Gravity.CENTER);
                    LinearLayout.LayoutParams sepParams =
                            new LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT,
                                    ViewGroup.LayoutParams.WRAP_CONTENT);
                    sepParams.leftMargin = sepMargin;
                    sepParams.rightMargin = sepMargin;
                    cpuGpuRow.addView(separator, sepParams);
                }

                if (hasGpu) {
                    cpuGpuRow.addView(
                            makeMetricSlot(gpuView, gpuFreqView, showGpu, showGpuFreq),
                            new LinearLayout.LayoutParams(
                                    slot, ViewGroup.LayoutParams.WRAP_CONTENT));
                }
            } else {
                // stacked CPU / line / GPU
                cpuGpuRow.setOrientation(LinearLayout.VERTICAL);
                cpuGpuRow.setGravity(Gravity.CENTER_HORIZONTAL);

                if (hasCpu) {
                    cpuGpuRow.addView(
                            makeMetricSlot(cpuView, cpuFreqView, showCpu, showCpuFreq),
                            new LinearLayout.LayoutParams(slot, cpuStackItemH));
                }

                if (hasCpu && hasGpu) {
                    View line = new View(overlayContext());
                    line.setBackgroundColor(DIVIDER);
                    LinearLayout.LayoutParams lineParams =
                            new LinearLayout.LayoutParams(slot, lineH);
                    lineParams.topMargin = lineMargin;
                    lineParams.bottomMargin = lineMargin;
                    cpuGpuRow.addView(line, lineParams);
                }

                if (hasGpu) {
                    cpuGpuRow.addView(
                            makeMetricSlot(gpuView, gpuFreqView, showGpu, showGpuFreq),
                            new LinearLayout.LayoutParams(slot, gpuStackItemH));
                }
            }
        }

        if (rightTwo) {
            rightColumn.addView(cellWithBottomLine(
                    graphBlock, topH, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
            rightColumn.addView(cell(cpuGpuRow, botH));
        } else if (showGraph) {
            rightColumn.addView(cell(graphBlock, contentH));   // alone: centered
        } else if (showCpuGpu) {
            rightColumn.addView(cell(cpuGpuRow, contentH));    // stack: centered
        }

        // ---------- assemble ----------
        overlayContent = new LinearLayout(overlayContext());
        overlayContent.setOrientation(LinearLayout.HORIZONTAL);
        overlayContent.setGravity(Gravity.CENTER_VERTICAL);
        overlayContent.setClipChildren(false);
        overlayContent.setClipToPadding(false);

        boolean hasLeft = showFps || showTemperature || showRam;
        boolean hasRight = showGraph || showCpuGpu;

        if (hasLeft) {
            overlayContent.addView(leftColumn);
        }

        if (hasLeft && hasRight) {
            FrameLayout divider = new FrameLayout(overlayContext());
            View vLine = new View(overlayContext());
            vLine.setBackgroundColor(DIVIDER);
            divider.addView(vLine, new FrameLayout.LayoutParams(
                    Math.max(1, dpScaled(1)),
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    Gravity.CENTER_HORIZONTAL));
            overlayContent.addView(divider,
                    new LinearLayout.LayoutParams(dpScaled(12), contentH));
        }

        if (hasRight) {
            overlayContent.addView(rightColumn);
        }

        currentLayoutMode = showGraph ? 1 : ((showCpuGpu || showRam) ? 2 : 3);

        overlay.addView(overlayContent);
        overlay.setPadding(dpScaled(7), dpScaled(6), dpScaled(7), dpScaled(6));

        int opacity = effectiveOverlay.getInt("overlay_opacity", 85);

        overlayBackgroundColor = effectiveOverlay.getInt(
                "overlay_background_color", Color.rgb(20, 25, 32));

        overlayBackground = background(
                Color.argb(
                        compensatedBackgroundAlpha(opacity),
                        Color.red(overlayBackgroundColor),
                        Color.green(overlayBackgroundColor),
                        Color.blue(overlayBackgroundColor)));

        overlay.setBackground(overlayBackground);
    }

    private int compensatedColor(int color) {
        return (color & 0x00ffffff) | (OverlayInteractionPolicy.compensateAlpha(color >>> 24,
                renderWindowAlpha()) << 24);
    }

    private int compensatedBackgroundAlpha(int opacity) {
        return OverlayInteractionPolicy.compensateAlpha((int) (255 * opacity / 100f),
                renderWindowAlpha());
    }

    private void updateLegacyBackgroundOpacity(int opacity) {
        overlayBackground.setColor(Color.argb(compensatedBackgroundAlpha(opacity),
                Color.red(overlayBackgroundColor), Color.green(overlayBackgroundColor),
                Color.blue(overlayBackgroundColor)));
        currentOpacity = opacity;
    }

    private void updateRecordingBorder(boolean transparentWhenIdle) {
        if (currentCustomLayout != null && currentCustomLayout.independentInteraction) {
            if (customOverlayView != null) customOverlayView.setRecordingOutline(recording);
            return;
        }
        if (overlayBackground == null) return;
        int color = currentCustomLayout != null ? currentCustomLayout.outlineColor(recording)
                : recording ? Color.rgb(128, 0, 32)
                : transparentWhenIdle ? Color.TRANSPARENT : Color.argb(100, 255, 255, 255);
        int width = currentCustomLayout != null && !currentCustomLayout.showDefaultOutline ? 0 : dp(1);
        if (!renderState.needsStroke(overlayBackground, width, color)) return;
        overlayBackground.setStroke(width, color);
        renderState.strokeApplied(overlayBackground, width, color);
    }

    private GradientDrawable background(int color) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(6));
        int width = dp(1);
        int border = Color.argb(100, 255, 255, 255);
        bg.setStroke(width, border);
        renderState.strokeApplied(bg, width, border);
        return bg;
    }

    private void setMetricLabel(int index, TextView view, String prefix, String value) {
        if (view == null || view.getVisibility() == View.GONE) return;
        OverlayTextCache cache = metricLabels[index];
        if (cache == null) metricLabels[index] = cache = new OverlayTextCache();
        setTextIfChanged(view, cache.display(prefix, value));
    }

    private static void setTextIfChanged(TextView view, String value) {
        if (view != null && !value.contentEquals(view.getText())) {
            view.setText(value);
        }
    }



    private int reattachAttempts = 0;

    private final Runnable reattachOverlayRunnable = () -> {
        if (serviceDestroyed || overlayRoot == null
                || windowManager == null
                || !overlayPrefs.getBoolean("overlay_enabled", false)) {
            return;
        }

        try {
            if (attached && overlayRoot.isAttachedToWindow()) {
                windowManager.updateViewLayout(overlayRoot, overlayParams);
                syncInteractionWindow();
                reattachAttempts = 0;
                return;
            }
            if (attached) {
                // This branch has no attached window. Removing an already
                // detached view throws and prevents the recovery addView.
                setAttached(false);
            }
            if (overlayRoot.getParent() != null) {
                try { windowManager.removeViewImmediate(overlayRoot); } catch (Exception ignored) {}
            }
            removeInteractionWindow();
            windowManager.addView(overlayRoot, overlayParams);
            setAttached(true);
            DisplayDiagnostics.attached(overlayRoot, overlayDisplayId, overlayParams.type);
            syncInteractionWindow();
            overlayRoot.post(this::syncInteractionWindow);
            reattachAttempts = 0;
            cancelFallback();
            requestImmediateOverlayRefresh();
        } catch (Exception e) {
            DisplayDiagnostics.error("Reattach display " + overlayDisplayId, e);
            android.util.Log.w("FloatingFpsService",
                    "Unable to reattach overlay after app handoff", e);
            if (reattachAttempts++ < 10 && !serviceDestroyed
                    && overlayPrefs.getBoolean("overlay_enabled", false)) {
                final View failedRoot = overlayRoot;
                handler.postDelayed(() -> {
                    if (overlayRoot == failedRoot) retryOverlayReattach();
                }, 1000);
            } else if (reattachAttempts >= 10) {
                failOverlayAttachment();
            }
        }
    };

    private void retryOverlayReattach() {
        if (serviceDestroyed || overlayRoot == null || windowManager == null || !overlayEnabled()
                || (attached && overlayRoot.isAttachedToWindow())) return;
        handler.post(reattachOverlayRunnable);
    }

    /** Ask MainActivity to handle the toggle; if nobody answers, recover here. */
    private void forwardToAppOrRecover() {
        Intent intent = new Intent(ACTION_TOGGLE);
        intent.setPackage(getPackageName());
        sendOrderedBroadcast(intent, null, new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent ignored) {
                if (getResultCode() == android.app.Activity.RESULT_OK) return; // activity handled it
                if (serviceDestroyed) return;

                boolean wasRecording = sessionPrefs.getBoolean("recording", false);
                String owner = sessionPrefs.getString("owner", SESSION_OWNER_NONE);
                if (!wasRecording) {
                    setBackgroundRecording(true);
                } else if (SESSION_OWNER_OVERLAY.equals(owner)) {
                    setBackgroundRecording(false);
                } else {
                    // Stale app-owned session: its activity is gone, so clear it.
                    sessionPrefs.edit()
                            .putBoolean("recording", false)
                            .putString("owner", SESSION_OWNER_NONE)
                            .apply();
                    sendRecordingStateChanged();
                    cancelFallback();
                    if (attached) requestImmediateOverlayRefresh();
                }
            }
        }, handler, android.app.Activity.RESULT_CANCELED, null, null);
    }

    private void failOverlayAttachment() {
        if (overlayPrefs != null) {
            overlayPrefs.edit().putBoolean("overlay_enabled", false)
                    .remove("auto_started").remove("auto_persist")
                    .putBoolean("overlay_engine_active", false).apply();
        }
        setAttached(false);
        updateRecordingObserver();
        sendOverlayStateChanged();
        if (overlayRecordingActive()) {
            refreshNotification();
            startBackgroundSampling();
        } else {
            parkHiddenIfIdle();
        }
    }

    private boolean attachOverlay() {
        if (!overlayEnabled()) {
            DisplayDiagnostics.event("Attachment skipped: overlay disabled");
            return false;
        }
        if (Build.VERSION.SDK_INT >= 23
                && !android.provider.Settings.canDrawOverlays(this)) {
            DisplayDiagnostics.event("Attachment denied: overlay permission missing");
            return false;
        }

        effectiveOverlay = OverlayProfileStore.resolveForeground(this, OverlayProfileStore.currentPackage());
        fullOpacity = effectiveOverlay.getBoolean(OverlayInteractionPolicy.FULL_OPACITY, false);
        overlay = new LinearLayout(overlayContext());
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setGravity(Gravity.TOP | Gravity.START);
        overlay.setClipChildren(false);
        overlay.setClipToPadding(false);

        boolean showFps = effectiveOverlay.getBoolean("show_fps", true);
        boolean showTemperature =
                effectiveOverlay.getBoolean("show_temperature", true);
        boolean showGraph =
                effectiveOverlay.getBoolean("show_frame_time_graph", true);
        boolean showCpu = effectiveOverlay.getBoolean("show_cpu", true)
                && overlayMetricAvailable(HardwarePathProfile.CPU_USAGE);
        boolean showGpu = effectiveOverlay.getBoolean("show_gpu", true)
                && overlayMetricAvailable(HardwarePathProfile.GPU_LOAD);
        boolean showRam = effectiveOverlay.getBoolean("show_ram", true);

        buildOverlayLayout(
                showFps,
                showTemperature,
                showGraph,
                showCpu,
                showGpu,
                showRam);

        overlayParams = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= 26
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        OverlayWindowLayout.apply(overlayParams);

        activeInteractionConfig = effectiveOverlay;
        interactionPackage = effectiveOverlay.profilePackage;
        interactionPositionKey = positionKey();
        overlayLocked = OverlayInteractionPolicy.effectiveLock(fullOpacity,
                effectiveOverlay.getBoolean(PREF_OVERLAY_LOCKED, false));
        configureOverlayLock(overlayLocked);
        if (customOverlayView != null) {
            customOverlayView.setWindowOpacity(overlayParams.alpha);
            if (currentCustomLayout != null && !currentCustomLayout.hasBackgroundImage() && overlayBackground != null)
                overlayBackground.setColor(compensatedColor(overlayBackgroundColor));
        } else if (overlayBackground != null) {
            updateLegacyBackgroundOpacity(effectiveOverlay.getInt("overlay_opacity", 85));
        }
        positionDirty = true;
        overlayParams.x = dp(12);
        overlayParams.y = dp(140);

        x = overlayParams.x;
        y = overlayParams.y;

        overlayTouchListener = (view, event) -> {
            if (overlayLocked) return false;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragGesture.begin(event.getPointerId(0));
                    dragPackage = interactionPackage;
                    dragPositionKey = positionKey();
                    downRawX = event.getRawX();
                    downRawY = event.getRawY();
                    downX = x;
                    downY = y;
                    cacheDragDimensions();
                    return true;

                case MotionEvent.ACTION_POINTER_DOWN:
                    dragGesture.additionalPointer();
                    return true;

                case MotionEvent.ACTION_MOVE:
                    // API 26 raw coordinates are only available for pointer index zero.
                    if (!dragGesture.canMove(event.findPointerIndex(dragGesture.pointerId()))) return true;
                    int dx = (int) (event.getRawX() - downRawX);
                    int dy = (int) (event.getRawY() - downRawY);
                    if (dragGesture.move(Math.abs(dx) > dp(4) || Math.abs(dy) > dp(4))) {
                        x = downX + dx;
                        y = downY + dy;
                        clampOverlayPositionDuringDrag();
                        overlayParams.x = x;
                        overlayParams.y = y;
                        safeUpdateOverlayLayout();
                        syncInteractionWindow();
                    }
                    return true;

                case MotionEvent.ACTION_POINTER_UP:
                    if (dragGesture.pointerUp(event.getPointerId(event.getActionIndex()))
                            == OverlayDragGesture.SAVE) rememberDraggedPosition();
                    return true;

                case MotionEvent.ACTION_UP:
                    int action = dragGesture.finish();
                    if (action == OverlayDragGesture.TOGGLE) toggleRecording();
                    else if (action == OverlayDragGesture.SAVE) rememberDraggedPosition();
                    return true;

                case MotionEvent.ACTION_CANCEL:
                    dragGesture.cancel();
                    positionDirty = true;
                    return true;
            }
            return true;
        };
        overlay.setOnTouchListener(overlayTouchListener);

        try {
            overlayRoot = new ScaleFrame(overlayContext());
            overlayRoot.setClipChildren(false);
            overlayRoot.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) { }
                @Override public void onViewDetachedFromWindow(View view) {
                    // Intentional detach clears attached before removing the old root.
                    // Recheck after the callback to avoid reattaching a migrated window.
                    if (view != overlayRoot || !attached || serviceDestroyed || !overlayEnabled()) return;
                    handler.removeCallbacks(reattachOverlayRunnable);
                    handler.post(reattachOverlayRunnable);
                }
            });
            overlayRoot.addOnLayoutChangeListener((view, left, top, right, bottom,
                                                    oldLeft, oldTop, oldRight, oldBottom) -> {
                if (view != overlayRoot) return;
                if (right - left == oldRight - oldLeft && bottom - top == oldBottom - oldTop) return;
                if (right <= left || bottom <= top) return;
                positionDirty = true;
                handler.removeCallbacks(restoreAfterSizeChange);
                handler.post(restoreAfterSizeChange);
            });
            overlayRoot.addView(overlay, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            overlay.setPivotX(0f);
            overlay.setPivotY(0f);
            applyScale(effectiveOverlay.getInt("overlay_scale", 100));
            restoreInteractionPosition();

            if (effectiveOverlay.hidden) setProfileWindowHidden(true);
            windowManager.addView(overlayRoot, overlayParams);
            setAttached(true);
            DisplayDiagnostics.attached(overlayRoot, overlayDisplayId, overlayParams.type);
            syncInteractionWindow();
            final View attachedOverlay = overlay;
            overlay.post(() -> {
                if (!attached || overlay != attachedOverlay) return;

                baseOverlayWidth = overlay.getWidth();
                baseOverlayHeight = overlay.getHeight();
                syncInteractionWindow();
            });
            cancelFallback();
            requestImmediateOverlayRefresh();
            return true;
        } catch (Exception e) {
            DisplayDiagnostics.error("Add overlay on display " + overlayDisplayId, e);
            android.util.Log.w("OnyxDisplay", "Overlay attachment failed on display=" + overlayDisplayId, e);
            return false;
        }
    }

    private void toggleRecording() {
        // A recording started from the overlay is always overlay-owned, whether
        // or not ONYX is open. The service must be sampling to record it.
        // Handles all three cases: start, stop an overlay session, and forward
        // a stop for an app-owned (Start Session) session to MainActivity.
        toggleBackgroundRecording();
    }

    private String[] readOverlayValues() {
        String[] values = OverlayMetricsStore.renderSnapshot();

        FpsDetector.Result live = backgroundSamplingEnabled && monitoringEngine != null
                && OverlayMetricsStore.isCurrentGeneration(tickGeneration)
                ? monitoringEngine.getLatestFps() : null;
        return readingCache.resolve(values, live);
    }

    private class FrameTimeGraphView extends View {

        private final Paint graphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path linePath = new Path();
        private final Path fillPath = new Path();
        private final GraphPathCache graphCache = new GraphPathCache(60);
        private float graphMinY;
        private final float[] px = new float[60];
        private final float[] py = new float[60];
        private float cachedMinY = Float.NaN;
        private float cachedGlowEnd = Float.NaN;
        private int cachedAccent = 0;
        private int cachedStyle = -1;
        private LinearGradient cachedGradient;
        private final android.graphics.Matrix gradientMatrix = new android.graphics.Matrix();

        FrameTimeGraphView(android.content.Context context) {
            super(context);

            graphPaint.setStyle(Paint.Style.STROKE);
            graphPaint.setStrokeWidth(dpScaled(1.6f));
            graphPaint.setStrokeCap(Paint.Cap.ROUND);
            graphPaint.setStrokeJoin(Paint.Join.ROUND);

            fillPaint.setStyle(Paint.Style.FILL);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);

            float width = getWidth();
            float height = getHeight();
            int n = Math.min(frameHistory.size(), px.length);

            if (width <= 0 || height <= 0 || n < 2) return;

            float maxFrameTime = currentStyle == STYLE_STRIP ? 20f : 50f;
            if (graphCache.changed(frameHistory, null, n, 0, 0, width, height, maxFrameTime)) {
                float minY = height;

                for (int i = 0; i < n; i++) {
                    px[i] = (i / 59f) * width;
                    float value = frameHistory.valueAt(i);
                    if (!GraphSegments.valid(value)) {
                        py[i] = Float.NaN;
                        continue;
                    }
                    py[i] = height - (Math.min(value, maxFrameTime) / maxFrameTime) * height;
                    minY = Math.min(minY, py[i]);
                }
                GraphSegments.build(linePath, fillPath, px, py, n, height, GraphSegments.CUBIC);
                graphMinY = minY;
            }
            float minY = graphMinY;
            if (minY >= height) return;

            float glowH = currentStyle == STYLE_STRIP
                    ? dpScaled(16)
                    : (height - minY);
            float glowEnd = Math.min(height, minY + glowH);

            if (cachedGradient == null || overlayAccentColor != cachedAccent
                    || currentStyle != cachedStyle) {
                int r = Color.red(overlayAccentColor);
                int g = Color.green(overlayAccentColor);
                int b = Color.blue(overlayAccentColor);
                cachedGradient = new LinearGradient(
                        0, 0, 0, 1,
                        Color.argb(
                                currentStyle == STYLE_STRIP ? 175 : 90,
                                r, g, b),
                        Color.argb(0, r, g, b),
                        Shader.TileMode.CLAMP);
                fillPaint.setShader(cachedGradient);
                cachedAccent = overlayAccentColor;
                cachedStyle = currentStyle;
                cachedMinY = Float.NaN;
                cachedGlowEnd = Float.NaN;
            }
            if (minY != cachedMinY || glowEnd != cachedGlowEnd) {
                gradientMatrix.setScale(1f, Math.max(0.001f, glowEnd - minY));
                gradientMatrix.postTranslate(0f, minY);
                cachedGradient.setLocalMatrix(gradientMatrix);
                cachedMinY = minY;
                cachedGlowEnd = glowEnd;
            }

            graphPaint.setColor(overlayAccentColor);

            canvas.drawPath(fillPath, fillPaint);
            canvas.drawPath(linePath, graphPaint);
        }
    }

    // Window root that reports a scaled size while its child keeps its natural size
    private static class ScaleFrame extends FrameLayout {
        private float contentScale = 1f;

        ScaleFrame(android.content.Context context) {
            super(context);
        }

        void setContentScale(float scale) {
            if (contentScale == scale) return;
            contentScale = scale;
            requestLayout();
        }

        @Override
        protected void onMeasure(int widthSpec, int heightSpec) {
            int unspecified = View.MeasureSpec.makeMeasureSpec(
                    0, View.MeasureSpec.UNSPECIFIED);
            measureChildren(unspecified, unspecified);

            View child = getChildAt(0);
            int w = child != null ? child.getMeasuredWidth() : 0;
            int h = child != null ? child.getMeasuredHeight() : 0;

            setMeasuredDimension(
                    Math.round(w * contentScale),
                    Math.round(h * contentScale));
        }
    }

    private void safeUpdateOverlayLayout() {
        if (!attached || windowManager == null || overlayRoot == null || overlayParams == null) return;
        if (!overlayRoot.isAttachedToWindow()) return;
        try {
            windowManager.updateViewLayout(overlayRoot, overlayParams);
        } catch (IllegalArgumentException | IllegalStateException ignored) {
        }
    }

    private void cacheDragDimensions() {
        dragScaledW = 0;
        dragScaledH = 0;
        if (overlay == null) return;
        int naturalW = overlay.getWidth();
        int naturalH = overlay.getHeight();
        if (naturalW <= 0 || naturalH <= 0) {
            overlay.measure(
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            naturalW = overlay.getMeasuredWidth();
            naturalH = overlay.getMeasuredHeight();
        }
        if (naturalW > 0 && naturalH > 0) {
            float scale = overlay.getScaleX();
            dragScaledW = Math.round(naturalW * scale);
            dragScaledH = Math.round(naturalH * scale);
        }
    }

    private void clampOverlayPositionDuringDrag() {
        if (dragScaledW > 0 && dragScaledH > 0) {
            x = OverlayPosition.clamp(x, displayWidth, dragScaledW);
            y = OverlayPosition.clamp(y, displayHeight, dragScaledH);
            return;
        }
        clampOverlayPosition();
    }

    private void clampOverlayPosition() {
        if (overlay == null) return;
        overlay.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int naturalW = overlay.getMeasuredWidth();
        int naturalH = overlay.getMeasuredHeight();
        if (naturalW <= 0 || naturalH <= 0) return;

        float scale = overlay.getScaleX();
        int screenW = displayWidth;
        int screenH = displayHeight;
        int scaledW = Math.round(naturalW * scale);
        int scaledH = Math.round(naturalH * scale);
        x = OverlayPosition.clamp(x, screenW, scaledW);
        y = OverlayPosition.clamp(y, screenH, scaledH);
    }

    private void applyScale(int percent) {
        positionDirty = true;
        currentScale = percent;
        scaleScreenWidth = displayWidth;
        scaleScreenHeight = displayHeight;
        float s = percent / 100f;

        // Fit the complete overlay to the display on either axis.
        overlay.measure(
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int naturalW = overlay.getMeasuredWidth();
        int naturalH = overlay.getMeasuredHeight();
        int screenW = displayWidth;
        if (naturalW > 0) {
            int availableW = CustomOverlayLayout.isCustom(currentStyle) ? screenW : screenW - dp(8);
            float maxScale = Math.max(0.01f, availableW / (float) naturalW);
            s = Math.min(s, maxScale);
        }
        if (naturalH > 0) {
            s = Math.min(s, displayHeight / (float) naturalH);
        }

        overlay.setScaleX(s);
        overlay.setScaleY(s);
        overlayRoot.setContentScale(s);
        configureOverlayLock(overlayLocked);
        if (customOverlayView != null) {
            customOverlayView.setWindowOpacity(renderWindowAlpha());
            if (overlayBackground != null && !currentCustomLayout.hasBackgroundImage())
                overlayBackground.setColor(compensatedColor(overlayBackgroundColor));
        } else if (overlayBackground != null) {
            updateLegacyBackgroundOpacity(effectiveOverlay.getInt("overlay_opacity", 85));
        }

        // Keep the complete scaled overlay inside the display bounds.
        if (naturalW > 0 && naturalH > 0) {
            int screenH = displayHeight;
            int scaledW = Math.round(naturalW * s);
            int scaledH = Math.round(naturalH * s);
            x = OverlayPosition.clamp(x, screenW, scaledW);
            y = OverlayPosition.clamp(y, screenH, scaledH);
            overlayParams.x = x;
            overlayParams.y = y;
        }

        if (attached) {
            safeUpdateOverlayLayout();
            syncInteractionWindow();
        }
    }

    private int dp(int value) {
        return (int) (value * overlayContext().getResources().getDisplayMetrics().density + 0.5f);
    }

    private int dpScaled(float value) {
        return (int) (value * overlayContentScale
                * overlayContext().getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : null;
        boolean initialAttachment = overlayRoot == null;
        if (intent != null && intent.hasExtra(OverlayDisplayTarget.EXTRA_DISPLAY_ID)
                && (initialAttachment || ACTION_DISPLAY_TARGET.equals(action))) {
            activityDisplayHint = intent.getIntExtra(OverlayDisplayTarget.EXTRA_DISPLAY_ID,
                    android.view.Display.DEFAULT_DISPLAY);
        }
        if (ACTION_WATCH.equals(action) || PAUSE_WATCH.equals(action)) {
            if (PAUSE_WATCH.equals(action)) OverlayProfileStore.pauseAutomation(this);
            armed = OverlayProfileStore.watchEnabled(this);
            if (!armed) {
                if (automation.disarm() == OverlayAutomation.Action.HIDE) hideOverlay();
                else if (overlayPrefs.getBoolean("auto_started", false))
                    overlayPrefs.edit().remove("auto_started").remove("auto_persist").apply();
            }
            syncManualHide();
            syncWatch();
            if (armed && attached) scheduleAutoEvaluation();
            if (initialAttachment && overlayEnabled() && !attached) {
                migrateOverlay(resolveDisplayTarget());
                if (attached) startBackgroundSampling();
            }
            refreshNotification();
            if (!armed) parkHiddenIfIdle();
            return armed || overlayEnabled() || overlayRecordingActive() ? START_STICKY : START_NOT_STICKY;
        }
        if (ACTION_HIDE_OVERLAY.equals(action)) {
            automation.manualHide(OverlayProfileStore.lastConfirmedPackage());
            if (armed) syncManualHide();
            hideOverlay();
            return armed || overlayRecordingActive() ? START_STICKY : START_NOT_STICKY;
        }
        if (ACTION_SHOW_OVERLAY.equals(action)) {
            automation.manualShow();
            syncManualHide();
            overlayPrefs.edit().remove("auto_started").remove("auto_persist").apply();
            stopWatch();
            if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(this)) {
                overlayPrefs.edit().putBoolean("overlay_enabled", false).apply();
                Toast.makeText(this, "Grant overlay permission in ONYX first", Toast.LENGTH_SHORT).show();
                refreshNotification();
                sendOverlayStateChanged();
                parkHiddenIfIdle();
                return START_NOT_STICKY;
            }
            // Only an explicit Show can start a benchmark. Restores, display changes
            // and engine handoffs never start or restart a recording.
            boolean autoStart = !attached && BenchmarkTimer.onShow(overlayPrefs);
            overlayPrefs.edit().putBoolean("overlay_enabled", true).apply();
            migrateOverlay(resolveDisplayTarget());
            if (attached) {
                if (autoStart) setBackgroundRecording(true);
                startBackgroundSampling();
                refreshNotification();
                sendOverlayStateChanged();
            }
            return attached || armed || overlayRecordingActive() ? START_STICKY : START_NOT_STICKY;
        }
        if (!overlayEnabled() && !overlayRecordingActive() && intent == null) {
            parkHiddenIfIdle();
            return armed ? START_STICKY : START_NOT_STICKY;
        }
        if (overlayEnabled() && (initialAttachment || ACTION_DISPLAY_TARGET.equals(action))) {
            migrateOverlay(resolveDisplayTarget());
            if (!attached) return armed || overlayRecordingActive() ? START_STICKY : START_NOT_STICKY;
            sendOverlayStateChanged();
        }
        if (ACTION_DISPLAY_TARGET.equals(action)) {
            if (canWatch()) checkWatch();
            return START_STICKY;
        }
        if (ACTION_ENGINE_HANDOFF.equals(action)
                || (intent == null && overlayPrefs.getBoolean(
                "overlay_enabled", false))) {
            if (canWatch()) syncWatch();
            else startBackgroundSampling();
            // A fullscreen game may take the foreground while the existing
            // application-overlay window is still below its surface, so the
            // Activity asks for the window to be re-added once it has really
            // left the screen. Re-adding makes the overlay blink, so a plain
            // sampling handoff (dialogs, shade, permission prompts) never
            // does it, and requests are rate-limited.
            boolean wantsReattach = intent == null
                    || intent.getBooleanExtra(EXTRA_REATTACH, false);
            long nowMs = android.os.SystemClock.elapsedRealtime();
            if (wantsReattach && nowMs - lastReattachRequestMs > 3000) {
                lastReattachRequestMs = nowMs;
                reattachAttempts = 0;
                handler.removeCallbacks(reattachOverlayRunnable);
                handler.postDelayed(reattachOverlayRunnable, 350);
            }
        } else if (ACTION_ENGINE_STOP.equals(action)) {
            stopWatch();
            if (sessionPrefs.getBoolean("recording", false)
                    && SESSION_OWNER_OVERLAY.equals(sessionPrefs.getString("owner", SESSION_OWNER_NONE))) {
                return START_STICKY;
            }
            stopBackgroundSampling();
            if (!attached && !overlayEnabled()) parkHiddenIfIdle();
        } else if (ACTION_LOCK_OVERLAY.equals(action) || ACTION_UNLOCK_OVERLAY.equals(action)
                || ACTION_NOTIFICATION_START.equals(action) || ACTION_NOTIFICATION_STOP.equals(action)) {
            // A hidden overlay may still own a recording. Allow explicit STOP,
            // but never let a stale Start/Lock action re-enable the overlay.
            if (!overlayEnabled() || !attached) {
                if (ACTION_NOTIFICATION_STOP.equals(action) && sessionPrefs.getBoolean("recording", false)) {
                    if (SESSION_OWNER_APP.equals(sessionPrefs.getString("owner", SESSION_OWNER_NONE)))
                        forwardAppRecordingStop();
                    else setBackgroundRecording(false);
                }
                parkHiddenIfIdle();
                return armed || overlayRecordingActive() ? START_STICKY : START_NOT_STICKY;
            }
            if (ACTION_LOCK_OVERLAY.equals(action) || ACTION_UNLOCK_OVERLAY.equals(action)) {
                // A sample can publish a new foreground between overlay refreshes.
                // Resolve the latest already-detected app before targeting the action.
                OverlayProfileStore.Config latest = OverlayProfileStore.resolveForeground(
                        this, OverlayProfileStore.currentPackage());
                if (!latest.profilePackage.equals(interactionPackage)) {
                    refreshOverlay(readOverlayValues(), false);
                }
                // Ignore stale lock actions without changing saved profile preferences.
                if (latest.getBoolean(OverlayInteractionPolicy.FULL_OPACITY, false)) {
                    applyOverlayLock(latest.getBoolean(PREF_OVERLAY_LOCKED, false), latest);
                    refreshNotification();
                    return START_STICKY;
                }
                boolean wanted = ACTION_LOCK_OVERLAY.equals(action);
                if (applyOverlayLock(wanted, latest)) {
                    OverlayProfileStore.saveInteraction(this, interactionPackage, PREF_OVERLAY_LOCKED, wanted);
                } else {
                    Toast.makeText(this, "Could not change overlay lock", Toast.LENGTH_SHORT).show();
                }
            } else if (ACTION_NOTIFICATION_START.equals(action)) {
                setBackgroundRecording(true);
            } else if (sessionPrefs.getBoolean("recording", false)) {
                if (SESSION_OWNER_APP.equals(sessionPrefs.getString("owner", SESSION_OWNER_NONE))) {
                    forwardAppRecordingStop();
                } else {
                    setBackgroundRecording(false);
                }
            }
            refreshNotification();
        } else if (ACTION_TOGGLE.equals(action)) {
            toggleBackgroundRecording();
        } else if (ACTION_START_RECORDING.equals(action)) {
            setBackgroundRecording(true);
        } else if (ACTION_STOP_RECORDING.equals(action)) {
            setBackgroundRecording(false);
            parkHiddenIfIdle();
        }
        return START_STICKY;
    }

    /** A notification STOP is explicit, never an app-side toggle that could start a new session. */
    private void forwardAppRecordingStop() {
        Intent intent = new Intent(ACTION_STOP_APP_RECORDING).setPackage(getPackageName());
        sendOrderedBroadcast(intent, null, new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent ignored) {
                if (getResultCode() == android.app.Activity.RESULT_OK || serviceDestroyed) return;
                if (sessionPrefs.getBoolean("recording", false)
                        && SESSION_OWNER_APP.equals(sessionPrefs.getString("owner", SESSION_OWNER_NONE))) {
                    // No living activity owns this state. Do not start a new recording.
                    sessionPrefs.edit().putBoolean("recording", false)
                            .putString("owner", SESSION_OWNER_NONE).apply();
                    sendRecordingStateChanged();
                }
            }
        }, handler, android.app.Activity.RESULT_CANCELED, null, null);
    }

    private void toggleBackgroundRecording() {
        boolean currentlyRecording =
                sessionPrefs.getBoolean("recording", false);
        String owner = sessionPrefs.getString(
                "owner", SESSION_OWNER_NONE);

        // An app-owned session must be controlled by MainActivity.
        if (currentlyRecording && SESSION_OWNER_APP.equals(owner)) {
            forwardToAppOrRecover();
            return;
        }

        setBackgroundRecording(!currentlyRecording);
    }

    private void setBackgroundRecording(boolean start) {
        boolean currentlyRecording =
                sessionPrefs.getBoolean("recording", false);
        String owner = sessionPrefs.getString(
                "owner", SESSION_OWNER_NONE);

        if (start && currentlyRecording) return;
        if (!start && (!currentlyRecording
                || !SESSION_OWNER_OVERLAY.equals(owner))) return;

        benchmark.cancel();
        final int minutes = start ? BenchmarkTimer.selected(overlayPrefs) : 0;
        final int requestGeneration = ++recordingRequestGeneration;
        // Mark the request before publishing persisted state. Activity startup
        // can now distinguish an initializing recorder from a dead process.
        if (start) pendingRecordingStart = RECORDING_START.begin();
        else completeRecordingStart(pendingRecordingStart);
        final Object startToken = pendingRecordingStart;
        // Publish the shared state immediately. Recorder work is serialized
        // behind any sample already running on samplingExecutor.
        sessionPrefs.edit()
                .putBoolean("recording", start)
                .putString("owner", start
                        ? SESSION_OWNER_OVERLAY : SESSION_OWNER_NONE)
                .apply();

        if (start) {
            // The overlay session takes ownership even if the Monitor tab is visible.
            OverlayMetricsStore.setAppSamplingNeeded(false);
            startBackgroundSampling();
        }

        try {
            samplingExecutor.execute(() -> {
                // A queued STOP must still finish its file during teardown.
                if (start && serviceDestroyed) return;
                if (start) {
                    // Match the dashboard path: CPU load must only be computed
                    // from samples taken inside the session, so discard any
                    // baseline carried over from before record was pressed.
                    boolean started = false;
                    try {
                        monitoringEngine.resetCpuBaseline();
                        started = sessionRecorder != null && sessionRecorder.start()
                                && sessionRecorder.isRecording();
                    } catch (RuntimeException error) {
                        android.util.Log.e("FloatingFpsService", "Recording initialization failed", error);
                    }
                    if (!started) {
                        handler.post(() -> {
                            completeRecordingStart(startToken);
                            // An old failed start must not clear a newer recording.
                            if (serviceDestroyed || requestGeneration != recordingRequestGeneration
                                    || !SESSION_OWNER_OVERLAY.equals(sessionPrefs.getString(
                                    "owner", SESSION_OWNER_NONE))) return;
                            sessionPrefs.edit().putBoolean("recording", false)
                                    .putString("owner", SESSION_OWNER_NONE).apply();
                            sendRecordingStateChanged();
                            Toast.makeText(
                                    getApplicationContext(),
                                    "Could not start recording. Previous temporary data was preserved.",
                                    Toast.LENGTH_LONG).show();
                            if (attached) {
                                cancelFallback();
                                requestImmediateOverlayRefresh();
                            }
                        });
                    } else {
                        activeRecordingRequestGeneration = requestGeneration;
                        // The recorder now owns its file. Complete the pending
                        // request on the main thread, even if frame capture fails.
                        try {
                            if (SessionDataPreferences.framePacingEnabled(this)) {
                                monitoringEngine.beginFrameCapture();
                            }
                        } finally {
                            handler.post(() -> {
                                completeRecordingStart(startToken);
                                if (serviceDestroyed || requestGeneration != recordingRequestGeneration
                                        || !overlayRecordingActive()) return;
                                if (minutes > 0) {
                                    benchmark.start(sessionRecorder.activeStartElapsedMs(), minutes, () -> {
                                        if (!serviceDestroyed && requestGeneration == recordingRequestGeneration
                                                && overlayRecordingActive()) setBackgroundRecording(false);
                                    });
                                    refreshNotification();
                                }
                                if (hasSessionDurationElement() && attached && screenInteractive) {
                                    updateSessionDurationElement();
                                    scheduleOverlayRefresh();
                                }
                            });
                        }
                    }
                } else {
                    finishOverlayRecording();
                }

                if (start) sendRecordingStateChanged();
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            if (start) {
                completeRecordingStart(startToken);
                if (requestGeneration == recordingRequestGeneration
                        && SESSION_OWNER_OVERLAY.equals(sessionPrefs.getString(
                        "owner", SESSION_OWNER_NONE))) {
                    sessionPrefs.edit().putBoolean("recording", false)
                            .putString("owner", SESSION_OWNER_NONE).apply();
                }
            }
        }

        // Update UI/ownership promptly; file completion is a separate event.
        sendRecordingStateChanged();
        cancelFallback();
        if (attached) requestImmediateOverlayRefresh();
    }

    private void finishOverlayRecording() {
        try {
            if (monitoringEngine != null) monitoringEngine.endFrameCapture();
            if (sessionRecorder != null && sessionRecorder.ownsRows()) {
                boolean saved = sessionRecorder.finish();
                if (!saved && (sessionRecorder.hadWriteFailure() || sessionRecorder.hasUnfinishedRows())) {
                    new android.os.Handler(android.os.Looper.getMainLooper()).post(() ->
                            Toast.makeText(getApplicationContext(),
                                    "Could not save session. Any available temporary data was retained.",
                                    Toast.LENGTH_LONG).show());
                }
            }
        } finally {
            sendRecordingStateChanged(true);
        }
    }

    private void sendRecordingStateChanged() {
        sendRecordingStateChanged(false);
    }

    private void sendRecordingStateChanged(boolean finalized) {
        Intent intent = new Intent(ACTION_RECORDING_STATE_CHANGED);
        intent.setPackage(getPackageName());
        intent.putExtra(EXTRA_RECORDING_FINALIZED, finalized);
        sendBroadcast(intent);
    }

    private void startBackgroundSampling() {
        if (overlayEnabled() || overlayRecordingActive()) stopWatch();
        if (!attached && !overlayEnabled() && !overlayRecordingActive()) return;
        if (OverlayMetricsStore.isAppSamplingNeeded()) return;
        if (backgroundSamplingEnabled && OverlayMetricsStore.isCurrentGeneration(tickGeneration)) return;
        int generation = OverlayMetricsStore.claimServiceSampling();
        if (generation == 0) return;
        backgroundSamplingEnabled = true;
        tickGeneration = generation;
        overlayPrefs.edit().putBoolean("overlay_engine_active", true).apply();
        monitoringEngine.setScreenSuspended(!screenAllowsSampling());
        scheduleBackgroundTick(0);
    }

    private void stopBackgroundSampling() {
        backgroundSamplingEnabled = false;
        OverlayMetricsStore.releaseServiceSampling(tickGeneration);
        tickGeneration = 0;
        overlayPrefs.edit().putBoolean("overlay_engine_active", false).apply();
        handler.removeCallbacks(backgroundSampleTick);
        monitoringEngine.stopOwnedSampling();
        try {
            samplingExecutor.execute(() -> {
                if (!backgroundSamplingEnabled) {
                    monitoringEngine.resetBaselines();
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
        }
    }

    private void notifyShizukuDisconnected() {
        if (serviceDestroyed) return;
        handler.post(() -> {
            if (serviceDestroyed || shizukuDisconnectToastShown) return;
            shizukuDisconnectToastShown = true;
            Toast.makeText(
                    getApplicationContext(),
                    "Shizuku connection lost. Overlay remains active with limited metrics.",
                    Toast.LENGTH_LONG).show();
        });
    }

    private void ensureBackgroundShizukuBinding() {
        if (monitoringEngine == null) return;

        boolean shizukuAvailable = Shizuku.pingBinder()
                && Shizuku.checkSelfPermission()
                == PackageManager.PERMISSION_GRANTED;
        if (!shizukuAvailable) {
            if (backgroundShizukuBound || backgroundShizukuBindRequested) {
                monitoringEngine.setShizukuService(null);
                backgroundShizukuBindRequested = false;
                backgroundShizukuBound = false;
                notifyShizukuDisconnected();
            }
            return;
        }

        // If the engine detected a dead binder, reset our bound state so we rebind immediately.
        if (backgroundShizukuBound && !monitoringEngine.hasLiveShizukuService()) {
            backgroundShizukuBound = false;
            backgroundShizukuBindRequested = false;
        }

        // Unstick bind requests that never received onServiceConnected after 4 seconds.
        long now = android.os.SystemClock.elapsedRealtime();
        if (backgroundShizukuBindRequested && now - backgroundShizukuBindAtMs >= 4000) {
            backgroundShizukuBindRequested = false;
        }

        if (backgroundShizukuBindRequested || backgroundShizukuBound) return;

        boolean acquiredHere = false;
        try {
            if (backgroundShizukuArgs == null) {
                backgroundShizukuArgs = ShizukuController.createUserServiceArgs(getPackageName());
            }
            if (!holdsShizukuClient) {
                holdsShizukuClient = true;
                acquiredHere = true;
                ShizukuController.acquireUserServiceClient();
            }
            backgroundShizukuBindRequested = true;
            backgroundShizukuBindAtMs = now;
            Shizuku.bindUserService(
                    backgroundShizukuArgs, backgroundShizukuConnection);
        } catch (Exception ignored) {
            backgroundShizukuBindRequested = false;
            if (acquiredHere) {
                holdsShizukuClient = false;
                ShizukuController.releaseUserServiceClient();
            }
        }
    }

    @Override
    public void onDestroy() {
        benchmark.cancel();
        // Stop recording immediately, then queue finalization behind any
        // in-flight sample. The recorder's synchronized finish() waits for
        // append() to complete without blocking the service's main thread.
        boolean finalizeSession = sessionPrefs != null && SESSION_OWNER_OVERLAY.equals(
                sessionPrefs.getString("owner", SESSION_OWNER_NONE));
        if (finalizeSession) {
            sessionPrefs.edit()
                    .putBoolean("recording", false)
                    .putString("owner", SESSION_OWNER_NONE)
                    .apply();
            // The UI is no longer recording, even if file finalization takes time.
            sendRecordingStateChanged();
            try {
                samplingExecutor.execute(this::finishOverlayRecording);
            } catch (java.util.concurrent.RejectedExecutionException ignored) {
                // Recovery can preserve unfinished rows on the next app launch.
                sendRecordingStateChanged(true);
            }
        }

        recordingRequestGeneration++;
        completeRecordingStart(pendingRecordingStart);
        serviceDestroyed = true;
        stopWatch();
        updateRecordingObserver();
        taskSignals.close();
        internetLatency.close();
        serviceAlive = false;
        OverlayMetricsStore.setDisplayScope(-1);
        if (overlayDisplayManager != null) {
            overlayDisplayManager.unregisterDisplayListener(geometryListener);
            overlayDisplayManager = null;
        }
        if (screenReceiverRegistered) {
            unregisterReceiver(screenReceiver);
            screenReceiverRegistered = false;
        }
        setAttached(false);
        OverlayProfileStore.removeForegroundListener(foregroundRefreshListener);
        foregroundRefresh.close();
        confidenceRefresh.close();
        OverlayProfileStore.removeForegroundConfidenceListener(foregroundConfidenceListener);
        sampleRefresh.close();
        OverlayMetricsStore.removeOverlaySampleListener(overlaySampleListener);
        if (monitoringEngine != null) monitoringEngine.setLiveFpsListener(null);
        internetLatency.setValueListener(null);
        OverlayTileService.requestSync(this);
        backgroundSamplingEnabled = false;
        OverlayMetricsStore.releaseServiceSampling(tickGeneration);
        tickGeneration = 0;
        handler.removeCallbacksAndMessages(null);
        // Drain queued recorder finalization and any in-flight sample safely.
        samplingExecutor.shutdown();
        if (monitoringEngine != null) {
            final MonitoringEngine engine = monitoringEngine;
            ThermalStatusReader.release(engine);
            engine.releaseWirelessAdb();
            engine.stopFpsLoop();
            Thread cleanup = new Thread(engine::closeRootShell,
                    "OnyxRootShellCleanup");
            cleanup.setDaemon(true);
            cleanup.start();
        }
        Shizuku.removeBinderDeadListener(backgroundBinderDeadListener);
        if (holdsShizukuClient && backgroundShizukuArgs != null) {
            holdsShizukuClient = false;
            boolean removeService = ShizukuController.releaseUserServiceClient();
            try {
                Shizuku.unbindUserService(
                        backgroundShizukuArgs, backgroundShizukuConnection, removeService);
            } catch (Exception ignored) {
            }
        }

        getSharedPreferences("app_settings", MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(notificationAccentListener);
        OverlayProfileStore.prefs(this).unregisterOnSharedPreferenceChangeListener(prefListener);
        if (overlayPrefs != null) {
            overlayPrefs.unregisterOnSharedPreferenceChangeListener(prefListener);
        }
        if (sessionPrefs != null) {
            sessionPrefs.unregisterOnSharedPreferenceChangeListener(prefListener);
        }

        removeInteractionWindow();
        if (overlayRoot != null && windowManager != null) {
            try {
                windowManager.removeView(overlayRoot);
            } catch (Exception ignored) {
            }
            overlayRoot = null;
        }
        overlay = null;

        super.onDestroy();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        if (overlayEnabled()) {
            // Removing a desktop task may precede the display removal callback.
            // Don't stop the recorder merely because its old window detached.
            if (overlayRoot == null || !overlayRoot.isAttachedToWindow()) {
                android.view.Display current = overlayDisplayManager == null ? null
                        : overlayDisplayManager.getDisplay(overlayDisplayId);
                if (current == null || !current.isValid()) {
                    migrateOverlay(android.view.Display.DEFAULT_DISPLAY);
                } else {
                    handler.removeCallbacks(reattachOverlayRunnable);
                    handler.post(reattachOverlayRunnable);
                }
            }
            if (overlayEnabled()) startBackgroundSampling();
        } else if (overlayRecordingActive()) {
            startBackgroundSampling();
        } else {
            parkHiddenIfIdle();
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
