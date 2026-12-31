package com.onyx.perfmonitor;

import android.graphics.Color;
import android.graphics.Typeface;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

final class SettingsContentBuilder {
    private final MainActivity activity;
    private LinearLayout overlayColors;
    SettingsContentBuilder(MainActivity activity) {
        this.activity = activity;
    }

    void build(ScrollView settingsPage) {
        LinearLayout content =
                (LinearLayout) settingsPage.getChildAt(0);
        content.removeViewAt(0);
        LinearLayout settingsHeader = activity.tabHeader(R.drawable.ic_nav_settings, "SETTINGS");

        activity.add(content, settingsHeader, 0, 12);

        AppAppearanceSettingsBuilder appearance = new AppAppearanceSettingsBuilder(activity);
        // Each group contains independent, consistently styled panels.
        LinearLayout backgroundCard = appearance.panel();

        addInfoSectionHeader(backgroundCard, "BACKGROUND ACTIVITY",
                "Allow ONYX to keep monitoring when you're using other apps. "
                        + "For better reliability, set ONYX battery usage to Unrestricted.",
                false);

        ActionButton batterySettingsButton =
                new ActionButton(activity, R.drawable.ic_battery_settings, "Open Battery Settings");

        batterySettingsButton.setOnClickListener(v -> {
            Intent intent = new Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + activity.getPackageName())
            );
            activity.startActivity(intent);
        });

        activity.add(backgroundCard, batterySettingsButton, 0, 0);

        // DEVICE CHECK CARD
        LinearLayout checkCard = appearance.panel();

        addInfoSectionHeader(checkCard, "DEVICE CHECK",
                "Scan this device to see which metrics ONYX can actually read. "
                        + "Availability depends on your ROM, kernel and access mode.",
                false);

        // Terminal-style panel: monospace, near-black, subtle border.
        LinearLayout checkResults = new LinearLayout(activity);
        checkResults.setOrientation(LinearLayout.VERTICAL);
        checkResults.setPadding(
                activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10));

        android.graphics.drawable.GradientDrawable terminalBg =
                new android.graphics.drawable.GradientDrawable();
        terminalBg.setColor(activity.isMinimalUi() ? AppUiStyle.minimalBg(activity) : activity.isMaterialUi() ? AppUiStyle.BACKGROUND : Color.rgb(8, 11, 15));
        terminalBg.setCornerRadius(activity.dp(activity.isMaterialUi() ? 18 : 10));
        terminalBg.setStroke(activity.dp(1), activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : activity.isMaterialUi() ? AppUiStyle.OUTLINE : Color.rgb(38, 46, 58));
        checkResults.setBackground(terminalBg);
        checkResults.setVisibility(View.GONE);

        ActionButton checkButton =
                new ActionButton(activity, R.drawable.ic_shield_check, "Check This Device");

        checkButton.setOnClickListener(v -> {
            checkButton.setText("Checking…");
            checkButton.setEnabled(false);
            checkResults.removeAllViews();
            checkResults.setVisibility(View.GONE);

            activity.checkDeviceCapabilities(rows -> {
                if (activity.isFinishing()) return;

                checkButton.setText("Check This Device");
                checkButton.setEnabled(true);
                checkResults.setVisibility(View.VISIBLE);

                int tick = Color.rgb(120, 230, 170);
                int dash = activity.isMinimalUi() ? (AppUiStyle.foreground(activity) == Color.BLACK ? 0xff858585 : AppUiStyle.minimalMuted(activity)) : Color.rgb(105, 118, 135);
                int supportedLabel = AppUiStyle.foreground(activity);
                int mutedLabel = activity.isMinimalUi() ? (AppUiStyle.foreground(activity) == Color.BLACK ? 0xff858585 : AppUiStyle.minimalMuted(activity)) : Color.rgb(145, 158, 175);
                int dot = Color.rgb(230, 190, 110);

                // Legend: one row, three fixed-width cells. Text that does not
                // fit wraps inside its own cell instead of pushing the next
                // entry out of place.
                String[] legendMarks = {"✓", "●", "–"};
                String[] legendLabels = {"supported", "not tested", "not available"};
                int[] legendColors = {tick, dot, dash};

                LinearLayout legendRow = new LinearLayout(activity);
                legendRow.setOrientation(LinearLayout.HORIZONTAL);
                legendRow.setGravity(Gravity.TOP);

                for (int i = 0; i < legendMarks.length; i++) {
                    LinearLayout cell = new LinearLayout(activity);
                    cell.setOrientation(LinearLayout.HORIZONTAL);
                    cell.setGravity(Gravity.TOP);

                    TextView markView = new TextView(activity);
                    markView.setText(legendMarks[i]);
                    markView.setTextSize(11);
                    markView.setTextColor(legendColors[i]);
                    markView.setTypeface(android.graphics.Typeface.MONOSPACE);
                    cell.addView(markView, new LinearLayout.LayoutParams(
                            activity.dp(14), LinearLayout.LayoutParams.WRAP_CONTENT));

                    TextView labelView = new TextView(activity);
                    labelView.setText(legendLabels[i]);
                    labelView.setTextSize(11);
                    labelView.setTextColor(mutedLabel);
                    labelView.setTypeface(android.graphics.Typeface.MONOSPACE);
                    cell.addView(labelView, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT));

                    // Marks and short labels size to content; the last cell takes
                    // the remaining width so entries never crowd each other on a
                    // screen that is wide enough to fit them unwrapped.
                    LinearLayout.LayoutParams cellParams =
                            new LinearLayout.LayoutParams(
                                    i == legendMarks.length - 1
                                            ? 0
                                            : LinearLayout.LayoutParams.WRAP_CONTENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    i == legendMarks.length - 1 ? 1f : 0f);
                    cellParams.rightMargin = i == legendMarks.length - 1
                            ? 0 : activity.dp(12);
                    legendRow.addView(cell, cellParams);
                }

                checkResults.addView(legendRow, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));

                // Thin separator under the legend.
                LinearLayout.LayoutParams ruleParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, activity.dp(1));
                ruleParams.topMargin = activity.dp(6);
                ruleParams.bottomMargin = activity.dp(6);
                View legendRule = new View(activity);
                legendRule.setBackgroundColor(Color.rgb(38, 46, 58));
                checkResults.addView(legendRule, ruleParams);

                for (DeviceCapabilityCheck.Row row : rows) {
                    String mark;
                    int markColor;
                    int labelColor;

                    if (row.state == DeviceCapabilityCheck.AVAILABLE) {
                        mark = "✓";
                        markColor = tick;
                        labelColor = supportedLabel;
                    } else if (row.state == DeviceCapabilityCheck.UNTESTED) {
                        mark = "●";
                        markColor = dot;
                        labelColor = mutedLabel;
                    } else {
                        mark = "–";
                        markColor = dash;
                        labelColor = mutedLabel;
                    }

                    // Give labels the available width and keep status marks aligned.
                    // Long labels may wrap on narrow screens.
                    LinearLayout lineRow = new LinearLayout(activity);
                    lineRow.setOrientation(LinearLayout.HORIZONTAL);
                    lineRow.setGravity(Gravity.CENTER_VERTICAL);
                    lineRow.setPadding(0, activity.dp(4), 0, activity.dp(4));

                    TextView name = new TextView(activity);
                    name.setText(row.label);
                    name.setTextSize(12);
                    name.setTextColor(labelColor);
                    name.setTypeface(android.graphics.Typeface.MONOSPACE);
                    name.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                    name.setSingleLine(false);
                    name.setPadding(activity.dp(8), 0, activity.dp(8), 0);
                    lineRow.addView(name, new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                    TextView markView = new TextView(activity);
                    markView.setText(mark);
                    markView.setTextSize(13);
                    markView.setTextColor(markColor);
                    markView.setGravity(Gravity.CENTER);
                    markView.setTypeface(android.graphics.Typeface.MONOSPACE);
                    lineRow.addView(markView, new LinearLayout.LayoutParams(
                            activity.dp(36), LinearLayout.LayoutParams.WRAP_CONTENT));

                    checkResults.addView(lineRow, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT));
                }

                // Explain the one state that isn't pass/fail.
                TextView hint = new TextView(activity);
                hint.setText("Frame pacing needs a game open — start a session "
                        + "in a game to confirm it. If Wireless ADB is reconnecting, "
                        + "retry the check once connected.");
                hint.setTextSize(11);
                hint.setTextColor(mutedLabel);
                hint.setPadding(0, activity.dp(8), 0, 0);
                checkResults.addView(hint);
            });
        });

        activity.add(checkCard, checkButton, 0, 0);
        LinearLayout.LayoutParams resultsParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        resultsParams.topMargin = activity.dp(10);
        checkCard.addView(checkResults, resultsParams);
        LinearLayout pathCard = appearance.panel();
        addHardwarePathScan(pathCard);
        LinearLayout diagnosticCard = appearance.panel();
        addInfoSectionHeader(diagnosticCard, "HARDWARE DIAGNOSTICS",
                "Generate a read-only CPU/GPU/battery compatibility report with raw sensor values, "
                        + "frequency tables and parser results. Review the report before sharing it "
                        + "with the developer. This does not change the active hardware profile.", false);
        diagnosticCard.addView(new HardwareDiagnosticsSettings(activity).build());

        LinearLayout batteryUnitsCard = appearance.panel();
        addInfoSectionHeader(batteryUnitsCard, "BATTERY CURRENT UNITS",
                "Automatic checks BatteryManager from app launch and sysfs when access is ready, even during setup. "
                        + "If battery wattage is unusually high or low, try resetting automatic calibration "
                        + "or select Microamps (µA) or Milliamps (mA) manually. "
                        + "This changes current and power, not voltage. Invalid readings may be unavailable.", false);
        addBatteryUnitChoice(batteryUnitsCard, "BatteryManager", BatteryCurrent.API_UNIT);
        addBatteryUnitChoice(batteryUnitsCard, "Sysfs", BatteryCurrent.SYSFS_UNIT);
        ActionButton resetBatteryUnits = new ActionButton(activity, R.drawable.ic_sensor_reset,
                "Reset Automatic Calibration");
        activity.add(batteryUnitsCard, resetBatteryUnits, 0, 8);
        resetBatteryUnits.setOnClickListener(v -> activity.showDarkDialog(
                activity.darkDialogBuilder()
                        .setTitle("Reset automatic calibration?")
                        .setMessage("ONYX will forget both detected units and learn them again during monitoring. Manual unit selections will not change.")
                        .setPositiveButton("Reset", (dialog, which) -> {
                            BatteryCurrent.clearAutomaticCalibration(BatteryCurrent.getPreferences(activity));
                            activity.wakeSampler();
                            Toast.makeText(activity, "Automatic calibration reset", Toast.LENGTH_SHORT).show();
                        })
                        .setNegativeButton("Cancel", null), false));

        LinearLayout displayDiagnosticCard = appearance.panel();
        addInfoSectionHeader(displayDiagnosticCard, "DISPLAY DIAGNOSTICS",
                "Inspect detected displays, overlay placement and recent attachment errors. "
                        + "Useful for Samsung DeX and other external-display compatibility reports.", false);
        displayDiagnosticCard.addView(DisplayDiagnostics.build(activity));

        LinearLayout compatibilityCard = appearance.panel();
        LinearLayout compatibilityHeader = appearance.sectionHeading("Monitoring compatibility", R.drawable.ic_shield_check);
        TextView compatibilityInfo = createInfoIcon(activity, "Monitoring compatibility", "");
        compatibilityInfo.setOnClickListener(v -> showCompatibilityGuide());
        compatibilityHeader.addView(compatibilityInfo, infoIconParams(activity));
        activity.add(compatibilityCard, compatibilityHeader, 0, 8);
        SettingsToggle binderFps = new SettingsToggle(activity);
        binderFps.setText("Direct Binder FPS transport");
        binderFps.setTextColor(AppUiStyle.foreground(activity));
        binderFps.setTextSize(12);
        binderFps.setGravity(Gravity.CENTER_VERTICAL);
        activity.styleToggle(binderFps);
        binderFps.setChecked(activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean(ExperimentalLatencyTransport.PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED));
        binderFps.setOnCheckedChangeListener((button, enabled) ->
                activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                        .edit().putBoolean(ExperimentalLatencyTransport.PREF, enabled).apply());
        activity.add(compatibilityCard, binderFps, 0, 0);

        SettingsToggle binderForeground = new SettingsToggle(activity);
        binderForeground.setText("Direct Binder foreground lookup");
        binderForeground.setTextColor(AppUiStyle.foreground(activity));
        binderForeground.setTextSize(12);
        binderForeground.setGravity(Gravity.CENTER_VERTICAL);
        activity.styleToggle(binderForeground);
        binderForeground.setChecked(activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean(ExperimentalForegroundTransport.PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED));
        binderForeground.setOnCheckedChangeListener((button, enabled) ->
                activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                        .edit().putBoolean(ExperimentalForegroundTransport.PREF, enabled).apply());
        activity.add(compatibilityCard, binderForeground, 0, 0);

        SettingsToggle structuredForeground = new SettingsToggle(activity);
        structuredForeground.setText("Structured foreground lookup");
        structuredForeground.setTextColor(AppUiStyle.foreground(activity));
        structuredForeground.setTextSize(12);
        structuredForeground.setGravity(Gravity.CENTER_VERTICAL);
        activity.styleToggle(structuredForeground);
        structuredForeground.setChecked(activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean(StructuredForegroundQuery.PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED));
        structuredForeground.setOnCheckedChangeListener((button, enabled) ->
                {
                    activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                            .edit().putBoolean(StructuredForegroundQuery.PREF, enabled).apply();
                    OverlayProfileStore.syncAutomation(activity);
                });
        activity.add(compatibilityCard, structuredForeground, 0, 0);

        SettingsToggle taskListener = new SettingsToggle(activity);
        taskListener.setText("Task change listener");
        taskListener.setTextColor(AppUiStyle.foreground(activity));
        taskListener.setTextSize(12);
        taskListener.setGravity(Gravity.CENTER_VERTICAL);
        activity.styleToggle(taskListener);
        taskListener.setChecked(activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean(StructuredForegroundQuery.EVENT_PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED));
        taskListener.setOnCheckedChangeListener((button, enabled) ->
                {
                    activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                            .edit().putBoolean(StructuredForegroundQuery.EVENT_PREF, enabled).apply();
                    OverlayProfileStore.syncAutomation(activity);
                });
        activity.add(compatibilityCard, taskListener, 0, 0);

        SettingsToggle eagerForeground = new SettingsToggle(activity);
        eagerForeground.setText("Eager foreground refresh");
        eagerForeground.setTextColor(AppUiStyle.foreground(activity));
        eagerForeground.setTextSize(12);
        eagerForeground.setGravity(Gravity.CENTER_VERTICAL);
        activity.styleToggle(eagerForeground);
        eagerForeground.setChecked(activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean(StructuredForegroundQuery.EAGER_PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED));
        eagerForeground.setOnCheckedChangeListener((button, enabled) ->
                {
                    activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                            .edit().putBoolean(StructuredForegroundQuery.EAGER_PREF, enabled).apply();
                    OverlayProfileStore.syncAutomation(activity);
                });
        activity.add(compatibilityCard, eagerForeground, 0, 0);

        SettingsToggle performanceTiming = new SettingsToggle(activity);
        performanceTiming.setText("Performance timing logs (diagnostics)");
        performanceTiming.setTextColor(AppUiStyle.foreground(activity));
        performanceTiming.setTextSize(12);
        performanceTiming.setGravity(Gravity.CENTER_VERTICAL);
        activity.styleToggle(performanceTiming);
        performanceTiming.setChecked(activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean(PerformanceTimings.PREF, false));
        performanceTiming.setOnCheckedChangeListener((button, enabled) ->
                activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                        .edit().putBoolean(PerformanceTimings.PREF, enabled).apply());
        activity.add(compatibilityCard, performanceTiming, 0, 0);

        addRowDividers(compatibilityCard);
        View appAppearanceCard = appearance.build();

        // Keep the legacy palette independent of app appearance and motion.
        LinearLayout overlayAppearanceCard = new LinearLayout(activity);
        overlayAppearanceCard.setOrientation(LinearLayout.VERTICAL);
        LinearLayout palettePanel = appearance.panel();
        LinearLayout paletteHeader = appearance.sectionHeading("Overlay colors", R.drawable.ic_profile_classic);
        paletteHeader.addView(createInfoIcon(activity, "Overlay colors",
                "These colors apply to Classic and Strip. Custom layout colors and background opacity "
                        + "are edited in Overlay Builder. Background opacity can also be overridden in Floating Overlay settings."), infoIconParams(activity));
        activity.add(palettePanel, paletteHeader, 0, 4);
        activity.add(palettePanel, activity.text("Customize the Classic and Strip overlays.",
                11, false, activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity)
                        : activity.isMaterialUi() ? AppUiStyle.MUTED : 0xff9baec2), 0, 6);

        activity.overlayColorRefreshers.clear();
        CustomOverlayStore.preserveReferencedLayouts(activity, activity.getPrefs());
        for (int style : CustomOverlayStore.savedStyles(activity.getPrefs())) {
            CustomOverlayStore.load(activity.getPrefs(), style);
        }
        overlayColors = new LinearLayout(activity);
        overlayColors.setOrientation(LinearLayout.VERTICAL);
        palettePanel.addView(overlayColors);
        OverlayColorRowBuilder colors = new OverlayColorRowBuilder(activity);
        colors.addDropdown(overlayColors, "Accent color", "overlay_accent_color",
                Color.rgb(69, 168, 245), "Custom Accent Color");
        overlayColors.addView(rowDivider(), rowDividerParams());
        colors.addDropdown(overlayColors, "Text color", "overlay_text_color",
                Color.WHITE, "Custom Text Color");
        overlayColors.addView(rowDivider(), rowDividerParams());
        colors.addDropdown(overlayColors, "Background color", "overlay_background_color",
                Color.rgb(20, 25, 32), "Custom Background Color");
        activity.add(overlayAppearanceCard, palettePanel, 0, 10);

        // App motion remains available even when using a custom overlay.
        if (!activity.isMinimalUi()) {
            LinearLayout motionPanel = appearance.panel();
            motionPanel.addView(appearance.buildMotionRow());
            activity.add(overlayAppearanceCard, motionPanel, 0, 0);
        }

        // ANALYSIS DISPLAY OPTIONS
        LinearLayout analysisDisplayCard = appearance.panel();

        addInfoSectionHeader(analysisDisplayCard, "ANALYSIS DISPLAY",
                "Choose which visual indicators appear in Session Analysis and Comparison. "
                        + "Efficiency and metadata visibility do not affect recorded data. "
                         + "Turning off thermal throttling also stops saving thermal status to new sessions.",
                false);

        SettingsToggle showThermalThrottling =
                new SettingsToggle(activity);
        showThermalThrottling.setText("Show thermal throttling");
        showThermalThrottling.setTextColor(AppUiStyle.foreground(activity));
        showThermalThrottling.setTextSize(12);
        showThermalThrottling.setGravity(Gravity.CENTER_VERTICAL);
        activity.styleToggle(showThermalThrottling);
        showThermalThrottling.setChecked(activity.getSharedPreferences(
                        "app_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean("show_thermal_throttling", true));
        showThermalThrottling.setOnCheckedChangeListener((button, enabled) ->
                activity.getSharedPreferences(
                                "app_settings", android.content.Context.MODE_PRIVATE)
                        .edit().putBoolean("show_thermal_throttling", enabled).apply());
        activity.add(analysisDisplayCard, showThermalThrottling, 0, 0);
        addAnalysisVisibility(analysisDisplayCard, "Show frametime graph", AnalysisDisplayPreferences.FRAMES);
        addAnalysisVisibility(analysisDisplayCard, "Show performance efficiency", AnalysisDisplayPreferences.EFFICIENCY);
        addAnalysisVisibility(analysisDisplayCard, "Show advanced session metadata", AnalysisDisplayPreferences.METADATA);

        // DATA COLLECTION OPTIONS
        addRowDividers(analysisDisplayCard);
        LinearLayout dataCollectionCard = new LinearLayout(activity);
        dataCollectionCard.setOrientation(LinearLayout.VERTICAL);

        addInfoSectionHeader(dataCollectionCard, "DATA COLLECTION",
                "Choose exactly which metrics are saved to session files and shown in Session Analysis and Session Comparison. "
                        + "Disabled metrics are not stored or collected for recording. Existing sessions are unchanged. SoC temperature uses a dedicated sensor when available, otherwise an estimated CPU/GPU hotspot.\n\n"
                        + "Frame pacing needs SurfaceFlinger frame timestamps, which most games provide. "
                        + "Without them FPS still works, but frame time, hitches and jank are unavailable.");

        addDataCollectionCategory(dataCollectionCard, "FPS & FRAME PACING",
                new String[][]{
                        {"FPS", SessionDataPreferences.FPS_VALUE},
                        {"Frame pacing & individual frame times", SessionDataPreferences.FRAME_PACING}
                }, SessionDataPreferences.FPS);
        addDataCollectionSpacer(dataCollectionCard);

        addDataCollectionCategory(dataCollectionCard, "BATTERY & POWER",
                new String[][]{
                        {"Level (%)", SessionDataPreferences.BATTERY_LEVEL},
                        {"Current", SessionDataPreferences.BATTERY_CURRENT},
                        {"Voltage", SessionDataPreferences.BATTERY_VOLTAGE},
                        {"Power", SessionDataPreferences.BATTERY_POWER},
                        {"Drain rate", SessionDataPreferences.BATTERY_DRAIN},
                        {"Temperature", SessionDataPreferences.BATTERY_TEMP}
                }, SessionDataPreferences.BATTERY);
        addDataCollectionSpacer(dataCollectionCard);

        addDataCollectionCategory(dataCollectionCard, "CPU",
                new String[][]{
                        {"Usage", SessionDataPreferences.CPU_USAGE},
                        {"Temperature", SessionDataPreferences.CPU_TEMP},
                        {"Frequency", SessionDataPreferences.CPU_FREQUENCY}
                }, SessionDataPreferences.CPU);
        addDataCollectionSpacer(dataCollectionCard);

        addDataCollectionCategory(dataCollectionCard, "GPU",
                new String[][]{
                        {"Usage", SessionDataPreferences.GPU_USAGE},
                        {"Temperature", SessionDataPreferences.GPU_TEMP},
                        {"Frequency", SessionDataPreferences.GPU_FREQUENCY}
                }, SessionDataPreferences.GPU);
        addDataCollectionSpacer(dataCollectionCard);

        addDataCollectionCategory(dataCollectionCard, "SoC",
                new String[][]{{"Temperature", SessionDataPreferences.SOC_TEMP}}, SessionDataPreferences.SOC_TEMP);
        addDataCollectionSpacer(dataCollectionCard);

        addDataCollectionCategory(dataCollectionCard, "RAM",
                new String[][]{
                        {"Usage", SessionDataPreferences.RAM_USAGE}
                }, SessionDataPreferences.RAM);

        // ---- Collapsible groups ----
        final String[] overlayKeys = {
                "show_fps", "show_temperature", "show_frame_time_graph",
                "show_cpu", "show_cpu_freq", "show_gpu", "show_gpu_freq", "show_ram"};

        if (activity.overlaySettingsCard != null) {
            LinearLayout overlayCard = activity.overlaySettingsCard;
            // The group header already says "Floating overlay", so drop the
            // card's own heading.
            if (overlayCard.getChildCount() > 0
                    && overlayCard.getChildAt(0) instanceof TextView
                    && !(overlayCard.getChildAt(0) instanceof android.widget.CompoundButton)) {
                overlayCard.removeViewAt(0);
            }
            LinearLayout metricRows = overlayMetricRows();
            if (metricRows != null) addRowDividers(metricRows);
        }

        addGroup(content, "appearance", "APPEARANCE", true,
                () -> {
                    String accent = activity.isMinimalUi() ? (AppUiStyle.lightSelected(activity) ? "Light mode" : "Dark mode") : AppAppearanceSettingsBuilder.accentName(activity.getAppAccentColor()) + " accent";
                    boolean anim = activity.getSharedPreferences(
                                    "app_settings", android.content.Context.MODE_PRIVATE)
                            .getBoolean("allow_animations", true);
                    return AppUiStyle.label(AppUiStyle.selected(activity)) + " · " + accent + (activity.isMinimalUi() ? "" : " · animations " + (anim ? "on" : "off"));
                },
                appAppearanceCard, overlayAppearanceCard);

        if (activity.overlaySettingsCard != null) {
            addGroup(content, "overlay", "FLOATING OVERLAY", false,
                    () -> {
                        int style = activity.getPrefs().getInt("overlay_style", 0);
                        if (CustomOverlayLayout.isCustom(style)) {
                            return "Custom · " + CustomOverlayStore.styleName(activity.getPrefs(), style);
                        }
                        int on = 0;
                        for (String k : overlayKeys) {
                            if (activity.getPrefs().getBoolean(k, true)) on++;
                        }
                        return on + " of " + overlayKeys.length + " items shown";
                    },
                    activity.overlaySettingsCard);
        }

        LinearLayout pollingCard = appearance.panel();
        addInfoSectionHeader(pollingCard, "OVERLAY POLLING",
                "Choose an interval for selected live metrics. Other sensors and recording rows keep their normal schedule. "
                + "Faster reads use more power. Frame capture and the graph limit the FPS interval to 500 ms to protect timestamps.", false);
        android.content.SharedPreferences pollPrefs = activity.getSharedPreferences("app_settings", 0);
        SettingsToggle enabled = pollingToggle("Custom polling");
        enabled.setChecked(pollPrefs.getBoolean(OverlayPolling.ENABLED, false));
        activity.add(pollingCard, enabled, 0, 0);
        LinearLayout choices = new LinearLayout(activity);
        choices.setOrientation(LinearLayout.VERTICAL);
        android.widget.RadioGroup rates = new android.widget.RadioGroup(activity);
        rates.setOrientation(LinearLayout.VERTICAL);
        int chosen = OverlayPolling.interval(pollPrefs.getInt(OverlayPolling.INTERVAL, 500));
        for (int rate : new int[]{250, 500, 1000, 2000}) {
            android.widget.RadioButton item = new android.widget.RadioButton(activity);
            item.setId(View.generateViewId());
            item.setText(rate < 1000 ? rate + " ms" : (rate / 1000) + " s");
            item.setTextSize(12);
            item.setTextColor(AppUiStyle.foreground(activity));
            item.setButtonTintList(android.content.res.ColorStateList.valueOf(activity.getAppAccentColor()));
            item.setOnClickListener(v -> pollPrefs.edit().putInt(OverlayPolling.INTERVAL, rate).apply());
            rates.addView(item, new LinearLayout.LayoutParams(-1, -2));
            if (rate == chosen) rates.check(item.getId());
        }
        choices.addView(rates);
        String[] names = {"FPS & frametime", "CPU load", "CPU frequency", "GPU load", "GPU frequency", "RAM usage"};
        int[] flags = {MetricMask.FPS, MetricMask.CPU_USAGE, MetricMask.CPU_FREQUENCY, MetricMask.GPU_USAGE,
                MetricMask.GPU_FREQUENCY, MetricMask.RAM};
        for (int i = 0; i < flags.length; i++) {
            int bit = flags[i];
            SettingsToggle option = pollingToggle(names[i]);
            option.setChecked((pollPrefs.getInt(OverlayPolling.METRICS, 0) & bit) != 0);
            option.setOnCheckedChangeListener((button, on) -> {
                int bits = pollPrefs.getInt(OverlayPolling.METRICS, 0);
                pollPrefs.edit().putInt(OverlayPolling.METRICS, on ? bits | bit : bits & ~bit).apply();
            });
            activity.add(choices, option, 0, 0);
        }
        TextView reset = activity.text("Reset to defaults", 13, true, activity.getAppAccentColor());
        reset.setMinHeight(activity.dp(40));
        reset.setGravity(Gravity.CENTER_VERTICAL);
        reset.setOnClickListener(v -> {
            enabled.setChecked(false);
            for (int i = 1; i <= flags.length; i++) ((SettingsToggle) choices.getChildAt(i)).setChecked(false);
            rates.check(rates.getChildAt(1).getId());
            pollPrefs.edit().remove(OverlayPolling.METRICS).remove(OverlayPolling.INTERVAL).apply();
        });
        activity.add(choices, reset, 0, 0);
        activity.add(pollingCard, choices, 0, 0);
        choices.setVisibility(enabled.isChecked() ? View.VISIBLE : View.GONE);
        enabled.setOnCheckedChangeListener((v, on) -> {
            pollPrefs.edit().putBoolean(OverlayPolling.ENABLED, on).apply();
            choices.setVisibility(on ? View.VISIBLE : View.GONE);
        });
        addInfoSectionHeader(pollingCard, "FRAMETIME GRAPH",
                "The graph shows the slowest new frame in each update. The value normally shows the average. These options apply to all overlay styles.", false);
        SettingsToggle peak = pollingToggle("Show peak instead of average");
        peak.setChecked(activity.getPrefs().getBoolean(OverlayPolling.PEAK, false));
        peak.setOnCheckedChangeListener((v, on) ->
                activity.getPrefs().edit().putBoolean(OverlayPolling.PEAK, on).apply());
        activity.add(pollingCard, peak, 0, 0);
        SettingsToggle guide = pollingToggle("Show 16.7 ms guide (60 FPS)");
        guide.setChecked(activity.getPrefs().getBoolean(OverlayPolling.GUIDE, false));
        guide.setOnCheckedChangeListener((v, on) ->
                activity.getPrefs().edit().putBoolean(OverlayPolling.GUIDE, on).apply());
        activity.add(pollingCard, guide, 0, 0);
        addGroup(content, "polling", "SAMPLING & REFRESH RATE", false,
                () -> enabled.isChecked() && pollPrefs.getInt(OverlayPolling.METRICS, 0) != 0
                        ? OverlayPolling.interval(pollPrefs.getInt(OverlayPolling.INTERVAL, 500))
                            + " ms · selected metrics" : "Default intervals", pollingCard);

        OverlayProfilesSettingsBuilder profiles = new OverlayProfilesSettingsBuilder(activity);
        addGroup(content, "overlay_profiles", "PER-APP OVERLAY PROFILES", false,
                () -> OverlayProfileStore.count(activity) + " configured apps",
                profiles.build());

        addGroup(content, "data", "DATA AND ANALYSIS", false,
                () -> {
                    int on = 0;
                    for (String[] m : metricOptions) {
                        if (metricEnabled(m[0], m[1])) on++;
                    }
                    return on + " of " + metricOptions.size() + " metrics collected";
                },
                dataCollectionCard, keepPanel(analysisDisplayCard));

        addGroup(content, "backup", "BACKUP & RESTORE", false,
                () -> "Export or restore your ONYX configuration",
                AppBackupSettings.build(activity));

        LinearLayout fpsDiagnosticCard = appearance.panel();
        addInfoSectionHeader(fpsDiagnosticCard, "FPS DIAGNOSTICS",
                "Read-only display-specific FPS investigation for Samsung DeX and other displays. "
                        + "Keep a game running on the selected display and review the report before sharing.", false);
        fpsDiagnosticCard.addView(FpsDiagnosticsSettings.build(activity));

        LinearLayout allDiagnosticsHeader = new LinearLayout(activity);
        allDiagnosticsHeader.setOrientation(LinearLayout.VERTICAL);
        activity.add(allDiagnosticsHeader, appearance.sectionHeading("Diagnostics", R.drawable.ic_diagnostic_report), 0, 0);
        addGroup(content, "advanced", "ADVANCED", false,
                () -> "Device check · Background activity · Hardware · Diagnostics",
                keepPanel(checkCard), keepPanel(backgroundCard), keepPanel(batteryUnitsCard), keepPanel(pathCard),
                keepPanel(compatibilityCard), keepPanel(diagnosticCard), allDiagnosticsHeader,
                keepPanel(displayDiagnosticCard), keepPanel(fpsDiagnosticCard));
    }

    private void addBatteryUnitChoice(LinearLayout panel, String label, String key) {
        android.content.SharedPreferences prefs = BatteryCurrent.getPreferences(activity);
        String detectedKey = BatteryCurrent.API_UNIT.equals(key)
                ? BatteryCurrent.API_DETECTED : BatteryCurrent.SYSFS_DETECTED;
        ActionButton choice = new ActionButton(activity, R.drawable.ic_metric_battery,
                label + ": " + BatteryCurrent.unitLabel(BatteryCurrent.selectedUnit(prefs, key)));
        activity.add(panel, choice, 0, 4);
        TextView status = new TextView(activity);
        status.setTextSize(11);
        status.setTextColor(AppUiStyle.foreground(activity));
        status.setPadding(activity.dp(4), 0, activity.dp(4), activity.dp(8));
        panel.addView(status, new LinearLayout.LayoutParams(-1, -2));
        Runnable refresh = () -> {
            int selected = BatteryCurrent.selectedUnit(prefs, key);
            int detected = BatteryCurrent.selectedUnit(prefs, detectedKey);
            choice.setText(label + ": " + BatteryCurrent.unitLabel(selected));
            status.setText(selected != BatteryCurrent.AUTO
                    ? "Saved manual unit: " + BatteryCurrent.unitLabel(selected)
                    : detected == BatteryCurrent.AUTO ? "Saved automatic unit: Not confirmed yet"
                    : "Saved automatic unit: " + BatteryCurrent.unitLabel(detected)
                        + (BatteryCurrent.powerInferred(prefs,detectedKey) ? " · Power detected" : " · Calibrated"));
        };
        android.content.SharedPreferences.OnSharedPreferenceChangeListener listener =
                (changed, changedKey) -> {
                    if (changedKey == null || key.equals(changedKey) || detectedKey.equals(changedKey)
                            || BatteryCurrent.inferenceKey(detectedKey).equals(changedKey)) {
                        activity.runOnUiThread(refresh);
                    }
                };
        status.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                prefs.registerOnSharedPreferenceChangeListener(listener);
                refresh.run();
            }
            @Override public void onViewDetachedFromWindow(View v) {
                prefs.unregisterOnSharedPreferenceChangeListener(listener);
            }
        });
        if (status.isAttachedToWindow()) prefs.registerOnSharedPreferenceChangeListener(listener);
        refresh.run();
        final int[] values = {BatteryCurrent.AUTO, BatteryCurrent.UA, BatteryCurrent.MA};
        final String[] labels = {"Automatic", "Microamps (µA)", "Milliamps (mA)"};
        choice.setOnClickListener(v -> {
            int value = BatteryCurrent.selectedUnit(prefs, key);
            int selected = value == BatteryCurrent.UA ? 1 : value == BatteryCurrent.MA ? 2 : 0;
            activity.showDarkDialog(activity.darkDialogBuilder()
                    .setTitle(label + " current unit")
                    .setSingleChoiceItems(labels, selected, (dialog, which) -> {
                        prefs.edit().putInt(key, values[which]).apply();
                        refresh.run();
                        dialog.dismiss();
                        activity.wakeSampler();
                    })
                    .setNegativeButton("Cancel", null), false);
        });
    }

    private SettingsToggle pollingToggle(String label) {
        SettingsToggle toggle = new SettingsToggle(activity);
        toggle.setText(label);
        toggle.setTextColor(AppUiStyle.foreground(activity));
        toggle.setTextSize(12);
        toggle.setGravity(Gravity.CENTER_VERTICAL);
        activity.styleToggle(toggle);
        return toggle;
    }

    private void addAnalysisVisibility(LinearLayout parent, String label, String key) {
        SettingsToggle box = new SettingsToggle(activity);
        box.setText(label);
        box.setTextColor(AppUiStyle.foreground(activity));
        box.setTextSize(12);
        box.setGravity(Gravity.CENTER_VERTICAL);
        activity.styleToggle(box);
        box.setChecked(AnalysisDisplayPreferences.visible(activity, key));
        box.setOnCheckedChangeListener((button, enabled) ->
                activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                        .edit().putBoolean(key, enabled).apply());
        activity.add(parent, box, 0, 0);
    }

    // addGroup flattens legacy section wrappers. A plain wrapper preserves
    // the new panel's inner background and padding.
    private LinearLayout keepPanel(View panel) {
        LinearLayout wrapper = new LinearLayout(activity);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.addView(panel, new LinearLayout.LayoutParams(-1, -2));
        return wrapper;
    }

    private int groupIcon(String id) {
        switch (id) {
            case "appearance": return R.drawable.ic_builder_palette;
            case "overlay": return R.drawable.ic_profile_classic;
            case "polling": return R.drawable.ic_builder_clock;
            case "overlay_profiles": return R.drawable.ic_profile_add;
            case "data": return R.drawable.ic_compare_charts;
            case "backup": return R.drawable.ic_backup_export;
            default: return R.drawable.ic_nav_settings;
        }
    }

    private int sectionIcon(String title) {
        switch (title) {
            case "BACKGROUND ACTIVITY": return R.drawable.ic_battery_settings;
            case "DEVICE CHECK": return R.drawable.ic_shield_check;
            case "HARDWARE PATH SCAN": return R.drawable.ic_sensor_prune;
            case "HARDWARE DIAGNOSTICS": return R.drawable.ic_diagnostic_report;
            case "DATA COLLECTION": return R.drawable.ic_compare_stats;
            case "ANALYSIS DISPLAY": return R.drawable.ic_compare_charts;
            case "FPS & FRAME PACING": return R.drawable.ic_metric_fps;
            case "BATTERY CURRENT UNITS":
            case "BATTERY & POWER": return R.drawable.ic_metric_battery;
            case "CPU": return R.drawable.ic_metric_cpu;
            case "GPU": return R.drawable.ic_metric_gpu;
            case "SoC": return R.drawable.ic_metric_temp;
            case "RAM": return R.drawable.ic_metric_ram;
            default: return R.drawable.ic_builder_info;
        }
    }

    private String readableHeading(String title) {
        if ("CPU".equals(title) || "GPU".equals(title) || "RAM".equals(title)) return title;
        if ("FPS & FRAME PACING".equals(title)) return "FPS & frame pacing";
        String lower = title.toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
    }

    // Collapsible card: tappable header (title, chevron, and a one-line summary
    // while collapsed) over a body that holds the given sections.
    private void addGroup(LinearLayout content, String id, String title,
                          boolean defaultOpen,
                          java.util.function.Supplier<String> summary,
                          View... sections) {
        LinearLayout group = new LinearLayout(activity);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setBackground(activity.cardBg(activity.isMaterialUi() ? 24 : 16));
        group.setPadding(activity.dp(16), activity.dp(14), activity.dp(16), activity.dp(14));

        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(activity.dp(activity.isMaterialUi() ? 52 : 40));

        LinearLayout titles = new LinearLayout(activity);
        titles.setOrientation(LinearLayout.VERTICAL);
        if (activity.isMaterialUi()) {
            android.widget.ImageView icon = new android.widget.ImageView(activity);
            icon.setImageResource(groupIcon(id));
            icon.setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(8));
            Runnable refreshIcon = () -> {
                int accent = activity.getAppAccentColor();
                icon.setColorFilter(accent);
                icon.setBackground(AppUiStyle.solid(AppUiStyle.accentContainer(accent), activity.dp(14)));
            };
            activity.appAccentRefreshers.add(refreshIcon);
            refreshIcon.run();
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(activity.dp(38), activity.dp(38));
            iconParams.setMarginEnd(activity.dp(10));
            header.addView(icon, iconParams);
        }
        if (activity.isMaterialUi()) {
            String displayTitle = title.toLowerCase(java.util.Locale.ROOT);
            displayTitle = Character.toUpperCase(displayTitle.charAt(0)) + displayTitle.substring(1);
            titles.addView(activity.text(displayTitle, 16, true, Color.WHITE));
        } else {
            titles.addView(activity.section(title));
        }
        TextView summaryView = activity.text("", activity.isMaterialUi() ? 12 : 11, false,
                activity.isMaterialUi() ? AppUiStyle.MUTED : Color.rgb(145, 158, 175));
        summaryView.setPadding(0, activity.dp(3), 0, 0);
        titles.addView(summaryView);
        header.addView(titles, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        ChevronView chevron = new ChevronView(
                activity, activity.getResources().getDisplayMetrics().density);
        header.addView(chevron, new LinearLayout.LayoutParams(
                activity.dp(32), activity.dp(20)));
        group.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, activity.dp(12), 0, 0);
        for (int i = 0; i < sections.length; i++) {
            View section = sections[i];
            if (section instanceof LinearLayout) {
                LinearLayout card = (LinearLayout) section;
                card.setBackground(null);
                card.setElevation(0f);
                card.setPadding(0, 0, 0, 0);
            }
            if (i > 0 && (activity.isMaterialUi() || "appearance".equals(id)
                    || "advanced".equals(id) || "data".equals(id))) {
                View gap = new View(activity);
                body.addView(gap, new LinearLayout.LayoutParams(-1, activity.dp(10)));
            } else if (i > 0) {
                View prev = sections[i - 1];
                boolean afterRow = false;
                if (prev instanceof LinearLayout) {
                    LinearLayout prevCard = (LinearLayout) prev;
                    afterRow = prevCard.getChildCount() > 0
                            && prevCard.getChildAt(prevCard.getChildCount() - 1)
                            instanceof SettingsToggle;
                }
                View line = new View(activity);
                line.setBackgroundColor(activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : activity.isMaterialUi() ? AppUiStyle.OUTLINE : Color.rgb(43, 52, 65));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, activity.dp(1)));
                lp.setMargins(0, activity.dp(afterRow ? 0 : 12), 0, activity.dp(10));
                body.addView(line, lp);
            }
            body.addView(section, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        group.addView(body, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        final android.content.SharedPreferences sp = activity.getSharedPreferences(
                "app_settings", android.content.Context.MODE_PRIVATE);
        final String key = "settings_group_open_" + id;
        final boolean[] open = {sp.getBoolean(key, defaultOpen)};
        final Runnable refresh = () -> {
            body.setVisibility(open[0] ? View.VISIBLE : View.GONE);
            chevron.setOpen(open[0]);
            summaryView.setText(summary.get());
            summaryView.setVisibility(open[0] ? View.GONE : View.VISIBLE);
        };
        if (activity.isMaterialUi() || activity.isMinimalUi()) {
            header.setFocusable(true);
            android.graphics.drawable.GradientDrawable mask = AppUiStyle.solid(Color.WHITE, activity.dp(16));
            header.setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(0x22ffffff), null, mask));
        }
        header.setOnClickListener(v -> {
            open[0] = !open[0];
            sp.edit().putBoolean(key, open[0]).apply();
            refresh.run();
        });
        refresh.run();

        activity.add(content, group, 0, 12);
    }

    // Wide chevron drawn as two diagonal lines: points down when collapsed,
    // up when open. Gray, round caps.
    static final class ChevronView extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private final float density;
        private final float glyphScale;
        private boolean open;

        ChevronView(android.content.Context context, float density) {
            this(context, density, 1f);
        }

        ChevronView(android.content.Context context, float density, float glyphScale) {
            super(context);
            this.density = density;
            this.glyphScale = glyphScale;
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            paint.setStrokeWidth(2f * density * glyphScale);
            paint.setColor(context instanceof MainActivity && ((MainActivity) context).isMinimalUi()
                    ? AppUiStyle.minimalMuted(context) : context instanceof MainActivity && ((MainActivity) context).isMaterialUi()
                    ? AppUiStyle.MUTED : Color.rgb(145, 158, 175));
            setContentDescription("Expand or collapse");
        }

        void setOpen(boolean open) {
            this.open = open;
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float halfW = 7f * density * glyphScale;
            float halfH = 3.5f * density * glyphScale;
            float tipY = open ? cy - halfH : cy + halfH;
            float endY = open ? cy + halfH : cy - halfH;
            path.reset();
            path.moveTo(cx - halfW, endY);
            path.lineTo(cx, tipY);
            path.lineTo(cx + halfW, endY);
            canvas.drawPath(path, paint);
        }
    }

    // Outlined action button: faint accent fill, accent border, icon + label.
    static final class ActionButton extends LinearLayout {
        private final MainActivity activity;
        private final android.widget.ImageView icon;
        private final TextView label;

        ActionButton(MainActivity activity, int iconRes, String text) {
            super(activity);
            this.activity = activity;
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER);
            setMinimumHeight(activity.dp(44));
            setPadding(activity.dp(14), 0, activity.dp(14), 0);
            setClickable(true);
            setFocusable(true);

            icon = new android.widget.ImageView(activity);
            icon.setImageResource(iconRes);
            if (!activity.isMinimalUi()) addView(icon, new LayoutParams(activity.dp(18), activity.dp(18)));

            label = new TextView(activity);
            label.setText(text);
            label.setTextSize(13);
            label.setTypeface(activity.isMaterialUi() ? Typeface.create("sans-serif-medium", Typeface.NORMAL) : Typeface.DEFAULT_BOLD);
            label.setAllCaps(false);
            label.setSingleLine(true);
            LayoutParams lp = new LayoutParams(
                    LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(activity.dp(activity.isMinimalUi() ? 0 : 8));
            addView(label, lp);

            activity.appAccentRefreshers.add(this::refreshAccent);
            refreshAccent();
        }

        private void refreshAccent() {
            int accent = activity.getAppAccentColor();
            if (activity.isMinimalUi()) {
                setBackground(AppUiStyle.minimalAction(activity, accent, false, activity.dp(6), activity.dp(1)));
                label.setTextColor(AppUiStyle.foreground(activity));
                return;
            }

            android.graphics.drawable.GradientDrawable bg =
                    new android.graphics.drawable.GradientDrawable();
            bg.setColor(activity.isMaterialUi() ? AppUiStyle.actionColor(accent)
                    : Color.argb(20, Color.red(accent), Color.green(accent), Color.blue(accent)));
            bg.setCornerRadius(activity.dp(activity.isMaterialUi() ? 24 : 12));
            if (!activity.isMaterialUi()) bg.setStroke(activity.dp(1), accent);

            android.graphics.drawable.GradientDrawable mask =
                    new android.graphics.drawable.GradientDrawable();
            mask.setColor(Color.WHITE);
            mask.setCornerRadius(activity.dp(activity.isMaterialUi() ? 24 : 12));

            setBackground(new android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(
                            Color.argb(40, Color.red(accent), Color.green(accent), Color.blue(accent))),
                    bg, mask));

            icon.setColorFilter(activity.isMaterialUi() ? Color.WHITE : accent);
            label.setTextColor(activity.isMaterialUi() ? Color.WHITE : accent);
        }

        void setText(CharSequence text) {
            label.setText(text);
        }

        @Override
        public void setEnabled(boolean enabled) {
            super.setEnabled(enabled);
            setAlpha(enabled ? 1f : 0.6f);
        }
    }

    private View rowDivider() {
        View line = new View(activity);
        line.setBackgroundColor(activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : activity.isMaterialUi() ? AppUiStyle.OUTLINE : Color.rgb(35, 44, 56));
        return line;
    }

    private LinearLayout.LayoutParams rowDividerParams() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, activity.dp(1)));
    }

    // One thin divider between neighbouring switch rows.
    private void addRowDividers(LinearLayout card) {
        for (int i = card.getChildCount() - 1; i > 0; i--) {
            if ((card.getChildAt(i) instanceof SettingsToggle || card.getChildAt(i) instanceof RamFormatRow)
                    && (card.getChildAt(i - 1) instanceof SettingsToggle || card.getChildAt(i - 1) instanceof RamFormatRow)) {
                card.addView(rowDivider(), i, rowDividerParams());
            }
        }
    }

    private final java.util.ArrayList<String[]> metricOptions = new java.util.ArrayList<>();

    private boolean metricEnabled(String key, String legacyCategory) {
        return SessionDataPreferences.FRAME_PACING.equals(key)
                ? SessionDataPreferences.framePacingEnabled(activity)
                : SessionDataPreferences.metricEnabledForSettings(
                activity, key, legacyCategory);
    }

    // Section heading without the leading mark; the group header carries it.
    private TextView plainSection(String title) {
        TextView heading = activity.section(title);
        heading.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, 0, 0);
        heading.setCompoundDrawablePadding(0);
        return heading;
    }

    private void addInfoSectionHeader(
            LinearLayout parent, String title, String message) {
        addInfoSectionHeader(parent, title, message, true);
    }

    private void addInfoSectionHeader(
            LinearLayout parent, String title, String message, boolean showMark) {
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        boolean isSubHeader = "HARDWARE PATH SCAN".equals(title) || "HARDWARE DIAGNOSTICS".equals(title);
        boolean whiteTitle = isSubHeader
                || "DATA COLLECTION".equals(title)
                || "DEVICE CHECK".equals(title)
                || "BACKGROUND ACTIVITY".equals(title);
        TextView sectionTitle = whiteTitle
                ? activity.text(title, isSubHeader ? 12 : 14, true, Color.WHITE)
                : (showMark ? activity.section(title) : plainSection(title));
        if (activity.isMaterialUi()) {
            header.addView(new AppAppearanceSettingsBuilder(activity).sectionHeading(readableHeading(title),
                    sectionIcon(title)), new LinearLayout.LayoutParams(0, -2, 1f));
        } else {
            header.addView(sectionTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        }

        header.addView(createInfoIcon(activity, title, message), infoIconParams(activity));
        activity.add(parent, header, 0, 8);
    }

    private void showCompatibilityGuide() {
        java.util.List<BuilderDetailDialog.Item> items = new java.util.ArrayList<>();
        items.add(new BuilderDetailDialog.Item(0, "", "", "Direct Binder FPS transport",
                "Use direct read-only SurfaceFlinger Binder dumps instead of launching dumpsys "
                        + "for each latency poll. ONYX validates timestamps and automatically falls back "
                        + "if unavailable. Enabled by default; disable only if FPS becomes unreliable.", "", R.drawable.ic_compare_charts, 0xff6caeff, false));
        items.add(new BuilderDetailDialog.Item(1, "", "", "Direct Binder foreground lookup",
                "Avoid subprocesses for foreground app checks. "
                + "Verifies against the existing lookup on app changes and periodically. Enabled by default.", "", R.drawable.ic_builder_target, 0xff65d6a5, false));
        items.add(new BuilderDetailDialog.Item(2, "", "", "Structured foreground lookup",
                "Query focused task information directly without a text dump. "
                + "Checks the previous foreground method on app changes and regularly. "
                + "Task focus may differ from window focus; disable if app switching becomes inaccurate. Enabled by default.", "", R.drawable.ic_builder_info, 0xffa78bfa, false));
        items.add(new BuilderDetailDialog.Item(3, "", "", "Task change listener",
                "Android 12+. Requires structured Binder foreground lookup. "
                + "Task callbacks invalidate the cache; periodic queries and the original foreground checks "
                + "remain as safety nets. Enabled by default on supported devices.", "", R.drawable.ic_metric_bolt, 0xff6caeff, false));
        items.add(new BuilderDetailDialog.Item(4, "", "", "Eager foreground refresh",
                "Requires structured foreground lookup and the task change listener. "
                + "Debounces task changes for 120 ms (350 ms max wait) and wakes a background foreground lookup. "
                + "Periodic checks remain enabled. WADB receives notifications on its existing transport; "
                        + "unsupported listeners fall back to periodic lookup. Enabled by default.", "", R.drawable.ic_builder_clock, 0xfff4a15c, false));
        items.add(new BuilderDetailDialog.Item(5, "", "", "Performance timing logs (diagnostics)",
                "Log aggregate FPS and foreground round-trip times, plus Root helper waiting "
                + "and execution times. Disable for ordinary monitoring.", "", R.drawable.ic_builder_warning, 0xfff6c35b, true));
        BuilderDetailDialog.guide(activity, "Monitoring Compatibility Guide", items);
    }

    // Use the existing section info glyph and dialog for individual settings too.
    static void addInfoRow(MainActivity activity, LinearLayout parent, View control,
                           String title, String message, int bottomMargin) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(control, new LinearLayout.LayoutParams(0, -2, 1f));
        row.addView(createInfoIcon(activity, title, message), infoIconParams(activity));
        activity.add(parent, row, 0, bottomMargin);
    }

    private static LinearLayout.LayoutParams infoIconParams(MainActivity activity) {
        return new LinearLayout.LayoutParams(activity.dp(32), activity.dp(24));
    }

    private static TextView createInfoIcon(MainActivity activity, String title, String message) {
        TextView info = new TextView(activity);
        info.setText("ⓘ");
        info.setTextSize(20);
        info.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        info.setTextColor(activity.isMaterialUi() ? AppUiStyle.MUTED : Color.rgb(145, 158, 175));
        info.setGravity(Gravity.CENTER);
        info.setIncludeFontPadding(false);
        info.setContentDescription(title + " information");
        info.setBackground(null);
        info.setPadding(0, 0, 0, 0);
        info.setOnClickListener(v -> {
            AlertDialog dialog = new AlertDialog.Builder(activity)
                    .setTitle(title)
                    .setMessage(message)
                    .setPositiveButton("OK", null)
                    .create();
            dialog.setOnShowListener(ignored -> {
                dialog.getWindow().setBackgroundDrawable(
                        activity.cardBg(16));
                TextView messageView = dialog.findViewById(android.R.id.message);
                if (messageView != null) messageView.setTextColor(AppUiStyle.foreground(activity));
                int titleId = activity.getResources().getIdentifier(
                        "alertTitle", "id", "android");
                TextView titleView = titleId != 0
                        ? dialog.findViewById(titleId) : null;
                if (titleView != null) titleView.setTextColor(AppUiStyle.foreground(activity));
                dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setTextColor(activity.getAppAccentColor());
            });
            dialog.show();
            if (dialog.getWindow() != null) {
                dialog.getWindow().setBackgroundDrawable(activity.cardBg(16));
            }
        });

        return info;
    }

    private void addDataCollectionCategory(
            LinearLayout parent, String category, String[][] options, String legacyCategory) {
        AppAppearanceSettingsBuilder appearance = new AppAppearanceSettingsBuilder(activity);
        LinearLayout panel = appearance.panel();
        activity.add(panel, appearance.sectionHeading(readableHeading(category), sectionIcon(category)), 0, 6);
        for (int i = 0; i < options.length; i++) {
            if (i > 0) panel.addView(rowDivider(), rowDividerParams());
            addDataCollectionOption(panel, options[i][0], options[i][1], legacyCategory);
        }
        activity.add(parent, panel, 0, 0);
    }

    private void addDataCollectionSpacer(LinearLayout parent) {
        View spacer = new View(activity);
        parent.addView(spacer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, activity.dp(10)));
    }

    private void addDataCollectionOption(
            LinearLayout parent, String title, String key, String legacyCategory) {
        SettingsToggle option = new SettingsToggle(activity);
        option.setText(title);
        option.setTextColor(AppUiStyle.foreground(activity));
        option.setTextSize(12);
        option.setGravity(Gravity.CENTER_VERTICAL);
        activity.styleToggle(option); // recolours live when the accent changes
        metricOptions.add(new String[]{key, legacyCategory});
        option.setTag(title);
        metricBoxes.put(key, option);
        option.setChecked(metricEnabled(key, legacyCategory));
        option.setOnCheckedChangeListener((button, checked) ->
                SessionDataPreferences.get(activity).edit().putBoolean(key, checked).apply());
        parent.addView(option, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        setBoxAvailability(option, profileMetricFor(key));
    }

    // ------------------------------------------------------------------
    // Hardware path scan (a separate subsection of the Device Check card).
    // Device Check above says which metrics ONYX can read; this scan tests the
    // individual sensor files and saves the ones that work.
    // ------------------------------------------------------------------

    private final java.util.LinkedHashMap<String, SettingsToggle> metricBoxes =
            new java.util.LinkedHashMap<>();
    private TextView scanStatus;
    private ActionButton scanButton;
    private android.widget.ProgressBar scanProgress;
    private TextView scanProgressText;

    private void addHardwarePathScan(LinearLayout card) {
        addInfoSectionHeader(card, "HARDWARE PATH SCAN",
                "This scan checks which sensor paths ONYX can read: "
                        + "it tests the individual sensor files on your device and saves the ones that work, "
                        + "so dead ones stop being polled. It only reads files, never writes, "
                        + "and only runs when you start it.",
                false);

        scanStatus = scanNote("", activity.isMinimalLightUi()
                ? Color.rgb(75, 75, 75) : Color.rgb(210, 220, 232));
        activity.add(card, scanStatus, 0, 10);

        scanButton = new ActionButton(activity, R.drawable.ic_sensor_prune, "Test & Prune Sensor Paths");
        activity.add(card, scanButton, 0, 4);
        activity.add(card, scanNote(
                "Scan hardware nodes and drop dead paths to reduce polling I/O and CPU overhead.",
                Color.rgb(145, 158, 175)), 0, 8);

        scanProgress = new android.widget.ProgressBar(
                activity, null, android.R.attr.progressBarStyleHorizontal);
        scanProgress.setIndeterminate(true);
        android.content.res.ColorStateList accent =
                android.content.res.ColorStateList.valueOf(activity.getAppAccentColor());
        scanProgress.setIndeterminateTintList(accent);
        scanProgress.setProgressTintList(accent);
        activity.appAccentRefreshers.add(() -> {
            android.content.res.ColorStateList color =
                    android.content.res.ColorStateList.valueOf(activity.getAppAccentColor());
            scanProgress.setIndeterminateTintList(color);
            scanProgress.setProgressTintList(color);
        });
        scanProgress.setVisibility(View.GONE);
        activity.add(card, scanProgress, 0, 2);

        scanProgressText = scanNote("", Color.rgb(145, 158, 175));
        scanProgressText.setVisibility(View.GONE);
        activity.add(card, scanProgressText, 0, 10);

        ActionButton resetButton = new ActionButton(activity, R.drawable.ic_sensor_reset, "Reset Default Paths");
        activity.add(card, resetButton, 0, 4);
        activity.add(card, scanNote(
                "Go back to the built-in sensor paths. Session files and settings are not changed.",
                Color.rgb(145, 158, 175)), 0, 0);

        scanButton.setOnClickListener(v -> onScanClicked());
        resetButton.setOnClickListener(v -> onResetClicked());

        if (HardwareScanController.isScanning()) {
            scanButton.setText("Cancel scan");
            showScanProgress(0, 0);
        }
        refreshHardwareProfileUi();
    }

    private TextView scanNote(String text, int color) {
        TextView note = new TextView(activity);
        note.setText(text);
        note.setTextSize(11);
        note.setTextColor(color);
        return note;
    }

    private void onScanClicked() {
        if (HardwareScanController.isScanning()) {
            HardwareScanController.cancel();
            scanButton.setText("Cancelling…");
            scanButton.setEnabled(false);
            return;
        }
        boolean started = HardwareScanController.start(activity, new HardwareScanController.Listener() {
            @Override
            public void onProgress(int done, int total) {
                showScanProgress(done, total);
            }

            @Override
            public void onFinished(HardwareScanController.Report report) {
                finishScan(report);
            }
        });
        if (!started) {
            Toast.makeText(activity, "A scan is already running", Toast.LENGTH_SHORT).show();
            return;
        }
        scanButton.setText("Cancel scan");
        showScanProgress(0, 0);
        android.widget.Toast.makeText(
                activity,
                "Scroll up and down rapidly to wake CPU/GPU sensors",
                android.widget.Toast.LENGTH_LONG
        ).show();
    }

    private void showScanProgress(int done, int total) {
        if (scanProgress == null) return;
        scanProgress.setVisibility(View.VISIBLE);
        scanProgressText.setVisibility(View.VISIBLE);
        if (total <= 0) {
            scanProgress.setIndeterminate(true);
            scanProgressText.setText("Looking for sensor files…");
        } else {
            scanProgress.setIndeterminate(false);
            scanProgress.setMax(total);
            scanProgress.setProgress(done);
            scanProgressText.setText("Testing " + done + " of " + total + "…");
        }
    }

    private void finishScan(HardwareScanController.Report report) {
        scanProgress.setVisibility(View.GONE);
        scanProgressText.setVisibility(View.GONE);
        scanButton.setText("Test & Prune Sensor Paths");
        scanButton.setEnabled(true);
        refreshHardwareProfileUi();

        String title;
        String message;
        if (report.kind == HardwarePathScanner.Result.Kind.COMPLETED && report.saved) {
            title = "Scan complete";
            message = HardwareScanSummary.modeLabel(report.engineMode) + " mode\n\n"
                    + HardwareScanSummary.format(report.profile, report.pruneReasons)
                    + "\n\n" + HardwareScanSummary.note(report.engineMode);
        } else if (report.kind == HardwarePathScanner.Result.Kind.CANCELLED) {
            title = "Scan cancelled";
            message = "Nothing was changed. Your previous sensor paths are still in use.";
        } else {
            title = report.kind == HardwarePathScanner.Result.Kind.COMPLETED
                    ? "Scan not saved" : "Scan failed";
            message = report.message
                    + "\n\nNothing was changed. Your previous sensor paths are still in use.";
        }
        activity.showDarkDialog(new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("OK", null), false);
    }

    private void onResetClicked() {
        if (HardwareScanController.isScanning()) {
            Toast.makeText(activity, "Wait for the scan to finish first", Toast.LENGTH_SHORT).show();
            return;
        }
        HardwarePathProfileManager.get(activity).resetAll();
        refreshHardwareProfileUi();
        Toast.makeText(activity, "Default sensor paths restored", Toast.LENGTH_SHORT).show();
    }

    /** Status line plus the availability of every metric row, from the active profile. */
    private String lastHardwareStatus = "";
    void refreshHardwareProfileStatus() {
        if (scanStatus == null) return;
        String mode = activity.hardwareProfileUiMode();
        String status;
        if ("CHECKING".equals(mode)) {
            status = "Checking access mode…";
        } else {
            HardwarePathProfile profile = HardwarePathProfileManager.get(activity).active(mode);
            status = HardwareScanSummary.status(mode, profile);
            if ("WADB".equals(mode)) {
                OverlayMetricsStore.SampleSnapshot snap = OverlayMetricsStore.readSampleSnapshot();
                boolean live = snap != null && "WADB".equals(snap.mode)
                        && android.os.SystemClock.elapsedRealtime() - snap.timestampMs < 3000;
                if (!live) {
                    status = profile == null ? "Built-in default paths selected (WADB mode)."
                            : status.replace("profile active:", "profile selected:");
                }
            }
        }
        if (!status.equals(lastHardwareStatus)) {
            scanStatus.setText(status);
            lastHardwareStatus = status;
        }
    }

    void refreshHardwareProfileUi() {
        refreshHardwareProfileStatus();
        for (java.util.Map.Entry<String, SettingsToggle> e : metricBoxes.entrySet()) {
            setBoxAvailability(e.getValue(), profileMetricFor(e.getKey()));
        }
        refreshOverlayMetricAvailability();
    }

    static void setControlsEnabled(View view, boolean enabled) {
        view.setAlpha(enabled ? 1f : .45f);
        setEnabledRecursive(view, enabled);
    }

    private static void setEnabledRecursive(View view, boolean enabled) {
        view.setEnabled(enabled);
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++)
                setEnabledRecursive(group.getChildAt(i), enabled);
        }
    }

    private LinearLayout overlayMetricRows() {
        if (activity.showFps != null && activity.showFps.getParent() instanceof LinearLayout)
            return (LinearLayout) activity.showFps.getParent();
        return activity.overlaySettingsCard;
    }

    private void refreshOverlayMetricAvailability() {
        boolean custom = CustomOverlayLayout.isCustom(activity.getPrefs().getInt("overlay_style", 0));
        if (overlayColors != null) setControlsEnabled(overlayColors, !custom);
        boolean overrideOpacity = activity.getPrefs().getBoolean(OverlayProfileStore.CUSTOM_OPACITY_OVERRIDE, false);
        if (activity.useLayoutOpacity != null)
            activity.useLayoutOpacity.setVisibility(custom ? View.VISIBLE : View.GONE);
        boolean opacityEnabled = !custom || overrideOpacity;
        if (activity.overlayOpacityLabel != null) {
            activity.overlayOpacityLabel.setAlpha(opacityEnabled ? 1f : .45f);
            int opacity = activity.getPrefs().getInt("overlay_opacity", 85);
            activity.overlayOpacityLabel.setText(custom && !overrideOpacity
                    ? "Overlay opacity: layout" : "Overlay opacity: " + opacity + "%");
        }
        if (activity.overlayOpacitySlider != null) {
            activity.overlayOpacitySlider.setEnabled(opacityEnabled);
            activity.overlayOpacitySlider.setAlpha(opacityEnabled ? 1f : .45f);
        }
        LinearLayout card = overlayMetricRows();
        if (card != null) {
            for (int i = 0; i < card.getChildCount(); i++) {
                View child = card.getChildAt(i);
                if (child instanceof RamFormatRow) {
                    ((RamFormatRow) child).setAvailability(!custom, true);
                    continue;
                }
                if (!(child instanceof SettingsToggle)) continue;
                // All eight legacy metric switches are ignored by custom layouts.
                // Hardware-specific rows are handled below, keeping their support checks.
                if (child == activity.overlayLockBox || child == activity.overlayFullOpacityBox
                        || child == activity.overlayCpuBox
                        || child == activity.overlayCpuFreqBox || child == activity.overlayGpuBox
                        || child == activity.overlayGpuFreqBox) continue;
                child.setEnabled(!custom);
                child.setAlpha(custom ? 0.45f : 1f);
            }
        }
        setBoxAvailability(activity.overlayCpuBox, HardwarePathProfile.CPU_USAGE);
        setBoxAvailability(activity.overlayCpuFreqBox, HardwarePathProfile.CPU_FREQUENCY);
        setBoxAvailability(activity.overlayGpuBox, HardwarePathProfile.GPU_LOAD);
        setBoxAvailability(activity.overlayGpuFreqBox, HardwarePathProfile.GPU_FREQUENCY);
    }

    /**
     * Greys out a metric that a completed scan found no data source for. The
     * saved preference is never touched, so Reset Default Paths (or a later scan
     * that finds a source) brings the row back exactly as the user left it.
     */
    private void setBoxAvailability(SettingsToggle box, String metric) {
        if (box == null || metric == null) return;
        if (box.getTag() == null) box.setTag(box.getText().toString());
        String title = String.valueOf(box.getTag());
        boolean unsupported = activity.metricSupport(metric)
                == HardwarePathProfile.Support.UNSUPPORTED;
        boolean overlayBox = box == activity.overlayCpuBox || box == activity.overlayCpuFreqBox
                || box == activity.overlayGpuBox || box == activity.overlayGpuFreqBox;
        boolean custom = overlayBox && CustomOverlayLayout.isCustom(activity.getPrefs().getInt("overlay_style", 0));
        box.setEnabled(!unsupported && !custom);
        box.setAlpha(unsupported || custom ? 0.45f : 1f);
        box.setText(unsupported ? title + " (no data source on this device)" : title);
    }

    /**
     * Only sysfs/procfs-backed metrics can lose their data source. Battery
     * (BatteryManager), RAM, thermal status, FPS and frame pacing come from
     * Android APIs and are never gated.
     */
    private static String profileMetricFor(String key) {
        if (SessionDataPreferences.CPU_USAGE.equals(key)) return HardwarePathProfile.CPU_USAGE;
        if (SessionDataPreferences.CPU_TEMP.equals(key)) return HardwarePathProfile.CPU_TEMPERATURE;
        if (SessionDataPreferences.CPU_FREQUENCY.equals(key)) return HardwarePathProfile.CPU_FREQUENCY;
        if (SessionDataPreferences.GPU_USAGE.equals(key)) return HardwarePathProfile.GPU_LOAD;
        if (SessionDataPreferences.GPU_TEMP.equals(key)) return HardwarePathProfile.GPU_TEMPERATURE;
        if (SessionDataPreferences.GPU_FREQUENCY.equals(key)) return HardwarePathProfile.GPU_FREQUENCY;
        return null;
    }
}