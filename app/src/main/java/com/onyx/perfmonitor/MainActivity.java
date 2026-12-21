/*
 * Copyright (C) 2026 Klod9s
 *
 * This file is part of ONYX Performance Monitor.
 *
 * ONYX Performance Monitor is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * ONYX Performance Monitor is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with ONYX Performance Monitor. If not, see <https://www.gnu.org/licenses/>.
 */

package com.onyx.perfmonitor;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    public MainActivity() {
    }
    volatile IOnyxUserService shizukuService;
    SettingsContentBuilder settingsContentBuilder;
    SettingsToggle overlayCpuBox;
    SettingsToggle overlayCpuFreqBox;
    SettingsToggle overlayGpuBox;
    SettingsToggle overlayGpuFreqBox;
    boolean shizukuBindRequested = false;

    private static final String PREFS = "overlay_settings";

    Button overlayButton;
    final ArrayList<Runnable> aboutRefreshers = new ArrayList<>();
    AboutUpdateCard aboutUpdateCard;

    static final String URL_COFFEE = "https://buymeacoffee.com/klod9s";
    static final String URL_GITHUB = "https://github.com/Klod9s/ONYX";
    static final String URL_XDA = "https://xdaforums.com/t/app-root-shizuku-onyx-real-time-fps-frame-pacing-power-monitor.4810169/";


    View statusDot;
    private View headerLine;
    private View navDivider;
    android.graphics.drawable.GradientDrawable statusDotBg;
    TextView status, fps, power, current, voltage, battery;
    OnyxLogoView brand;
    private MaterialOnyxLogoView materialBrand;

    // BOTTOM NAVIGATION
    android.widget.FrameLayout pageContainer;
    private ScrollView monitorPage, settingsPage, aboutPage;
    private View sessionsPage;
    RecyclerView sessionsList;
    SessionsAdapter sessionsAdapter;
    TextView sessionsEmpty;
    TextView sessionsCount;
    final SessionGroups sessionGroups = new SessionGroups(this);
    String pinnedFile = null;          // not saved anywhere, on purpose
    LinearLayout pinBanner;
    TextView pinBannerText, pinBannerCancel;
    android.graphics.drawable.GradientDrawable pinBannerBg;
    LinearLayout recoveryBanner;
    View sessionsNavBadge;
    TextView recoveryBannerText, recoveryBannerRecover, recoveryBannerDelete;
    final ArrayList<String> recoveryFiles = new ArrayList<>();
    private LinearLayout bottomNavigation;
    int selectedTab = 0;
    private boolean materialUi, minimalUi, minimalLightUi;
    boolean isMinimalLightUi() { return minimalLightUi; }
    private String activeUiStyle;
    boolean isMinimalUi() { return minimalUi; }
    String activeUiStyle() { return activeUiStyle; }

    boolean isMaterialUi() { return materialUi; }

    int pageColor() { return minimalUi ? AppUiStyle.minimalBg(this) : materialUi ? AppUiStyle.BACKGROUND : Color.rgb(13, 18, 26); }

    android.graphics.drawable.Drawable sessionButtonBackground(boolean recording) {
        if (minimalUi) return AppUiStyle.minimalAction(this, recording ? 0xfff16b75 : getAppAccentColor(), true, dp(6), dp(1));
        if (materialUi) {
            return AppUiStyle.monitorAction(recording ? 0xfff16b75
                    : getAppAccentColor(), true, dp(28), dp(1));
        }
        return recording ? GlassStyle.recordingButton(dp(14), dp(1))
                : GlassStyle.primaryButton(getAppAccentColor(), dp(14), dp(1));
    }
    TextView[] navLabels = new TextView[4];
    final ArrayList<TextView> appAccentTextViews =
            new ArrayList<>();

    final ArrayList<android.widget.RadioButton> appAccentRadioButtons =
            new ArrayList<>();

    final ArrayList<SettingsToggle> appAccentToggles =
            new ArrayList<>();

    final ArrayList<Button> appAccentButtons =
            new ArrayList<>();

    final ArrayList<android.widget.SeekBar> appAccentSeekBars =
            new ArrayList<>();
    final ArrayList<Runnable> appAccentRefreshers = new ArrayList<>();
    private final NavigationItemBuilder navigationItemBuilder =
            new NavigationItemBuilder(this);
    private final AppAccentManager appAccentManager =
            new AppAccentManager(this);
    private final CardStyleManager cardStyleManager =
            new CardStyleManager(this);
    private WirelessAdbSetupController wirelessAdbSetup;

    boolean wirelessAdbAccessSelected() {
        if (android.os.Build.VERSION.SDK_INT < 30) return false;
        android.content.SharedPreferences prefs =
                getSharedPreferences(WirelessAdbBackend.PREFS, MODE_PRIVATE);
        return prefs.getBoolean("access_picker_wadb",
                prefs.getBoolean(WirelessAdbBackend.ENABLED, false));
    }

    void selectAccessMethod(boolean wireless) {
        if (android.os.Build.VERSION.SDK_INT < 30) return;
        android.content.SharedPreferences prefs =
                getSharedPreferences(WirelessAdbBackend.PREFS, MODE_PRIVATE);
        // Selecting another telemetry source suspends sampling, not the
        // already-authorized helper. Only Stop disables its lifetime.
        prefs.edit().putBoolean("access_picker_wadb", wireless).apply();
        if (wireless && WirelessAdbBackend.requested(this)) WirelessAdbBackend.warm(this);
        wakeSampler();
    }
    void showWirelessAdbSetup() {
        if (android.os.Build.VERSION.SDK_INT < 30) return;
        if (wirelessAdbSetup == null) wirelessAdbSetup = new WirelessAdbSetupController(this);
        wirelessAdbSetup.show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (android.os.Build.VERSION.SDK_INT >= 30 && wirelessAdbSetup != null)
            wirelessAdbSetup.onPermissionResult(requestCode, grantResults);
    }

    final DialogStyleManager dialogStyleManager =
            new DialogStyleManager(this);
    private final OverlayStylePickerBuilder overlayStylePickerBuilder =
            new OverlayStylePickerBuilder(this);


    android.widget.ImageView[] navIcons =
            new android.widget.ImageView[4];

    View[] navIndicators = new View[4];

    OverlayMetricsStore overlayMetricsStore;
    MonitoringEngine monitoringEngine;

    private ShizukuController shizukuController;


    private final StatusPillManager statusPillManager = new StatusPillManager(this);

    void setStatus(String text, boolean error) {
        statusPillManager.setStatus(text, error);
    }

    void setMonitoringStatus(String actualMode, boolean recording) {
        statusPillManager.setMonitoringStatus(actualMode, recording);
    }

    void refreshStatusPill() {
        statusPillManager.refresh();
    }

    TextView temperature, socTemperature, summary;
    private TextView powerState;
    TextView cpuTile, gpuTile;
    private String pendingExportFile;
    private java.util.List<String> pendingZipFiles;
    LinearLayout sessionsActions;

    LinearLayout overlaySettingsCard;
    TextView overlayOpacityLabel;
    SettingsToggle useLayoutOpacity;
    android.widget.SeekBar overlayOpacitySlider;
    TextView sessionsCancel;

    SettingsToggle showFps, showTemperature, overlayLockBox, overlayFullOpacityBox;
    Button startButton;

    final Handler handler = new Handler(Looper.getMainLooper());
    final ExecutorService worker = Executors.newSingleThreadExecutor();
    private StartupBatteryCalibration startupBatteryCalibration;
    private final ExecutorService fileWorker = Executors.newSingleThreadExecutor();
    private int historyGeneration = 0;
    final ArrayList<Sample> samples = new ArrayList<>();

    final StringBuilder csv = new StringBuilder();
    final SessionAccessModes sessionAccessModes = new SessionAccessModes();

    boolean running = false;
    boolean overlaySessionUi = false;
    int sessionId = 0;
    boolean isAppForeground = false;
    volatile String cachedMonitoringMode = "";


    private final BroadcastReceiver overlayToggleReceiver =
            new BroadcastReceiver() {
                @Override
                public void onReceive(Context context, Intent intent) {
                    if (FloatingFpsService.ACTION_STOP_APP_RECORDING.equals(intent.getAction())) {
                        if (isOrderedBroadcast()) setResultCode(android.app.Activity.RESULT_OK);
                        sessionController.syncOverlaySessionState();
                        if (OverlayRecordingUiState.ownsAppRecording(running, overlaySessionUi)) {
                            stopSession();
                            syncSamplingOwner();
                        }
                    } else if (FloatingFpsService.ACTION_TOGGLE.equals(intent.getAction())) {
                        if (isOrderedBroadcast()) setResultCode(android.app.Activity.RESULT_OK);
                        sessionController.syncOverlaySessionState();
                        if (isOverlaySession()) {
                            Intent stop = new Intent(
                                    MainActivity.this, FloatingFpsService.class);
                            stop.setAction(FloatingFpsService.ACTION_STOP_RECORDING);
                            startService(stop);
                        } else if (running) {
                            stopSession();
                            syncSamplingOwner();
                        } else {
                            stopOverlaySampling();
                            startSession();
                            wakeSampler();
                        }
                    } else if (FloatingFpsService.ACTION_OVERLAY_STATE_CHANGED.equals(intent.getAction())) {
                        updateOverlayButton();
                        if (isAppForeground) syncSamplingOwner();
                    } else if (FloatingFpsService.ACTION_RECORDING_STATE_CHANGED
                            .equals(intent.getAction())) {
                        sessionController.syncOverlaySessionState();
                        if (intent.getBooleanExtra(FloatingFpsService.EXTRA_RECORDING_FINALIZED, false)) {
                            // Finalization may arrive after another session has started.
                            // Refresh files independently of the current recording UI.
                            loadHistory(true);
                        }
                        // An overlay session started or ended while ONYX is open:
                        // the app stops sampling when it starts, and takes sampling
                        // back (Monitor tab only) when it ends.
                        if (isAppForeground) syncSamplingOwner();
                    }
                }
            };


    OnyxHeroBannerView heroBanner;


    private final SamplingController samplingController =
            new SamplingController(this);

    private final OverlayController overlayController =
            new OverlayController(this);

    // Set once the service has been told to take over sampling, so leaving the
    // app (onPause then onDestroy) does not send the handoff twice.
    private boolean overlayHandedOff = false;

    private void handoffOverlaySampling() {
        handoffOverlaySampling(false);
    }

    private void handoffOverlaySampling(boolean reattachWindow) {
        overlayHandedOff = true;
        overlayController.handoffSampling(reattachWindow);
    }

    private void stopOverlaySampling() {
        overlayHandedOff = false;
        overlayController.stopSampling();
    }

    /**
     * Makes exactly one engine sample. If the app should sample (Monitor tab in
     * the foreground, or an app-owned session) the overlay service stops;
     * otherwise the app stops and the service takes over.
     */
    // Settings observes access/profile changes without starting a telemetry lease.
    private String hardwareProfileUiMode = "CHECKING";
    private boolean hardwareProfileCheckRunning, hardwareProfileCheckAgain;
    private boolean hardwareProfileWatching;
    private final ForegroundRefreshCoalescer hardwareAccessEvents = new ForegroundRefreshCoalescer(
            handler::post, handler::removeCallbacks, this::requestHardwareProfileCheck);
    private final ForegroundRefreshCoalescer hardwareProfileEvents = new ForegroundRefreshCoalescer(
            handler::post, handler::removeCallbacks, this::renderHardwareProfile);
    private final ForegroundRefreshCoalescer hardwareSampleEvents = new ForegroundRefreshCoalescer(
            handler::post, handler::removeCallbacks, this::refreshHardwareSampleStatus);
    private final Runnable hardwareAccessListener = hardwareAccessEvents::request;
    private final Runnable hardwareProfileListener = hardwareProfileEvents::request;
    private final Runnable hardwareSampleListener = hardwareSampleEvents::request;
    private final SharedPreferences.OnSharedPreferenceChangeListener hardwareWadbListener =
            (prefs, key) -> {
                if (key == null || "live_experimental".equals(key) || "access_picker_wadb".equals(key))
                    hardwareAccessEvents.request();
            };
    private final Runnable hardwareProfileRefresh = this::requestHardwareProfileCheck;
    private final Runnable hardwareSampleExpiry = this::refreshHardwareSampleStatus;

    private boolean hardwareProfileVisible() {
        return isAppForeground && selectedTab == 2 && !isFinishing() && !isDestroyed();
    }

    private void requestHardwareProfileCheck() {
        handler.removeCallbacks(hardwareProfileRefresh);
        if (!hardwareProfileWatching || !hardwareProfileVisible()) return;
        if (hardwareProfileCheckRunning) {
            hardwareProfileCheckAgain = true;
            return;
        }
        hardwareProfileCheckRunning = true;
        try {
            worker.execute(() -> {
                String mode;
                long delay;
                try {
                    mode = monitoringEngine.hardwareProfileMode();
                    delay = monitoringEngine.hardwareProfileRecheckDelay(mode);
                } catch (RuntimeException | LinkageError failure) {
                    mode = "CHECKING";
                    delay = 1000;
                }
                final String resolved = mode;
                final long recheck = delay;
                runOnUiThread(() -> {
                    hardwareProfileCheckRunning = false;
                    boolean again = hardwareProfileCheckAgain;
                    hardwareProfileCheckAgain = false;
                    if (!hardwareProfileWatching || !hardwareProfileVisible()) return;
                    if (again) {
                        requestHardwareProfileCheck();
                        return;
                    }
                    boolean changed = !resolved.equals(hardwareProfileUiMode);
                    hardwareProfileUiMode = resolved;
                    if (changed) renderHardwareProfile();
                    else refreshHardwareSampleStatus();
                    if (recheck > 0) handler.postDelayed(hardwareProfileRefresh, recheck);
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            hardwareProfileCheckRunning = false;
        }
    }

    private void renderHardwareProfile() {
        if (!hardwareProfileWatching || !hardwareProfileVisible()) return;
        if (settingsContentBuilder != null) settingsContentBuilder.refreshHardwareProfileUi();
        refreshHardwareSampleStatus();
    }

    private void refreshHardwareSampleStatus() {
        handler.removeCallbacks(hardwareSampleExpiry);
        if (!hardwareProfileWatching || !hardwareProfileVisible()) return;
        if (settingsContentBuilder != null) settingsContentBuilder.refreshHardwareProfileStatus();
        if (!"WADB".equals(hardwareProfileUiMode)) return;
        OverlayMetricsStore.SampleSnapshot sample = OverlayMetricsStore.readSampleSnapshot();
        long now = android.os.SystemClock.elapsedRealtime();
        long expires = HardwareProfileEvents.wadbExpiry(sample, now);
        // Only schedule the current evidence expiry. A new sample extends it;
        // no UI callback is needed for every ordinary WADB measurement.
        if (expires > now) handler.postDelayed(hardwareSampleExpiry, expires - now);
    }

    String hardwareProfileUiMode() { return hardwareProfileUiMode; }

    private void refreshHardwareProfileMode() {
        if (!hardwareProfileVisible()) {
            stopHardwareProfileWatch();
            return;
        }
        if (!hardwareProfileWatching) {
            hardwareProfileWatching = true;
            HardwareProfileEvents.ACCESS.set(hardwareAccessListener);
            HardwareProfileEvents.PROFILE.set(hardwareProfileListener);
            HardwareProfileEvents.SAMPLE.set(hardwareSampleListener);
            if (android.os.Build.VERSION.SDK_INT >= 30)
                getSharedPreferences("wadb_setup", MODE_PRIVATE)
                        .registerOnSharedPreferenceChangeListener(hardwareWadbListener);
        }
        requestHardwareProfileCheck();
    }

    private void stopHardwareProfileWatch() {
        hardwareProfileWatching = false;
        hardwareProfileCheckAgain = false;
        HardwareProfileEvents.ACCESS.remove(hardwareAccessListener);
        HardwareProfileEvents.PROFILE.remove(hardwareProfileListener);
        HardwareProfileEvents.SAMPLE.remove(hardwareSampleListener);
        if (android.os.Build.VERSION.SDK_INT >= 30)
            getSharedPreferences("wadb_setup", MODE_PRIVATE)
                    .unregisterOnSharedPreferenceChangeListener(hardwareWadbListener);
        hardwareAccessEvents.cancelPending();
        hardwareProfileEvents.cancelPending();
        hardwareSampleEvents.cancelPending();
        handler.removeCallbacks(hardwareProfileRefresh);
        handler.removeCallbacks(hardwareSampleExpiry);
    }

    /** Whether the active hardware path profile still has a data source for a metric. */
    HardwarePathProfile.Support metricSupport(String metric) {
        String mode = HardwarePathProfileManager.presentationMode(
                selectedTab == 2 ? hardwareProfileUiMode : monitoringEngine.getMonitoringMode(),
                android.os.Build.VERSION.SDK_INT >= 30 && WirelessAdbBackend.selectedForDisplay(this));
        return HardwarePathProfileManager.get(this).support(mode, metric);
    }

    void syncSamplingOwner() {
        samplingController.onMonitorTabChanged();   // start/cancel the app loop
        if (samplingController.isNeeded()) {
            stopOverlaySampling();
        } else {
            handoffOverlaySampling();
        }
    }

    void scheduleSampler() {
        samplingController.schedule();
    }

    void wakeSampler() {
        if (startupBatteryCalibration != null) startupBatteryCalibration.start();
        samplingController.wake();
    }

    void startShizukuService() {
        shizukuController.connectFromUser();
    }

    private void requestNotificationPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(
                    new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 1002);
        }
    }

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        AppUiStyle.initializeDefaults(this);
        activeUiStyle = AppUiStyle.selected(this);
        materialUi = AppUiStyle.MATERIAL.equals(activeUiStyle);
        minimalUi = AppUiStyle.MINIMAL.equals(activeUiStyle);
        minimalLightUi = minimalUi && AppUiStyle.lightSelected(this);
        AppUiStyle.applySystemBars(this);
        shizukuController = new ShizukuController(this);
        sessionDeleteController = new SessionDeleteController(this);
        overlayMetricsStore = new OverlayMetricsStore(this);
        monitoringEngine = new MonitoringEngine(getApplicationContext());
        startupBatteryCalibration = new StartupBatteryCalibration(getApplicationContext(), () -> shizukuService);
        startupBatteryCalibration.start();
        shizukuController.registerListeners();
        buildUi();
        setAnimationsEnabled(!minimalUi && getSharedPreferences("app_settings", MODE_PRIVATE)
                .getBoolean("allow_animations", true));

        android.content.SharedPreferences sessionState =
                getSharedPreferences("session_state", MODE_PRIVATE);
        boolean recording = sessionState.getBoolean("recording", false);
        String owner = sessionState.getString(
                "owner", FloatingFpsService.SESSION_OWNER_NONE);
        if (OverlayRecordingUiState.shouldRestoreOnLaunch(recording,
                FloatingFpsService.SESSION_OWNER_OVERLAY.equals(owner),
                FloatingFpsService.hasPendingRecordingStart(),
                OverlaySessionRecorder.isRecordingInProcess())) {
            sessionController.restoreOverlaySession();
        } else if (recording) {
            // Either an app-owned session or a dead overlay recording from a
            // previous process cannot be resumed; reset back to Start Session.
            sessionState.edit()
                    .putBoolean("recording", false)
                    .putString("owner", FloatingFpsService.SESSION_OWNER_NONE)
                    .apply();
        }

        samplingController.registerScreenReceiver();
        IntentFilter filter =
                new IntentFilter(FloatingFpsService.ACTION_TOGGLE);
        filter.addAction(FloatingFpsService.ACTION_RECORDING_STATE_CHANGED);
        filter.addAction(FloatingFpsService.ACTION_OVERLAY_STATE_CHANGED);
        filter.addAction(FloatingFpsService.ACTION_STOP_APP_RECORDING);

        androidx.core.content.ContextCompat.registerReceiver(
                this,
                overlayToggleReceiver,
                filter,
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        );

        updateOverlayButton();

        refreshStatusPill();

        loadHistory();
        requestNotificationPermissionIfNeeded();
    }





    private void buildUi() {
        LinearLayout header = new LinearLayout(this);
        LinearLayout root = new LinearLayout(this) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int available = MeasureSpec.getSize(heightSpec) - getPaddingTop() - getPaddingBottom();
                boolean compact = available < dp(480);
                int pad = dp(compact ? 4 : 8);
                header.setPadding(0, pad, 0, pad);
                android.view.ViewGroup.LayoutParams logo = header.getChildAt(0).getLayoutParams();
                logo.width = dp(compact ? (minimalUi ? 78 : 92) : (minimalUi ? 104 : 190));
                logo.height = minimalUi ? dp(compact ? 24 : 32)
                        : materialUi ? dp(compact ? 26 : 54) : android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(pageColor());

        brand = materialUi || minimalUi ? null : new OnyxLogoView(this);

        pageContainer = new android.widget.FrameLayout(this);

        bottomNavigation = new LinearLayout(this);
        bottomNavigation.setOrientation(LinearLayout.HORIZONTAL);
        bottomNavigation.setGravity(Gravity.CENTER_VERTICAL);
        bottomNavigation.setBackgroundColor(minimalUi ? AppUiStyle.minimalBg(this) : materialUi ? AppUiStyle.SURFACE : Color.rgb(19, 26, 36));

        header.setGravity(Gravity.CENTER);
        header.setPadding(0, dp(8), 0, dp(8));

// slightly lighter at the top (matches the bottom nav), fading into the page color
        if (minimalUi) {
            header.setBackgroundColor(pageColor());
        } else if (materialUi) {
            header.setBackgroundColor(AppUiStyle.BACKGROUND);
        } else {
            header.setBackground(new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{Color.rgb(21, 29, 41), Color.rgb(14, 20, 29)}));
        }

// soft shadow over the content below it
        header.setElevation(materialUi || minimalUi ? 0f : dp(6));

        if (minimalUi) {
            android.widget.ImageView wordmark = new android.widget.ImageView(this);
            wordmark.setImageResource(R.drawable.ic_onyx_minimal_wordmark);
            wordmark.setImageTintList(android.content.res.ColorStateList.valueOf(AppUiStyle.foreground(this)));
            wordmark.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            wordmark.setContentDescription("ONYX");
            header.addView(wordmark, new LinearLayout.LayoutParams(dp(104), dp(32)));
        } else if (materialUi) {
            materialBrand = new MaterialOnyxLogoView(this);
            Runnable refreshWordmark = () -> materialBrand.refreshAccentColor(getAppAccentColor());
            refreshWordmark.run();
            appAccentRefreshers.add(refreshWordmark);
            header.addView(materialBrand, new LinearLayout.LayoutParams(dp(190), dp(54)));
        } else {
            header.addView(brand, new LinearLayout.LayoutParams(
                    dp(190), LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        root.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

// glowing accent line under the header
        headerLine = new View(this);
        updateHeaderLine();
        root.addView(headerLine, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1)));

        root.addView(pageContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f));

        navDivider = new View(this);
        updateHeaderLine();

        root.addView(navDivider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1)
        ));

        root.addView(bottomNavigation, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(minimalUi ? 52 : materialUi ? 80 : 64)
        ));

        setContentView(root);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(18), dp(8), dp(18), dp(28));
        if (materialUi || minimalUi) scroll.setBackgroundColor(pageColor());
        else scroll.setBackground(GlassStyle.pageBackground(this));
        scroll.addView(page);

        monitorPage = scroll;
        pageContainer.addView(monitorPage, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT
        ));


        WindowLayout.inset(root);

        page.setClipChildren(false);
        page.setClipToPadding(false);

        new MonitorPageBuilder(this).build(page);
        // CREATE OTHER PAGES
        sessionsPage = buildSessionsPage();
        settingsPage = createPlaceholderPage("SETTINGS");
        buildSettingsContent();
        aboutPage = createPlaceholderPage("ABOUT");
        buildAboutContent();

// BOTTOM NAVIGATION ITEMS
        navigationItemBuilder.addNavigationItem(bottomNavigation, "Monitor", 0);
        navigationItemBuilder.addNavigationItem(bottomNavigation, "Sessions", 1);
        navigationItemBuilder.addNavigationItem(bottomNavigation, "Settings", 2);
        navigationItemBuilder.addNavigationItem(bottomNavigation, "About", 3);

// SHOW MONITOR BY DEFAULT
        showTab(0);
    }

    void updateHeaderLine() {
        if (minimalUi) {
            if (headerLine != null) headerLine.setBackgroundColor(AppUiStyle.minimalLine(this));
            if (navDivider != null) navDivider.setBackgroundColor(AppUiStyle.minimalLine(this));
            return;
        }
        if (materialUi) {
            if (headerLine != null) headerLine.setBackgroundColor(AppUiStyle.OUTLINE);
            if (navDivider != null) navDivider.setBackgroundColor(AppUiStyle.OUTLINE);
            return;
        }
        int a = getAppAccentColor();
        int r = Color.red(a), g = Color.green(a), b = Color.blue(a);

        // Reuse the same soft accent fade above and below the content.
        android.graphics.drawable.GradientDrawable divider =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                        new int[]{
                                Color.argb(0, r, g, b),
                                Color.argb(210, r, g, b),
                                Color.argb(0, r, g, b)});

        if (headerLine != null) headerLine.setBackground(divider);
        if (navDivider != null) {
            navDivider.setBackground(new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                    new int[]{
                            Color.argb(0, r, g, b),
                            Color.argb(210, r, g, b),
                            Color.argb(0, r, g, b)}));
        }
    }



    private ScrollView createPlaceholderPage(String title) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(pageColor());

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(8), dp(18), dp(28));

        TextView heading = text(title, 20, true, Color.WHITE);
        add(content, heading, 0, 8);

        scroll.addView(content);
        return scroll;
    }


    private View buildSessionsPage() {
        return new SessionsPageBuilder(this).build();
    }


    private void buildSettingsContent() {
        settingsContentBuilder = new SettingsContentBuilder(this);
        settingsContentBuilder.build(settingsPage);
    }

    private void buildAboutContent() {
        if (aboutUpdateCard != null) aboutUpdateCard.destroy();
        new AboutContentBuilder(this).build(aboutPage);
    }











    void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            Toast.makeText(this, "No app available to open this link",
                    Toast.LENGTH_SHORT).show();
        }
    }


    final ArrayList<Runnable> overlayColorRefreshers = new ArrayList<>();

    void refreshOverlayColorRows() {
        for (Runnable r : overlayColorRefreshers) r.run();
    }

    void addOverlayDivider(LinearLayout card) {
        View d = new View(this);
        d.setBackgroundColor(materialUi ? AppUiStyle.OUTLINE : Color.rgb(43, 52, 65));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        p.setMargins(0, dp(2), 0, dp(10));
        card.addView(d, p);
    }

    private final OverlayColorRowBuilder overlayColorRowBuilder =
            new OverlayColorRowBuilder(this);

    void addOverlayColorRow(LinearLayout card, String prefKey,
                            int onyxColor, String dialogTitle,
                            int bottomMargin) {
        overlayColorRowBuilder.add(
                card, prefKey, onyxColor, dialogTitle, bottomMargin);
    }

    ItemTouchHelper.Callback createSessionsSwipeCallback() {
        return new SessionsSwipeCallback(this);
    }



    void registerNavigationViews(int tab, android.widget.ImageView icon,
                                 TextView label, View indicator) {
        navIcons[tab] = icon;
        navLabels[tab] = label;
        navIndicators[tab] = indicator;
    }

    void showTab(int tab) {
        finalizePendingDeletes();
        pinnedFile = null;
        updatePinUi(false);
        int previousTab = selectedTab;
        selectedTab = tab;
        if (previousTab != tab && samplingController != null) {
            syncSamplingOwner();
        }

        View selectedPage;

        switch (tab) {
            case 1:
                selectedPage = sessionsPage;
                break;
            case 2:
                selectedPage = settingsPage;
                break;
            case 3:
                selectedPage = aboutPage;
                break;
            default:
                selectedPage = monitorPage;
                break;
        }

        pageContainer.removeAllViews();

        pageContainer.addView(selectedPage,
                new android.widget.FrameLayout.LayoutParams(
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                        android.widget.FrameLayout.LayoutParams.MATCH_PARENT
                ));

        refreshNavigationAppearance();

// Rebuild the cards so they pick up the current accent
        if (tab == 1 && sessionsAdapter != null) {
            loadHistory(true);
        }
        if (tab == 2 && settingsContentBuilder != null) {
            settingsContentBuilder.refreshHardwareProfileUi();
        }
        if (tab != 0) batteryReadingWarning.reset();
        refreshHardwareProfileMode();
        if (tab == 3 && aboutUpdateCard != null) aboutUpdateCard.onShown();
    }

    void refreshNavigationAppearance() {
        int accent = getAppAccentColor();
        for (int i = 0; i < navLabels.length; i++) {
            if (navLabels[i] == null || navIndicators[i] == null) continue;
            boolean selected = i == selectedTab;
            if (minimalUi) {
                navLabels[i].setTextColor(selected ? accent : AppUiStyle.minimalMuted(this));
                navIndicators[i].setBackgroundColor(selected ? accent : Color.TRANSPARENT);
                if (navLabels[i].getParent() instanceof View)
                    ((View) navLabels[i].getParent()).setSelected(selected);
                continue;
            }
            if (navIcons[i] == null) continue;
            if (materialUi) {
                if (navIndicators[i].getParent() instanceof View) {
                    ((View) navIndicators[i].getParent()).setSelected(selected);
                }
                navLabels[i].setTextColor(selected ? Color.WHITE : AppUiStyle.MUTED);
                navIcons[i].setColorFilter(selected ? Color.WHITE : AppUiStyle.MUTED);
                navIndicators[i].setBackground(selected
                        ? AppUiStyle.solid(AppUiStyle.accentContainer(accent), dp(20)) : null);
            } else {
                int color = selected ? accent : Color.rgb(145, 158, 175);
                navLabels[i].setTextColor(color);
                navIcons[i].setColorFilter(color);
                navIndicators[i].setBackgroundColor(selected ? color : Color.TRANSPARENT);
            }
        }
    }

    LinearLayout tabHeader(int iconRes, String titleText) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(dp(materialUi ? 48 : 44));

        if (!minimalUi && !materialUi) {
            android.widget.ImageView icon = new android.widget.ImageView(this);
            icon.setImageResource(iconRes);
            icon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(22), dp(22));
            ip.rightMargin = dp(10);
            header.addView(icon, ip);
        }

        String heading = materialUi && !titleText.isEmpty()
                ? titleText.substring(0, 1).toUpperCase(java.util.Locale.ROOT)
                        + titleText.substring(1).toLowerCase(java.util.Locale.ROOT)
                : titleText;
        TextView title = text(heading, materialUi ? 28 : 20, true, Color.WHITE);
        title.setSingleLine(true);
        if (materialUi) title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        else title.setTranslationY(dp(-1));
        header.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        return header;
    }


    int getAppAccentColor() {
        return AppColors.accent(this);
    }

    void updateAppAccentColor() {
        appAccentManager.update();
    }

    void styleToggle(SettingsToggle box) {
        box.refreshAccent();
        appAccentToggles.add(box);
    }

    void addStylePicker(LinearLayout card) {
        overlayStylePickerBuilder.build(card);
    }

    void showCustomColorPicker(String title, int currentColor,
                               java.util.function.IntConsumer onApply) {
        new CustomColorPickerDialog(this).show(title, currentColor, onApply);
    }

    android.graphics.drawable.GradientDrawable cardBg(int radiusDp) {
        return cardStyleManager.createCardBackground(radiusDp);
    }

    GlassStyle.GlassDrawable glassBg(int radiusDp) {
        return cardStyleManager.createGlassBackground(radiusDp);
    }

    GlassStyle.GlassDrawable flatBg(int radiusDp) {
        return cardStyleManager.createFlatBackground(radiusDp);
    }

    void refreshCardStrokes() {
        cardStyleManager.refreshStrokes();
    }



    SharedPreferences getPrefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    /** True while the floating overlay is switched on and needs live readings. */
    boolean isOverlayEnabled() {
        return getPrefs().getBoolean("overlay_enabled", false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (startupBatteryCalibration != null) startupBatteryCalibration.start();
        if (android.os.Build.VERSION.SDK_INT >= 30 && WirelessAdbBackend.requested(this))
            WirelessAdbBackend.warm(this);
        refreshOverlayLockBox();

        isAppForeground = true;
        samplingController.refreshScreenState();
        if (brand != null) {
            brand.startShine();
        }
        if (materialBrand != null) materialBrand.startShine();

        monitoringEngine.resetMonitoringModeCheck();
        sessionController.syncOverlaySessionState();
        updateOverlayButton();
        syncSamplingOwner();
        loadHistory();
        if (settingsContentBuilder != null) {
            settingsContentBuilder.refreshHardwareProfileUi();
        }
        refreshHardwareProfileMode();
        if (selectedTab == 3 && aboutUpdateCard != null) aboutUpdateCard.onShown();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            refreshOverlayLockBox();
            updateOverlayButton();
            if (hardwareProfileWatching) hardwareAccessEvents.request();
        }
    }

    void refreshOverlayLockBox() {
        boolean full = getPrefs().getBoolean(OverlayInteractionPolicy.FULL_OPACITY, false);
        if (overlayFullOpacityBox != null) overlayFullOpacityBox.setChecked(full);
        if (overlayLockBox != null) {
            overlayLockBox.setEnabled(!full);
            overlayLockBox.setAlpha(full ? .45f : 1f);
            overlayLockBox.setChecked(!full && getPrefs().getBoolean(FloatingFpsService.PREF_OVERLAY_LOCKED, false));
        }
    }

    @Override
    protected void onPause() {
        super.onPause();

        isAppForeground = false;
        batteryReadingWarning.reset();
        finishDeviceCheck(pendingDeviceCheck, true);
        stopHardwareProfileWatch();
        if (materialBrand != null) materialBrand.stopShine();
        if (!running || isOverlaySession()) {
            samplingController.stop();
            handoffOverlaySampling();
        }
    }

    @Override
    protected void onStop() {
        super.onStop();
        // The Activity has really left the screen (not just a dialog or the
        // notification shade), so refresh the overlay window's z-order once.
        if (overlayHandedOff) overlayController.requestReattach();
        if (brand != null) {
            brand.stopShine();
        }
        if (materialBrand != null) materialBrand.stopShine();
        finalizePendingDeletes();
    }

    boolean isOverlaySession() {
        android.content.SharedPreferences state =
                getSharedPreferences("session_state", MODE_PRIVATE);
        return state.getBoolean("recording", false)
                && FloatingFpsService.SESSION_OWNER_OVERLAY.equals(
                state.getString("owner",
                        FloatingFpsService.SESSION_OWNER_NONE));
    }

    private void updateOverlayButton() {
        overlayController.updateButton();
    }

    android.app.AlertDialog.Builder darkDialogBuilder() {
        return new android.app.AlertDialog.Builder(
                this,
                minimalLightUi ? android.app.AlertDialog.THEME_DEVICE_DEFAULT_LIGHT : android.app.AlertDialog.THEME_DEVICE_DEFAULT_DARK);
    }

    void showDarkDialog(android.app.AlertDialog.Builder builder,
                        boolean destructive) {
        dialogStyleManager.show(builder, destructive);
    }

    void toggleOverlay() {
        overlayController.toggle();
    }

    void requestOverlayDisplayUpdate() {
        overlayController.requestDisplayUpdate(true);
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration configuration) {
        super.onConfigurationChanged(configuration);
        if (isAppForeground) overlayController.requestDisplayUpdate(false);
    }

    TextView section(String value) {
        TextView heading = text(value, 13, true, getAppAccentColor());
        if (!minimalUi) heading.setCompoundDrawablesRelativeWithIntrinsicBounds(
                R.drawable.ic_section_mark, 0, 0, 0);
        heading.setCompoundDrawablePadding(dp(minimalUi ? 0 : 8));
        heading.setCompoundDrawableTintList(
                android.content.res.ColorStateList.valueOf(getAppAccentColor()));
        appAccentTextViews.add(heading);
        return heading;
    }

    void compactButton(Button b) {
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(6), 0, dp(6), 0);
        b.setSingleLine(true);
        b.setEllipsize(null);
    }

    TextView text(String value, int size, boolean bold, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(AppUiStyle.textColor(this, color));

        if (bold) {
            if (materialUi) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            else view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        }

        return view;
    }

    void add(LinearLayout parent, View view, int width, int bottom) {
        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(
                        width == 0 ? -1 : width, -2);

        params.bottomMargin = dp(bottom);
        parent.addView(view, params);
    }

    int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    void setPowerStateView(TextView view) {
        powerState = view;
    }

    void refreshPowerStateBadge() {
        PowerStateBadgeStyle.refresh(powerState, getAppAccentColor());
    }

    final SessionController sessionController =
            new SessionController(this);

    void toggleSessionFromMonitor() {
        sessionController.toggle();
    }

    private void startSession() {
        sessionController.startSession();
    }

    private void stopSession() {
        sessionController.stopSession();
    }

    String sessionMetadata = "";

    private String buildCsv(String result) {
        return SessionCsvFormatter.buildSessionCsv(
                csv, result, sessionAccessModes.mode(),
                sessionMetadata + sessionAccessModes.metadata());
    }

    private final BatteryReadingWarning batteryReadingWarning = new BatteryReadingWarning();
    private boolean batteryWarningShown;

    void render(Sample s) {
        if (selectedTab != 0) return;
        MonitorSampleRenderer.render(
                s, fps, cpuTile, gpuTile, power, powerState,
                current, voltage, battery, temperature, getAppAccentColor());
        MonitorSampleRenderer.renderSoc(s, socTemperature);
        if (!batteryWarningShown && batteryReadingWarning.observe(s, android.os.SystemClock.elapsedRealtime())) {
            batteryWarningShown = true;
            Toast.makeText(this, "Unusual battery power. Check Settings > Advanced > Battery current units.",
                    Toast.LENGTH_LONG).show();
        }
    }

    void setAnimationsEnabled(boolean enabled) {
        enabled = enabled && !minimalUi;
        if (brand != null) {
            brand.setAnimationsEnabled(enabled);
            if (enabled && isAppForeground) brand.startShine();
        }
        if (materialBrand != null) {
            materialBrand.setAnimationsEnabled(enabled);
            if (enabled && isAppForeground) materialBrand.startShine();
        }
        TextView[] tiles = {fps, cpuTile, gpuTile, current, voltage, battery, temperature, socTemperature};
        for (TextView tile : tiles) {
            if (tile == null || !(tile.getTag() instanceof GlassStyle.TileTag)) continue;
            GlassStyle.TileTag tag = (GlassStyle.TileTag) tile.getTag();
            if (tag.matrix != null) tag.matrix.setAnimationsEnabled(enabled);
            if (tag.graph != null) tag.graph.setAnimationsEnabled(enabled);
        }
    }


    String makeSummary() {
        return SessionSummaryFormatter.build(samples, this);
    }

    private DeviceCapabilityCheck.LiveCheck pendingDeviceCheck;
    private java.util.function.Consumer<java.util.List<DeviceCapabilityCheck.Row>> deviceCheckResults;
    private Runnable deviceCheckTimeout;
    private final SharedPreferences.OnSharedPreferenceChangeListener deviceCheckSelectionListener =
            (prefs, key) -> {
                if (key == null || "live_experimental".equals(key) || "access_picker_wadb".equals(key))
                    handler.post(this::checkDeviceSelection);
            };

    private void checkDeviceSelection() {
        if (pendingDeviceCheck != null && android.os.Build.VERSION.SDK_INT >= 30
                && !WirelessAdbBackend.selectedForDisplay(this))
            finishDeviceCheck(pendingDeviceCheck, true);
    }

    // Main-thread, identity-checked terminal path shared by completion, expiry,
    // access changes and lifecycle cancellation. Old callbacks are harmless.
    private void finishDeviceCheck(DeviceCapabilityCheck.LiveCheck check, boolean deliver) {
        if (check == null || pendingDeviceCheck != check) return;
        pendingDeviceCheck = null;
        DeviceCapabilityCheck.finishLive(check);
        if (deviceCheckTimeout != null) handler.removeCallbacks(deviceCheckTimeout);
        deviceCheckTimeout = null;
        getSharedPreferences("wadb_setup", MODE_PRIVATE)
                .unregisterOnSharedPreferenceChangeListener(deviceCheckSelectionListener);
        java.util.function.Consumer<java.util.List<DeviceCapabilityCheck.Row>> done = deviceCheckResults;
        deviceCheckResults = null;
        if (!deliver || isFinishing() || isDestroyed()) return;
        if (isAppForeground && !isOverlaySession()) syncSamplingOwner();
        if (done != null) done.accept(check.results());
    }

    void checkDeviceCapabilities(
            java.util.function.Consumer<java.util.List<DeviceCapabilityCheck.Row>> done) {
        if (pendingDeviceCheck != null) return;
        if (android.os.Build.VERSION.SDK_INT >= 30 && WirelessAdbBackend.selectedForDisplay(this)) {
            // Keep the existing sampling owner, but finish from the fourth
            // accepted sample rather than a separate 200 ms UI polling loop.
            DeviceCapabilityCheck.LiveCheck check = DeviceCapabilityCheck.beginLive(
                    android.os.SystemClock.elapsedRealtime(),
                    completed -> handler.post(() -> finishDeviceCheck(completed, true)));
            pendingDeviceCheck = check;
            deviceCheckResults = done;
            deviceCheckTimeout = () -> finishDeviceCheck(check, true);
            getSharedPreferences("wadb_setup", MODE_PRIVATE)
                    .registerOnSharedPreferenceChangeListener(deviceCheckSelectionListener);
            long remaining = Math.max(0, check.deadline - android.os.SystemClock.elapsedRealtime());
            handler.postDelayed(deviceCheckTimeout, remaining);
            // Close the registration race if the selected access changed.
            if (!WirelessAdbBackend.selectedForDisplay(this)) {
                finishDeviceCheck(check, true);
                return;
            }
            if (!isOverlaySession()) syncSamplingOwner();
            return;
        }
        // Stop the regular sampler so the check does not race with it.
        samplingController.stop();

        try {
            worker.execute(() -> {
                java.util.List<Sample> samples = new java.util.ArrayList<>();

                // Several readings: some metrics need the FPS loop to warm up, and
                // a single miss should not mark a metric as unsupported.
                for (int i = 0; i < 4; i++) {
                    try {
                        Sample sample = monitoringEngine.sample(false);
                        if (sample != null) samples.add(sample);
                    } catch (Exception ignored) {
                    }
                    if (i < 3) {
                        try {
                            Thread.sleep(400);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            break;
                        }
                    }
                }

                java.util.List<DeviceCapabilityCheck.Row> rows =
                        DeviceCapabilityCheck.evaluate(samples);

                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    done.accept(rows);
                    samplingController.wake();
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            if (!isFinishing() && !isDestroyed()) {
                done.accept(java.util.Collections.emptyList());
            }
        }
    }

    void saveSession(String result) {
        final String sessionCsv = buildCsv(result);

        fileWorker.execute(() -> {
            File sessionFile = null;
            boolean saved = false;
            try {
                String stamp = new SimpleDateFormat(
                        "yyyy-MM-dd_HH-mm-ss", Locale.US).format(new Date());
                String baseName = "session_" + stamp;
                sessionFile = SessionPublication.stage(getFilesDir());
                try (java.io.Writer writer = new java.io.BufferedWriter(new java.io.OutputStreamWriter(
                        new FileOutputStream(sessionFile), StandardCharsets.UTF_8))) {
                    writer.write(sessionCsv);
                }
                SessionPublication.publish(sessionFile, baseName);
                saved = true;
            } catch (Exception e) {
                if (sessionFile != null) {
                    sessionFile.delete();
                }
            }

            final boolean saveSucceeded = saved;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (saveSucceeded) {
                    loadHistory();
                    Toast.makeText(this, "Session saved on this device",
                            Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(this, "Could not save session",
                            Toast.LENGTH_LONG).show();
                }
            });
        });
    }



    void executeFileTask(Runnable task) {
        fileWorker.execute(task);
    }

    void loadHistory() {
        loadHistory(false);
    }

    void loadHistory(boolean scrollToTop) {
        if (sessionsAdapter == null) return;
        final File folder = getFilesDir();
        if (folder == null) return;

        // Snapshot on the main thread; pending deletes are only mutated there.
        final java.util.HashSet<String> hidden =
                new java.util.HashSet<>(sessionDeleteController.getPendingDeletes());
        final int generation = ++historyGeneration;

        fileWorker.execute(() -> {
            OverlaySessionRecorder.preserveOrphanedRows(folder);
            java.util.List<SessionItem> items =
                    SessionFileManager.loadHistoryItems(this, folder, hidden);
            java.util.List<String> pendingRecoveries =
                    SessionFileManager.listRecoveryFileNames(folder);

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (generation != historyGeneration) return;
                if (sessionsAdapter == null) return;
                sessionGroups.submit(items, scrollToTop);
                recoveryFiles.clear();
                recoveryFiles.addAll(pendingRecoveries);
                updateRecoveryBanner();
                boolean empty = items.isEmpty();
                sessionsEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
                sessionsList.setVisibility(empty ? View.GONE : View.VISIBLE);
            });
        });
    }

    private void updateRecoveryBanner() {
        int count = recoveryFiles.size();
        if (sessionsNavBadge != null) {
            sessionsNavBadge.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
        }
        if (recoveryBanner == null) return;
        if (count == 0) {
            recoveryBanner.setVisibility(View.GONE);
            return;
        }
        recoveryBannerText.setText(count == 1
                ? "1 interrupted recording found"
                : count + " interrupted recordings found");
        recoveryBannerRecover.setText(count == 1 ? "Recover" : "Recover all");
        recoveryBannerRecover.setEnabled(true);
        recoveryBannerDelete.setEnabled(true);
        recoveryBanner.setVisibility(View.VISIBLE);
    }

    void recoverPendingRecordings() {
        if (recoveryFiles.isEmpty()) return;
        final java.util.List<String> toRecover = new java.util.ArrayList<>(recoveryFiles);
        if (recoveryBannerRecover != null) recoveryBannerRecover.setEnabled(false);
        if (recoveryBannerDelete != null) recoveryBannerDelete.setEnabled(false);

        fileWorker.execute(() -> {
            File folder = getFilesDir();
            int complete = 0, partial = 0, existing = 0, failed = 0;
            for (String name : toRecover) {
                switch (SessionFileManager.recoverRecording(folder, name)) {
                    case COMPLETE: complete++; break;
                    case PARTIAL: partial++; break;
                    case ALREADY_SAVED: existing++; break;
                    case FAILED: failed++; break;
                }
            }
            String message = recoveryMessage(complete, partial, existing, failed);
            boolean retained = partial + existing + failed > 0;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                loadHistory(true);
                Toast.makeText(this, message, retained ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
            });
        });
    }

    private static String recoveryMessage(int complete, int partial, int existing, int failed) {
        if (partial + existing + failed == 0)
            return complete == 1 ? "Recovered 1 session" : "Recovered " + complete + " sessions";
        if (complete + partial + existing + failed == 1) {
            if (partial == 1) return "Partial copy saved. Original kept.";
            if (existing == 1) return "Saved copy available. Original kept.";
            return "Could not recover the recording. Original kept.";
        }
        ArrayList<String> result = new ArrayList<>();
        if (complete > 0) result.add(complete + " recovered");
        if (partial > 0) result.add(partial + " partial");
        if (existing > 0) result.add(existing + " already saved");
        if (failed > 0) result.add(failed + " failed");
        return String.join(", ", result) + ". Remaining originals kept.";
    }

    void confirmDeleteRecoveryRecordings() {
        if (recoveryFiles.isEmpty()) return;
        final java.util.List<String> toDelete = new java.util.ArrayList<>(recoveryFiles);
        int count = toDelete.size();
        showDarkDialog(
                darkDialogBuilder()
                        .setTitle(count == 1
                                ? "Delete interrupted recording?"
                                : "Delete " + count + " interrupted recordings?")
                        .setMessage("This permanently removes the interrupted recording data. Any saved partial copies will remain in Sessions.")
                        .setNegativeButton("CANCEL", null)
                        .setPositiveButton("DELETE", (dialog, which) -> {
                            if (recoveryBannerRecover != null) recoveryBannerRecover.setEnabled(false);
                            if (recoveryBannerDelete != null) recoveryBannerDelete.setEnabled(false);
                            fileWorker.execute(() -> {
                                File folder = getFilesDir();
                                for (String name : toDelete) {
                                    SessionFileManager.deleteRecoveryFile(folder, name);
                                }
                                runOnUiThread(() -> {
                                    if (isFinishing() || isDestroyed()) return;
                                    loadHistory();
                                    Toast.makeText(this,
                                            count == 1
                                                    ? "Interrupted recording deleted"
                                                    : "Interrupted recordings deleted",
                                            Toast.LENGTH_SHORT).show();
                                });
                            });
                        }),
                true);
    }

    private void launchDocumentPicker(Intent intent, int request) {
        try {
            startActivityForResult(intent, request);
        } catch (android.content.ActivityNotFoundException ignored) {
            Toast.makeText(this, "No file picker app available on this device.", Toast.LENGTH_LONG).show();
        }
    }

    void importSession() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        launchDocumentPicker(i, 44);
    }

    private void importFromUri(android.net.Uri uri) {
        Toast.makeText(this, "Importing…", Toast.LENGTH_SHORT).show();

        fileWorker.execute(() -> {
            SessionFileManager.ImportResult result =
                    SessionFileManager.importSession(
                            getContentResolver(),
                            uri,
                            getFilesDir(),
                            getSharedPreferences("session_meta", MODE_PRIVATE));

            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (result.success) loadHistory();
                Toast.makeText(this, result.message, Toast.LENGTH_LONG).show();
            });
        });
    }

    private void exportPastSession(String filename) {
        pendingExportFile = filename;

        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/csv");
        intent.putExtra(Intent.EXTRA_TITLE, SessionLabels.exportName(this, filename));

        launchDocumentPicker(intent, 43);
    }

    // ---------- Pending deletes (undo) ----------

    private SessionDeleteController sessionDeleteController;

    private void queueDelete(java.util.Collection<String> names, boolean alsoHistoryFile) {
        sessionDeleteController.queueDelete(names, alsoHistoryFile);
    }

    void deleteSessionWithUndo(String fileName) {
        queueDelete(java.util.Collections.singletonList(fileName), false);
    }

    void showSessionMenu(View anchor, String fileName) {
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(dp(6), dp(6), dp(6), dp(6));

        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(minimalUi ? AppUiStyle.minimalBg(this) : materialUi ? AppUiStyle.CONTAINER : Color.rgb(35, 44, 59));
        bg.setCornerRadius(dp(minimalUi ? 6 : materialUi ? 20 : 12));
        if (!materialUi) bg.setStroke(dp(1), minimalUi ? AppUiStyle.minimalLine(this) : Color.rgb(47, 59, 78));
        menu.setBackground(bg);

        final android.widget.PopupWindow popup =
                new android.widget.PopupWindow(menu, dp(180),
                        LinearLayout.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        popup.setElevation(dp(minimalUi ? 0 : 8));

        menu.addView(menuRow("Rename", Color.WHITE, () -> {
            popup.dismiss();
            renameSessionLabel(fileName);
        }));
        menu.addView(menuRow("Move to group", Color.WHITE, () -> {
            popup.dismiss();
            sessionGroups.choose(fileName);
        }));
        menu.addView(menuRow("Export CSV", Color.WHITE, () -> {
            popup.dismiss();
            exportPastSession(fileName);
        }));
        if (pinnedFile == null) {
            menu.addView(menuRow("Compare with…", Color.WHITE, () -> {
                popup.dismiss();
                setPinned(fileName);
            }));
        }
        menu.addView(menuRow("Delete", Color.rgb(240, 104, 122), () -> {
            popup.dismiss();
            deleteSessionWithUndo(fileName);
        }));

        WindowLayout.showMenu(popup, anchor, 0);
    }

    private void renameSessionLabel(String id){
        if(!SessionFileManager.isSafeSessionFilename(id))return;
        android.widget.EditText input=new android.widget.EditText(this);
        input.setSingleLine(true);input.setHint("Session name");
        input.setTextColor(AppUiStyle.foreground(this));
        input.setHintTextColor(isMinimalUi() ? AppUiStyle.minimalMuted(this)
                : isMaterialUi() ? AppUiStyle.MUTED : Color.rgb(145, 158, 175));
        input.setBackgroundTintList(android.content.res.ColorStateList.valueOf(getAppAccentColor()));
        input.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(80)});
        input.setText(SessionLabels.get(this,id));input.setSelectAllOnFocus(true);
        LinearLayout body=new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20),dp(8),dp(20),dp(8));
        body.addView(input,new LinearLayout.LayoutParams(-1,-2));
        SettingsToggle export=new SettingsToggle(this);
        export.setText("Use name for CSV exports");
        export.setChecked(!SessionLabels.localOnly(this,id));
        body.addView(export,new LinearLayout.LayoutParams(-1,-2));
        showDarkDialog(darkDialogBuilder().setTitle("Rename session").setView(body)
                .setNegativeButton("Cancel",null).setNeutralButton("Reset",(d,w)->saveSessionLabel(id,"",false))
                .setPositiveButton("Save",(d,w)->saveSessionLabel(id,input.getText().toString(),!export.isChecked())),false);
    }

    private void saveSessionLabel(String id,String label,boolean localOnly){
        if(!SessionLabels.set(this,id,label,localOnly)){
            Toast.makeText(this,"Could not save session name",Toast.LENGTH_LONG).show();return;
        }
        if(sessionsAdapter!=null)sessionsAdapter.notifyDataSetChanged();
        getContentResolver().notifyChange(android.net.Uri.parse("content://"+SharedSessionProvider.AUTHORITY+"/v1/sessions"),null);
    }

    void onSessionTapped(String name) {
        if (pinnedFile == null) {
            Intent intent = new Intent(this, SessionAnalysisActivity.class);
            intent.putExtra("session_filename", name);
            startActivity(intent);
        } else if (pinnedFile.equals(name)) {
            pinnedFile = null;            // tapping the pinned card unpins it
            updatePinUi(true);
        } else {
            launchPinnedCompare(name);
        }
    }

    void setPinned(String name) {
        if (!sessionGroups.canCompare()) {
            Toast.makeText(this, "Need at least 2 saved sessions to compare",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        pinnedFile = name;
        updatePinUi(true);
    }

    void launchPinnedCompare(String second) {
        Intent i = new Intent(this, SessionCompareActivity.class);
        i.putExtra("a", pinnedFile);
        i.putExtra("b", second);
        pinnedFile = null;
        updatePinUi(true);
        startActivity(i);
    }

    /** Shows or hides the banner. rebind = redraw the cards (glow / badge). */
    void updatePinUi(boolean rebind) {
        if (pinBanner == null) return;

        int accent = getAppAccentColor();
        if (minimalUi) {
            pinBannerBg.setColor(AppUiStyle.minimalSurfaceColor(this));
            pinBannerBg.setStroke(dp(1), AppUiStyle.minimalLine(this));
            pinBannerText.setTextColor(accent);
            pinBannerCancel.setTextColor(accent);
        } else if (materialUi) {
            pinBannerBg.setColor(AppUiStyle.accentContainer(accent));
            pinBannerBg.setStroke(0, Color.TRANSPARENT);
            pinBannerText.setTextColor(Color.WHITE);
        } else {
            pinBannerBg.setColor(Color.argb(30,
                    Color.red(accent), Color.green(accent), Color.blue(accent)));
            pinBannerBg.setStroke(dp(1), Color.argb(100,
                    Color.red(accent), Color.green(accent), Color.blue(accent)));
            pinBannerText.setTextColor(accent);
        }
        pinBanner.setVisibility(pinnedFile != null ? View.VISIBLE : View.GONE);

        if (rebind && sessionsAdapter != null) {
            sessionsAdapter.notifyDataSetChanged();
        }
    }

    android.widget.ImageButton headerIcon(int res, String description,
                                          View.OnClickListener click) {
        android.widget.ImageButton b = new android.widget.ImageButton(this);
        b.setImageResource(res);
        b.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        b.setContentDescription(description);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setPadding(dp(8), dp(8), dp(8), dp(8));
        b.setOnClickListener(click);
        b.setTooltipText(description);
        return b;
    }


    void showTopMenu(View anchor) {
        LinearLayout menu = new LinearLayout(this);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(dp(6), dp(6), dp(6), dp(6));

        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable();
        bg.setColor(minimalUi ? AppUiStyle.minimalBg(this) : materialUi ? AppUiStyle.CONTAINER : Color.rgb(35, 44, 59));
        bg.setCornerRadius(dp(minimalUi ? 6 : materialUi ? 20 : 12));
        if (!materialUi) bg.setStroke(dp(1), minimalUi ? AppUiStyle.minimalLine(this) : Color.rgb(47, 59, 78));
        menu.setBackground(bg);

        final android.widget.PopupWindow popup =
                new android.widget.PopupWindow(menu, dp(190),
                        LinearLayout.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(
                new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        popup.setElevation(dp(minimalUi ? 0 : 8));

        sessionGroups.addActions(menu, popup);
        menu.addView(menuRow(sessionGroups.filtered() ? "Export group" : "Export all", Color.WHITE, () -> {
            popup.dismiss();
            exportAllSessions();
        }));
        if (!sessionGroups.filtered()) menu.addView(menuRow("Delete all", Color.rgb(240, 104, 122), () -> {
            popup.dismiss();
            clearSessionHistory();
        }));

        WindowLayout.showMenu(popup, anchor, 0);
    }

    private void exportAllSessions() {
        java.util.List<String> names = visibleSessionNames();
        if (names.isEmpty()) {
            Toast.makeText(this, "No sessions to export", Toast.LENGTH_SHORT).show();
            return;
        }

        String stamp = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());

        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        intent.putExtra(Intent.EXTRA_TITLE, "onyx-sessions-" + stamp + ".zip");
        pendingZipFiles = names;
        launchDocumentPicker(intent, 45);
    }

    private void writeAllSessionsZip(Uri uri, java.util.List<String> names) {
        fileWorker.execute(() -> {
            try {
                int exported = SessionFileManager.writeSessionsZip(
                        getContentResolver(), uri, getFilesDir(), names, id -> SessionLabels.exportName(this, id));
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(this, "Exported " + exported + " sessions",
                            Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(this, "Export failed: " + e.getMessage(),
                            Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    TextView menuRow(String label, int color, Runnable action) {
        TextView row = text(label, 14, false, color);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(12), 0, dp(12), 0);
        row.setMinHeight(dp(44));
        row.setOnClickListener(v -> action.run());
        return row;
    }

    java.util.List<String> visibleSessionNames() {
        // The adapter is populated by the background history loader. Reuse
        // that in-memory snapshot instead of listing files on the UI thread.
        return sessionsAdapter != null
                ? sessionsAdapter.fileNames()
                : new java.util.ArrayList<>();
    }

    java.util.Set<String> backupPendingDeletes() {
        return new java.util.HashSet<>(sessionDeleteController.getPendingDeletes());
    }

    void finalizePendingDeletes() {
        sessionDeleteController.finalizePendingDeletes();
    }

    private void clearSessionHistory() {
        java.util.List<String> names = visibleSessionNames();

        if (names.isEmpty()) {
            Toast.makeText(this, "No sessions to clear", Toast.LENGTH_SHORT).show();
            return;
        }

        showDarkDialog(
                darkDialogBuilder()
                        .setTitle("Delete all " + names.size() + " sessions?")
                        .setMessage("You can undo for 10 seconds while you stay on this tab. Leaving the tab or closing the app finishes deletion.")
                        .setNegativeButton("CANCEL", null)
                        .setPositiveButton("DELETE ALL",
                                (dialog, which) -> queueDelete(names, true)),
                true);
    }

    private static final int REQUEST_OVERLAY_LAYOUT_IMPORT = 48;
    private static final int REQUEST_OVERLAY_LAYOUT_EXPORT = 49;
    private java.util.function.Consumer<Uri> overlayLayoutResult;

    void pickOverlayLayout(boolean exporting, String filename, java.util.function.Consumer<Uri> callback) {
        pickOverlayLayout(exporting, filename, exporting ? "application/octet-stream" : "*/*", callback);
    }

    void pickOverlayLayout(boolean exporting, String filename, String mimeType, java.util.function.Consumer<Uri> callback) {
        if (overlayLayoutResult != null) return;
        overlayLayoutResult = callback;
        Intent intent = new Intent(exporting ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mimeType);
        if (exporting) intent.putExtra(Intent.EXTRA_TITLE, filename);
        try {
            launchDocumentPicker(intent, exporting ? REQUEST_OVERLAY_LAYOUT_EXPORT : REQUEST_OVERLAY_LAYOUT_IMPORT);
        } catch (android.content.ActivityNotFoundException ex) {
            overlayLayoutResult = null;
            Toast.makeText(this, "No file picker available", Toast.LENGTH_SHORT).show();
        }
    }

    private static final int REQUEST_OVERLAY_FONT = 47;
    private java.util.function.Consumer<String> overlayFontResult;

    void pickOverlayFont(java.util.function.Consumer<String> callback) {
        if (overlayFontResult != null) return;
        overlayFontResult = callback;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            launchDocumentPicker(intent, REQUEST_OVERLAY_FONT);
        } catch (android.content.ActivityNotFoundException ex) {
            overlayFontResult = null;
            Toast.makeText(this, "No file picker available", Toast.LENGTH_SHORT).show();
        }
    }

    private static final int REQUEST_OVERLAY_ICON = 46;
    private java.util.function.Consumer<String> overlayIconResult;
    private boolean overlayBackgroundImport;

    void pickOverlayIcon(java.util.function.Consumer<String> callback) {
        pickOverlayImage(false, callback);
    }

    void pickOverlayBackground(java.util.function.Consumer<String> callback) {
        pickOverlayImage(true, callback);
    }

    private void pickOverlayImage(boolean background, java.util.function.Consumer<String> callback) {
        if (overlayIconResult != null) return;
        overlayBackgroundImport = background;
        overlayIconResult = callback;
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        try {
            launchDocumentPicker(intent, REQUEST_OVERLAY_ICON);
        } catch (android.content.ActivityNotFoundException ex) {
            overlayIconResult = null;
            Toast.makeText(this, "No image picker available", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == REQUEST_OVERLAY_LAYOUT_IMPORT || request == REQUEST_OVERLAY_LAYOUT_EXPORT) {
            java.util.function.Consumer<Uri> callback = overlayLayoutResult;
            overlayLayoutResult = null;
            if (callback != null && result == RESULT_OK && data != null && data.getData() != null)
                callback.accept(data.getData());
            return;
        }
        if (request == REQUEST_OVERLAY_FONT) {
            java.util.function.Consumer<String> callback = overlayFontResult;
            overlayFontResult = null;
            if (callback != null && result == RESULT_OK && data != null && data.getData() != null) {
                Uri uri = data.getData();
                fileWorker.execute(() -> {
                    String id = null;
                    try { id = OverlayFonts.importFont(this, uri); } catch (Exception ignored) {}
                    final String imported = id;
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (imported != null) callback.accept(imported);
                        else Toast.makeText(this, "Could not import TTF or OTF font (max 4 MB)", Toast.LENGTH_SHORT).show();
                    });
                });
            }
            return;
        }
        if (request == REQUEST_OVERLAY_ICON) {
            java.util.function.Consumer<String> callback = overlayIconResult;
            boolean background = overlayBackgroundImport;
            overlayIconResult = null;
            overlayBackgroundImport = false;
            if (callback != null && result == RESULT_OK && data != null && data.getData() != null) {
                Uri uri = data.getData();
                fileWorker.execute(() -> {
                    String encoded;
                    try {
                        encoded = background
                                ? OverlayIconImporter.readBackground(getContentResolver(), uri)
                                : OverlayIconImporter.read(getContentResolver(), uri);
                    } catch (Exception ex) {
                        encoded = null;
                    }
                    final String image = encoded;
                    runOnUiThread(() -> {
                        if (isFinishing() || isDestroyed()) return;
                        if (image == null) {
                            Toast.makeText(this, "Could not import image", Toast.LENGTH_SHORT).show();
                        } else {
                            callback.accept(image);
                        }
                    });
                });
            }
            return;
        }
        if (request == 45) {
            java.util.List<String> names = pendingZipFiles;
            pendingZipFiles = null;
            if (result == RESULT_OK && data != null && data.getData() != null) {
                // Never substitute all sessions if Android recreated the activity during a group export.
                if (names == null) Toast.makeText(this, "Select the sessions and retry export",
                        Toast.LENGTH_LONG).show();
                else writeAllSessionsZip(data.getData(), names);
            }
            return;
        }

        if (request == 44 && result == RESULT_OK
                && data != null && data.getData() != null) {
            importFromUri(data.getData());
            return;
        }

        if (request == 43 && result == RESULT_OK
                && data != null && data.getData() != null) {
            final Uri destination = data.getData();
            final String filename = pendingExportFile;
            pendingExportFile = null;

            fileWorker.execute(() -> {
                String message;
                boolean success;
                try {
                    SessionFileManager.copySessionToUri(
                            getContentResolver(),
                            destination,
                            getFilesDir(),
                            filename);
                    message = "Session exported successfully!";
                    success = true;
                } catch (Exception e) {
                    message = "Export failed: " + e.getMessage();
                    success = false;
                }

                final String resultMessage = message;
                final boolean exportSucceeded = success;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(this, resultMessage,
                                    exportSucceeded ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG)
                            .show();
                });
            });
            return;
        }

        if (request == 42 && result == RESULT_OK && data != null
                && data.getData() != null) {
            final Uri destination = data.getData();
            final String exportCsv = buildCsv(makeSummary());

            fileWorker.execute(() -> {
                boolean exported = false;
                try (OutputStream output =
                             getContentResolver().openOutputStream(destination)) {
                    if (output == null) {
                        throw new java.io.IOException("Could not open destination.");
                    }
                    output.write(exportCsv.getBytes(StandardCharsets.UTF_8));
                    exported = true;
                } catch (Exception ignored) {
                    exported = false;
                }

                final boolean exportSucceeded = exported;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(this,
                                    exportSucceeded ? "CSV exported" : "Export failed",
                                    exportSucceeded ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG)
                            .show();
                });
            });
        }
    }

    @Override
    public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= 10) {
            OverlayIconImporter.trimRenderCache();
            FrameInteriorMask.trimCache();
        }
    }

    @Override
    protected void onDestroy() {
        sessionController.benchmark.cancel();
        if (sessionsAdapter != null) sessionsAdapter.close();
        if (startupBatteryCalibration != null) startupBatteryCalibration.close();
        finishDeviceCheck(pendingDeviceCheck, false);
        stopHardwareProfileWatch();
        hardwareAccessEvents.close();
        hardwareProfileEvents.close();
        hardwareSampleEvents.close();
        if (android.os.Build.VERSION.SDK_INT >= 30 && wirelessAdbSetup != null) wirelessAdbSetup.destroy();
        if (aboutUpdateCard != null) aboutUpdateCard.destroy();
        overlayIconResult = null;
        shizukuController.unbindService();
        shizukuController.unregisterListeners();

        if (OverlayRecordingUiState.ownsAppRecording(running, overlaySessionUi)
                && !isChangingConfigurations()) {
            sessionController.finishHydra();
            // Keep what was recorded so far. The file worker finishes queued
            // saves during shutdown, so this still completes below.
            if (!samples.isEmpty()) {
                saveSession(makeSummary());
            }
            // This session lived in this activity's memory and is ending now.
            getSharedPreferences("session_state", MODE_PRIVATE).edit()
                    .putBoolean("recording", false)
                    .putString("owner", FloatingFpsService.SESSION_OWNER_NONE)
                    .apply();
        }

        running = false;
        samplingController.unregisterScreenReceiver();
        samplingController.stop();
        if (!overlayHandedOff) handoffOverlaySampling(true);
        worker.shutdownNow();
        // Drain queued session saves/deletes/exports instead of cancelling file work.
        fileWorker.shutdown();
        if (monitoringEngine != null) {
            final MonitoringEngine engine = monitoringEngine;
            ThermalStatusReader.release(engine);
            engine.stopFpsLoop();
            Thread cleanup = new Thread(engine::closeRootShell,
                    "OnyxRootShellCleanup");
            cleanup.setDaemon(true);
            cleanup.start();
        }
        try {
            unregisterReceiver(overlayToggleReceiver);
        } catch (IllegalArgumentException ignored) {
        }

        super.onDestroy();
    }
}
