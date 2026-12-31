package com.onyx.perfmonitor;

import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

final class MonitorPageBuilder {
    private final MainActivity activity;

    MonitorPageBuilder(MainActivity activity) {
        this.activity = activity;
    }

    void build(LinearLayout page) {
        final boolean material = activity.isMaterialUi();
        final boolean minimal = activity.isMinimalUi();
        // HEADER
        
                LinearLayout statusPill = new LinearLayout(activity);
                statusPill.setOrientation(LinearLayout.HORIZONTAL);
                statusPill.setGravity(Gravity.CENTER_VERTICAL);
                statusPill.setPadding(activity.dp(12), activity.dp(7), activity.dp(12), activity.dp(7));
        
                statusPill.setBackground(material ? AppUiStyle.raisedSurface(activity.dp(24), AppUiStyle.MUTED, false, activity.dp(1))
                        : activity.glassBg(50));
        
                activity.statusDot = new View(activity);
                activity.statusDotBg = new android.graphics.drawable.GradientDrawable();
                activity.statusDotBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                activity.statusDotBg.setColor(activity.getAppAccentColor());
                activity.statusDot.setBackground(activity.statusDotBg);
                LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(activity.dp(7), activity.dp(7));
                dotParams.rightMargin = activity.dp(8);
                if (!minimal) statusPill.addView(activity.statusDot, dotParams);
        
                activity.status = activity.text("CHECKING…", material ? 11 : 10, true,
                        material ? AppUiStyle.MUTED : Color.rgb(205, 214, 225));
                activity.status.setLetterSpacing(material ? 0f : 0.08f);
                activity.status.setSingleLine(true);
                statusPill.addView(activity.status);
        
                if (material) {
                    LinearLayout monitorHeader = activity.tabHeader(R.drawable.ic_nav_monitor, "MONITOR");
                    activity.status.setEllipsize(android.text.TextUtils.TruncateAt.END);
                    activity.status.setMaxWidth(activity.dp(160));
                    LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(-2, -2);
                    statusParams.setMarginStart(activity.dp(8));
                    monitorHeader.addView(statusPill, statusParams);
                    activity.add(page, monitorHeader, 0, 12);
                    buildMaterialFps(page);
                } else {
                    LinearLayout monitorHeader = activity.tabHeader(R.drawable.ic_nav_monitor, "MONITOR");
                    if (minimal) {
                        activity.status.setTextSize(10);
                        activity.status.setMaxWidth(activity.dp(150));
                        activity.status.setEllipsize(android.text.TextUtils.TruncateAt.END);
                        statusPill.setBackground(null);
                    }
                    monitorHeader.addView(statusPill);
                    activity.add(page, monitorHeader, 0, 12);
                }
        
                Button shizukuButton = new Button(activity);
                shizukuButton.setText(minimal ? "Shizuku" : "CONNECT SHIZUKU");
                shizukuButton.setTextSize(12);
                shizukuButton.setAllCaps(false);
                shizukuButton.setTextColor(AppUiStyle.foreground(activity));
        
                shizukuButton.setBackground(activity.flatBg(14));
                shizukuButton.setOnClickListener(v -> {
                    if (activity.wirelessAdbAccessSelected()) activity.showWirelessAdbSetup();
                    else activity.startShizukuService();
                });
        
        // SESSION CONTROLS
                activity.startButton = new Button(activity);
                activity.startButton.setText(SessionController.buttonLabel(activity, false));
                activity.startButton.setTextSize(13);
                activity.startButton.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
                activity.startButton.setLetterSpacing(0.04f);
                activity.startButton.setAllCaps(false);
                activity.startButton.setTextColor(AppUiStyle.foreground(activity));
        
                int appAccentColor = activity.getAppAccentColor();
                activity.startButton.setBackground(activity.sessionButtonBackground(false));
                activity.startButton.setElevation(0f);
                activity.startButton.setOnClickListener(v -> activity.toggleSessionFromMonitor());
        
        
                // FLOATING OVERLAY
                activity.overlayButton = new Button(activity);
                activity.overlayButton.setTextSize(12);
                activity.overlayButton.setAllCaps(false);
                activity.overlayButton.setTextColor(AppUiStyle.foreground(activity));
                activity.overlayButton.setBackground(activity.flatBg(14));
                activity.overlayButton.setElevation(0f);
                activity.overlayButton.setStateListAnimator(null);
                shizukuButton.setStateListAnimator(null);
                activity.startButton.setStateListAnimator(null);
                activity.overlayButton.setOnClickListener(v -> activity.toggleOverlay());
                activity.compactButton(activity.startButton);
                activity.compactButton(shizukuButton);
                activity.compactButton(activity.overlayButton);
                if (material) {
                    styleMaterialAction(activity.startButton, true);
                    if (android.os.Build.VERSION.SDK_INT < 30) styleMaterialAction(shizukuButton, false);
                    styleMaterialAction(activity.overlayButton, false);
                }
        
        // Start Session: full width, on top
                LinearLayout.LayoutParams startParams = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, activity.dp(material ? 56 : 52));
                startParams.bottomMargin = activity.dp(8);
                page.addView(activity.startButton, startParams);
        
        // Connect Shizuku + overlay: side by side
                LinearLayout buttonRow = new LinearLayout(activity);
                buttonRow.setOrientation(LinearLayout.HORIZONTAL);
        
                LinearLayout.LayoutParams leftParams =
                        new LinearLayout.LayoutParams(0, activity.dp(material ? 52 : 48), 1f);
                leftParams.rightMargin = activity.dp(4);
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    buttonRow.addView(buildSplit(shizukuButton, material, true), leftParams);
                } else {
                    buttonRow.addView(shizukuButton, leftParams);
                }

                LinearLayout.LayoutParams rightParams =
                        new LinearLayout.LayoutParams(0, activity.dp(material ? 52 : 48), 1f);
                rightParams.leftMargin = activity.dp(4);
                buttonRow.addView(buildSplit(activity.overlayButton, material, false), rightParams);

                activity.add(page, buttonRow, 0, minimal ? 10 : 18);

                // OVERLAY SETTINGS (this card is shown in the Settings tab)
                LinearLayout overlaySettings = new LinearLayout(activity);
                overlaySettings.setOrientation(LinearLayout.VERTICAL);
                overlaySettings.setBackground(activity.cardBg(16));
                overlaySettings.setPadding(activity.dp(16), activity.dp(16), activity.dp(16), activity.dp(12));
                overlaySettings.setElevation(minimal ? 0 : activity.dp(4));
        
                activity.add(overlaySettings, activity.section("FLOATING OVERLAY SETTINGS"), 0, 8);
                overlaySection(overlaySettings, "Interaction & position");
                LinearLayout interactionRows = overlayPanel();
                interactionRows.setPadding(activity.dp(9), activity.dp(4), activity.dp(9), activity.dp(8));

                activity.overlayFullOpacityBox = new SettingsToggle(activity);
                activity.overlayFullOpacityBox.setText("Full opacity mode");
                activity.styleToggle(activity.overlayFullOpacityBox);
                activity.overlayFullOpacityBox.setChecked(activity.getPrefs().getBoolean(
                        OverlayInteractionPolicy.FULL_OPACITY, false));
                SettingsContentBuilder.addInfoRow(activity, interactionRows, activity.overlayFullOpacityBox,
                        "Full opacity mode", "Entire overlay receives touches at full window opacity. Locking and custom touch areas are unavailable in this mode.", 0);
                overlayDivider(interactionRows, 0, 0);
                activity.overlayLockBox = new SettingsToggle(activity);
                activity.overlayLockBox.setText("Lock default overlay (touch-through)");
                activity.styleToggle(activity.overlayLockBox);
                activity.overlayLockBox.setChecked(activity.getPrefs().getBoolean(
                        FloatingFpsService.PREF_OVERLAY_LOCKED, false));
                activity.overlayLockBox.setOnCheckedChangeListener((button, checked) -> {
                    if (!activity.getPrefs().getBoolean(OverlayInteractionPolicy.FULL_OPACITY, false)
                            && activity.getPrefs().getBoolean(FloatingFpsService.PREF_OVERLAY_LOCKED, false) != checked)
                        activity.getPrefs().edit().putBoolean(FloatingFpsService.PREF_OVERLAY_LOCKED, checked).apply();
                });
                activity.overlayFullOpacityBox.setOnCheckedChangeListener((button, checked) -> {
                    if (activity.getPrefs().getBoolean(OverlayInteractionPolicy.FULL_OPACITY, false) != checked)
                        activity.getPrefs().edit().putBoolean(OverlayInteractionPolicy.FULL_OPACITY, checked).apply();
                    activity.refreshOverlayLockBox();
                });
                activity.refreshOverlayLockBox();
                SettingsContentBuilder.addInfoRow(activity, interactionRows, activity.overlayLockBox,
                        "Lock default overlay (touch-through)", "Default for apps without a profile. Use the notification or an individual app profile to change its lock state.", 8);
                TextView resetPosition = activity.text("Reset default overlay position", 13, true, appAccentColor);
                resetPosition.setGravity(Gravity.CENTER);
                resetPosition.setMinHeight(activity.dp(40));
                resetPosition.setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(8));
                resetPosition.setFocusable(true);
                Runnable refreshReset = () -> {
                    int accent = activity.getAppAccentColor();
                    resetPosition.setTextColor(accent);
                     if (activity.isMinimalUi()) {
                         resetPosition.setBackground(AppUiStyle.minimalAction(activity, accent, false, activity.dp(6), activity.dp(1)));
                         return;
                     }
                    android.graphics.drawable.GradientDrawable bg = AppUiStyle.solid(
                            activity.isMaterialUi() ? AppUiStyle.accentContainer(accent)
                                    : GlassStyle.mix(0xff19212d, accent, .12f),
                            activity.dp(activity.isMaterialUi() ? 20 : 10));
                    if (!activity.isMaterialUi()) bg.setStroke(activity.dp(1), 0xff374658);
                    resetPosition.setBackground(new android.graphics.drawable.RippleDrawable(
                            android.content.res.ColorStateList.valueOf(0x22ffffff), bg, null));
                };
                refreshReset.run();
                activity.appAccentRefreshers.add(refreshReset);
                resetPosition.setOnClickListener(v -> {
                    OverlayProfileStore.resetGlobalPosition(activity);
                    android.widget.Toast.makeText(activity, "Default overlay positions reset", android.widget.Toast.LENGTH_SHORT).show();
                });
                activity.add(interactionRows, resetPosition, 0, 8);
                TextView displayChoice = activity.text(OverlayDisplayTarget.label(activity), 13, true, appAccentColor);
                displayChoice.setGravity(Gravity.CENTER);
                displayChoice.setMinHeight(activity.dp(40));
                displayChoice.setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(8));
                displayChoice.setFocusable(true);
                Runnable refreshDisplay = () -> {
                    displayChoice.setText(OverlayDisplayTarget.label(activity));
                    displayChoice.setTextColor(activity.getAppAccentColor());
                    displayChoice.setBackground(resetPosition.getBackground().getConstantState().newDrawable().mutate());
                };
                refreshDisplay.run();
                activity.appAccentRefreshers.add(refreshDisplay);
                displayChoice.setOnClickListener(v -> OverlayDisplayTarget.showPicker(activity, refreshDisplay));
                activity.add(interactionRows, displayChoice, 0, 0);
                activity.add(overlaySettings, interactionRows, 0, 12);
                overlaySection(overlaySettings, "Visible metrics",
                        "Can't find the metric you want here? Open Overlay Builder under Layout & size "
                                + "and tap + Element to add more metrics to your custom overlay. "
                                + "These switches only apply to Classic and Strip overlays.");
                LinearLayout metricRows = overlayPanel();
                activity.add(overlaySettings, metricRows, 0, 12);
        
                activity.showFps = new SettingsToggle(activity);
                activity.showFps.setText("Show FPS counter");
                activity.styleToggle(activity.showFps);
                activity.showFps.setChecked(activity.getPrefs().getBoolean("show_fps", true));
                activity.showFps.setOnCheckedChangeListener((button, checked) ->
                        activity.getPrefs().edit().putBoolean("show_fps", checked).apply());
                overlayMetricIcon(activity.showFps, R.drawable.ic_metric_fps);
                activity.add(metricRows, activity.showFps, 0, 0);
        
                activity.showTemperature = new SettingsToggle(activity);
                activity.showTemperature.setText("Show temperature");
                activity.styleToggle(activity.showTemperature);
                activity.showTemperature.setChecked(
                        activity.getPrefs().getBoolean("show_temperature", true));
                activity.showTemperature.setOnCheckedChangeListener((button, checked) ->
                        activity.getPrefs().edit()
                                .putBoolean("show_temperature", checked)
                                .apply());
                overlayMetricIcon(activity.showTemperature, R.drawable.ic_metric_temp);
                activity.add(metricRows, activity.showTemperature, 0, 0);
        
                RamFormatRow graphRow = new RamFormatRow(activity, 13,
                        activity.getPrefs().getBoolean("show_frame_time_graph", true),
                        activity.getPrefs().getBoolean(OverlayProfileStore.SHARP, false),
                        checked -> activity.getPrefs().edit().putBoolean("show_frame_time_graph", checked).apply(),
                        checked -> activity.getPrefs().edit().putBoolean(OverlayProfileStore.SHARP, checked).apply(), true);
                activity.appAccentRefreshers.add(graphRow::refreshAccent);
                graphRow.setMetricIcon(R.drawable.ic_builder_frametime_sample);
                activity.add(metricRows, graphRow, 0, 0);

                SettingsToggle showCpu = new SettingsToggle(activity);
                showCpu.setText("Show CPU load");
                activity.styleToggle(showCpu);
                showCpu.setChecked(activity.getPrefs().getBoolean("show_cpu", true));
                showCpu.setOnCheckedChangeListener((button, checked) ->
                        activity.getPrefs().edit().putBoolean("show_cpu", checked).apply());
                activity.overlayCpuBox = showCpu;
                overlayMetricIcon(showCpu, R.drawable.ic_metric_cpu);
                activity.add(metricRows, showCpu, 0, 0);

                SettingsToggle showCpuFreq = new SettingsToggle(activity);
                showCpuFreq.setText("Show CPU frequency");
                activity.styleToggle(showCpuFreq);
                showCpuFreq.setChecked(activity.getPrefs().getBoolean("show_cpu_freq", true));
                showCpuFreq.setOnCheckedChangeListener((button, checked) ->
                        activity.getPrefs().edit().putBoolean("show_cpu_freq", checked).apply());
                activity.overlayCpuFreqBox = showCpuFreq;
                overlayMetricIcon(showCpuFreq, R.drawable.ic_builder_frequency);
                activity.add(metricRows, showCpuFreq, 0, 0);
        
                SettingsToggle showGpu = new SettingsToggle(activity);
                showGpu.setText("Show GPU load");
                activity.styleToggle(showGpu);
                showGpu.setChecked(activity.getPrefs().getBoolean("show_gpu", true));
                showGpu.setOnCheckedChangeListener((button, checked) ->
                        activity.getPrefs().edit().putBoolean("show_gpu", checked).apply());
                activity.overlayGpuBox = showGpu;
                overlayMetricIcon(showGpu, R.drawable.ic_metric_gpu);
                activity.add(metricRows, showGpu, 0, 0);

                SettingsToggle showGpuFreq = new SettingsToggle(activity);
                showGpuFreq.setText("Show GPU frequency");
                activity.styleToggle(showGpuFreq);
                showGpuFreq.setChecked(activity.getPrefs().getBoolean("show_gpu_freq", true));
                showGpuFreq.setOnCheckedChangeListener((button, checked) ->
                        activity.getPrefs().edit().putBoolean("show_gpu_freq", checked).apply());
                activity.overlayGpuFreqBox = showGpuFreq;
                overlayMetricIcon(showGpuFreq, R.drawable.ic_builder_frequency);
                activity.add(metricRows, showGpuFreq, 0, 0);

                RamFormatRow ramRow = new RamFormatRow(activity, 13,
                        activity.getPrefs().getBoolean("show_ram", true),
                        activity.getPrefs().getBoolean(OverlayProfileStore.RAM_GB, false),
                        checked -> activity.getPrefs().edit().putBoolean("show_ram", checked).apply(),
                        checked -> activity.getPrefs().edit().putBoolean(OverlayProfileStore.RAM_GB, checked).apply());
                activity.appAccentRefreshers.add(ramRow::refreshAccent);
                ramRow.setMetricIcon(R.drawable.ic_metric_ram);
                activity.add(metricRows, ramRow, 0, 0);
                overlaySection(overlaySettings, "Polling",
                        "Choose a polling rate, then select live metrics under Apply to. Default remembers your selections. "
                                + "Other sensors and recording rows keep their normal schedule. Faster reads use more power. "
                                + "At 1 s or 2 s, FPS updates at the chosen rate. The graph keeps the highest peak per update. Frame capture and the graph still read timestamps more often to avoid missing spikes.");
                LinearLayout pollingRows = overlayPanel();
                pollingRows.setPadding(activity.dp(8), activity.dp(8), activity.dp(8), 0);
                new PollingSettings(activity, pollingRows);
                activity.add(overlaySettings, pollingRows, 0, 12);
                overlaySection(overlaySettings, "Layout & size");
                LinearLayout layoutRows = overlayPanel();
                layoutRows.setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(4));
                activity.addStylePicker(layoutRows);
                activity.add(overlaySettings, layoutRows, 0, 8);
        
                android.widget.TextView opacityLabel = new android.widget.TextView(activity);
                opacityLabel.setTextColor(AppUiStyle.foreground(activity));
                opacityLabel.setTextSize(13);
        
                android.widget.SeekBar opacitySlider =
                        new android.widget.SeekBar(activity);
        
                opacitySlider.setMax(100);
        
                opacitySlider.setProgressTintList(
                        android.content.res.ColorStateList.valueOf(appAccentColor));
                opacitySlider.setThumbTintList(
                        android.content.res.ColorStateList.valueOf(appAccentColor));
                activity.appAccentSeekBars.add(opacitySlider);
        
                int savedOpacity = activity.getPrefs().getInt("overlay_opacity", 85);
                opacitySlider.setProgress(savedOpacity);
        
                opacityLabel.setText("Overlay opacity: " + savedOpacity + "%");
        
                opacitySlider.setOnSeekBarChangeListener(
                        new android.widget.SeekBar.OnSeekBarChangeListener() {
                            @Override
                            public void onProgressChanged(
                                    android.widget.SeekBar seekBar,
                                    int progress,
                                    boolean fromUser) {
        
                                opacityLabel.setText(
                                        "Overlay opacity: " + progress + "%");
        
                                if (fromUser) {
                                    activity.getPrefs().edit()
                                            .putInt("overlay_opacity", progress)
                                            .apply();
                                }
                            }
        
                            @Override
                            public void onStartTrackingTouch(
                                    android.widget.SeekBar seekBar) {
                            }
        
                            @Override
                            public void onStopTrackingTouch(
                                    android.widget.SeekBar seekBar) {
                            }
                        });
        
                activity.overlayOpacityLabel = opacityLabel;
                activity.overlayOpacitySlider = opacitySlider;
                LinearLayout sizeRows = overlayPanel();
                sizeRows.setPadding(activity.dp(10), activity.dp(10), activity.dp(10), activity.dp(4));
                activity.useLayoutOpacity = new SettingsToggle(activity);
                activity.useLayoutOpacity.setText("Use layout opacity");
                activity.styleToggle(activity.useLayoutOpacity);
                activity.useLayoutOpacity.setChecked(!activity.getPrefs().getBoolean(
                        OverlayProfileStore.CUSTOM_OPACITY_OVERRIDE, false));
                activity.useLayoutOpacity.setVisibility(CustomOverlayLayout.isCustom(
                        activity.getPrefs().getInt("overlay_style", 0)) ? View.VISIBLE : View.GONE);
                activity.useLayoutOpacity.setOnCheckedChangeListener((button, checked) -> {
                    activity.getPrefs().edit().putBoolean(OverlayProfileStore.CUSTOM_OPACITY_OVERRIDE, !checked).apply();
                    if (activity.settingsContentBuilder != null)
                        activity.settingsContentBuilder.refreshHardwareProfileUi();
                });
                activity.add(sizeRows, activity.useLayoutOpacity, 0, 4);
                activity.add(sizeRows, opacityLabel, 0, 2);
                activity.add(sizeRows, opacitySlider, 0, 6);
                activity.add(overlaySettings, sizeRows, 0, 0);
        
                activity.overlaySettingsCard = overlaySettings;
        
                TextView scaleLabel = new TextView(activity);
                scaleLabel.setTextColor(AppUiStyle.foreground(activity));
        
                android.widget.SeekBar scaleSlider =
                        new android.widget.SeekBar(activity);
        
                scaleSlider.setMax(20);
                scaleSlider.setProgressTintList(
                        android.content.res.ColorStateList.valueOf(appAccentColor));
                scaleSlider.setThumbTintList(
                        android.content.res.ColorStateList.valueOf(appAccentColor));
                activity.appAccentSeekBars.add(scaleSlider);
        
                int savedScale = Math.max(50, Math.min(150, activity.getPrefs().getInt("overlay_scale", 100)));
                scaleSlider.setProgress((savedScale - 50) / 5);
        
                scaleLabel.setText("Overlay scale: " + savedScale + "%");
        
                scaleSlider.setOnSeekBarChangeListener(
                        new android.widget.SeekBar.OnSeekBarChangeListener() {
                            @Override
                            public void onProgressChanged(
                                    android.widget.SeekBar seekBar,
                                    int progress,
                                    boolean fromUser) {
        
                                int scale = 50 + (progress * 5);
        
                                scaleLabel.setText("Overlay scale: " + scale + "%");
        
                                if (fromUser) {
                                    activity.getPrefs().edit()
                                            .putInt("overlay_scale", scale)
                                            .apply();
                                }
                            }
        
                            @Override
                            public void onStartTrackingTouch(
                                    android.widget.SeekBar seekBar) {
                            }
        
                            @Override
                            public void onStopTrackingTouch(
                                    android.widget.SeekBar seekBar) {
                            }
                        });
        
                scaleLabel.setTextSize(13);
                activity.add(sizeRows, scaleLabel, 0, 2);
                activity.add(sizeRows, scaleSlider, 0, 2);
        
                // LIVE READINGS
                if (minimal) {
                    buildMinimalReadings(page);
                } else if (material) {
                    buildMaterialReadings(page);
                } else {
                activity.add(page, activity.section("LIVE READINGS"), 0, 8);
        
                LinearLayout gridRow1 = new LinearLayout(activity);
                gridRow1.setOrientation(LinearLayout.HORIZONTAL);
                activity.fps = glassTile(gridRow1, R.drawable.ic_metric_fps, "FPS", false, false);
                activity.power = glassTile(gridRow1, R.drawable.ic_metric_bolt, "POWER", true, false);
                activity.setPowerStateView(addStateBadge(activity.power));
                activity.add(page, gridRow1, 0, 8);
                equalHeight(gridRow1);

                LinearLayout gridRow2 = new LinearLayout(activity);
                gridRow2.setOrientation(LinearLayout.HORIZONTAL);
                activity.cpuTile = glassTile(gridRow2, R.drawable.ic_metric_cpu, "CPU", false, true);
                activity.gpuTile = glassTile(gridRow2, R.drawable.ic_metric_gpu, "GPU", true, true);
                activity.add(page, gridRow2, 0, 8);
                equalHeight(gridRow2);

                LinearLayout gridRow3 = new LinearLayout(activity);
                gridRow3.setOrientation(LinearLayout.HORIZONTAL);
                activity.current = glassTile(gridRow3, R.drawable.ic_metric_bolt, "CURRENT", false, true);
                activity.temperature = glassTile(gridRow3, R.drawable.ic_metric_temp, "TEMP", true, true);
                activity.add(page, gridRow3, 0, 8);
                equalHeight(gridRow3);

                LinearLayout gridRow4 = new LinearLayout(activity);
                gridRow4.setOrientation(LinearLayout.HORIZONTAL);
                activity.voltage = glassTile(gridRow4, R.drawable.ic_metric_battery, "BATTERY VOLTAGE", false, true);
                activity.battery = glassTile(gridRow4, R.drawable.ic_metric_battery, "BATTERY LEVEL", true, true);
                activity.add(page, gridRow4, 0, 18);
                equalHeight(gridRow4);
                }

                // SESSION SUMMARY
                activity.add(page, minimal ? activity.section("Summary") : material ? activity.text("Session summary", 18, true, Color.WHITE)
                        : activity.section("SESSION SUMMARY"), 0, 8);
        
                LinearLayout summaryCard = new LinearLayout(activity);
                summaryCard.setOrientation(LinearLayout.VERTICAL);
                summaryCard.setPadding(activity.dp(14), activity.dp(14), activity.dp(14), activity.dp(14));
                summaryCard.setBackground(material ? AppUiStyle.raisedSurface(activity.dp(24), AppUiStyle.MUTED, false, activity.dp(1))
                        : activity.glassBg(16));
                summaryCard.setElevation(material ? activity.dp(2) : 0f);
        
                activity.summary = activity.text("No session yet.", 14, false,
                        material ? AppUiStyle.MUTED : Color.rgb(210, 220, 232));
                activity.summary.setLineSpacing(activity.dp(4), 1f);
                summaryCard.addView(activity.summary);
        
                activity.add(page, summaryCard, 0, 22);
    }

    private LinearLayout overlayPanel() {
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable bg = AppUiStyle.solid(
                activity.isMaterialUi() ? 0xff201e24 : 0xff141c26,
                activity.dp(activity.isMaterialUi() ? 16 : 10));
        bg.setStroke(activity.dp(1), activity.isMaterialUi() ? AppUiStyle.OUTLINE : 0xff374658);
        panel.setBackground(activity.isMinimalUi() ? AppUiStyle.minimalSurface(activity, activity.dp(6), activity.dp(1)) : bg);
        panel.setPadding(activity.dp(9), 0, activity.dp(9), 0);
        return panel;
    }

    private void overlayMetricIcon(SettingsToggle toggle, int resource) {
        if (activity.isMinimalUi()) return;
        android.graphics.drawable.Drawable icon = activity.getDrawable(resource).mutate();
        icon.setBounds(0, 0, activity.dp(18), activity.dp(18));
        toggle.setCompoundDrawablesRelative(icon, null, null, null);
        toggle.setCompoundDrawablePadding(activity.dp(9));
        Runnable refresh = () -> icon.setTint(activity.getAppAccentColor());
        activity.appAccentRefreshers.add(refresh);
        refresh.run();
    }

    private void overlaySection(LinearLayout parent, String title) {
        overlaySection(parent, title, null);
    }

    private void overlaySection(LinearLayout parent, String title, String info) {
        TextView heading = activity.text(title, 13, true, activity.getAppAccentColor());
        activity.appAccentTextViews.add(heading);
        if (info == null) {
            activity.add(parent, heading, 0, 6);
        } else {
            SettingsContentBuilder.addInfoRow(activity, parent, heading, title, info, 6);
        }
    }

    private void overlayDivider(LinearLayout parent, int top, int bottom) {
        View line = new View(activity);
        line.setBackgroundColor(activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : activity.isMaterialUi() ? AppUiStyle.OUTLINE : 0xff2b3441);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, activity.dp(1));
        lp.topMargin = activity.dp(top);
        lp.bottomMargin = activity.dp(bottom);
        parent.addView(line, lp);
    }

    /** Same footprint as the original connection button; the chevron is
     * a separate, accessible target, not part of the connect action. */
    private View buildSplit(Button connect, boolean material, boolean access) {
        LinearLayout split = new LinearLayout(activity);
        split.setOrientation(LinearLayout.HORIZONTAL);
        split.setGravity(Gravity.CENTER_VERTICAL);
        int radius = activity.dp(activity.isMinimalUi() ? 6 : material ? 26 : 14);
        Runnable refresh = () -> split.setBackground(material
                ? AppUiStyle.monitorAction(activity.getAppAccentColor(), false, radius, activity.dp(1))
                : activity.flatBg(14));
        refresh.run();
        if (material) {
            split.setElevation(activity.dp(2));
            activity.appAccentRefreshers.add(refresh);
        }

        connect.setBackgroundTintList(null);
        connect.setBackground(splitRipple(radius, true));
        connect.setElevation(0f);
        connect.setMinWidth(0);
        connect.setMinimumWidth(0);
        connect.setSingleLine(false);
        connect.setMaxLines(2);
        connect.setPadding(activity.dp(5), 0, activity.dp(3), 0);
        connect.setAutoSizeTextTypeUniformWithConfiguration(9, 12, 1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
        if (material) connect.setTypeface(android.graphics.Typeface.create(
                "sans-serif-medium", android.graphics.Typeface.NORMAL));
        Runnable label = () -> connect.setText(activity.wirelessAdbAccessSelected()
                ? "WADB" : activity.isMinimalUi() ? "Shizuku" : "CONNECT SHIZUKU");
        if (access) label.run();
        String description = access ? "Choose access method" : "Choose recording mode";
        View.OnClickListener show = anchor -> {
            if (!access && !canChangeMode()) return;
            boolean selected = access ? activity.wirelessAdbAccessSelected()
                    : BenchmarkTimer.selected(activity.getPrefs()) > 0;
            showPicker(anchor, access, selected, choice -> {
                if (access) {
                    activity.selectAccessMethod(choice);
                    label.run();
                } else if (canChangeMode()) {
                    if (choice) showBenchmarkSettings();
                    else saveMode(0, false);
                }
            });
        };
        split.addView(connect, new LinearLayout.LayoutParams(0, -1, 1f));

        View divider = new View(activity);
        divider.setBackgroundColor(activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : material ? 0x55ffffff : 0x443e5065);
        split.addView(divider, new LinearLayout.LayoutParams(activity.dp(1), activity.dp(24)));

        if (activity.isMinimalUi()) {
            SettingsContentBuilder.ChevronView picker = new SettingsContentBuilder.ChevronView(
                    activity, activity.getResources().getDisplayMetrics().density, .72f);
            picker.setBackground(splitRipple(radius, false));
            picker.setFocusable(true);
            picker.setContentDescription(description);
            picker.setOnClickListener(show);
            split.addView(picker, new LinearLayout.LayoutParams(activity.dp(48), -1));
            return split;
        }
        android.widget.ImageButton picker = new android.widget.ImageButton(activity);
        picker.setContentDescription(description);
        picker.setImageResource(R.drawable.ic_access_method_picker);
        picker.setColorFilter(Color.WHITE);
        picker.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        picker.setPadding(activity.dp(10), activity.dp(12), activity.dp(10), activity.dp(12));
        picker.setBackgroundTintList(null);
        picker.setBackground(splitRipple(radius, false));
        picker.setStateListAnimator(null);
        picker.setElevation(0f);
        picker.setOnClickListener(show);
        split.addView(picker, new LinearLayout.LayoutParams(activity.dp(44), -1));
        return split;
    }

    private android.graphics.drawable.RippleDrawable splitRipple(int radius, boolean left) {
        android.graphics.drawable.GradientDrawable mask = new android.graphics.drawable.GradientDrawable();
        mask.setColor(Color.WHITE);
        mask.setCornerRadii(left
                ? new float[]{radius, radius, 0, 0, 0, 0, radius, radius}
                : new float[]{0, 0, radius, radius, radius, radius, 0, 0});
        return new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(activity.isMinimalLightUi() ? 0x18000000 : 0x28ffffff),
                null, mask);
    }

    private void showPicker(View anchor, boolean access, boolean current, java.util.function.Consumer<Boolean> select) {
        LinearLayout menu = new LinearLayout(activity);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(activity.dp(6), activity.dp(6), activity.dp(6), activity.dp(6));
        boolean material = activity.isMaterialUi();
        android.graphics.drawable.GradientDrawable bg = AppUiStyle.solid(
                activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : material ? AppUiStyle.CONTAINER : Color.rgb(35, 44, 59),
                activity.dp(activity.isMinimalUi() ? 6 : material ? 20 : 12));
        if (!material) bg.setStroke(activity.dp(1), activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : Color.rgb(47, 59, 78));
        menu.setBackground(bg);
        android.widget.PopupWindow popup = new android.widget.PopupWindow(menu,
                activity.dp(208), -2, true);
        popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        popup.setElevation(activity.dp(activity.isMinimalUi() ? 0 : 8));
        popup.setOutsideTouchable(true);
        for (boolean alternate : new boolean[]{false, true}) {
            boolean selected = current == alternate;
            String name = access ? (alternate ? "Wireless ADB" : "Shizuku")
                    : (alternate ? "Benchmark · " + BenchmarkTimer.minutes(activity.getPrefs()) + " min" : "Normal");
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(activity.dp(10), 0, activity.dp(10), 0);
            row.setMinimumHeight(activity.dp(48));
            int titleColor = activity.isMinimalUi() ? AppUiStyle.foreground(activity)
                    : selected ? activity.getAppAccentColor() : Color.WHITE;
            TextView title = activity.text(name, 14, selected, titleColor);
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView check = activity.text(selected ? "✓" : "", 14, true, activity.getAppAccentColor());
            check.setGravity(Gravity.CENTER);
            row.addView(check, new LinearLayout.LayoutParams(activity.dp(22), -2));
            row.setFocusable(true);
            row.setSelected(selected);
            row.setContentDescription(name
                    + (selected ? ", selected" : ""));
            row.setBackground(activity.isMinimalUi()
                    ? AppUiStyle.minimalChoice(activity, activity.getAppAccentColor(), selected,
                            activity.dp(6), activity.dp(1))
                    : AppUiStyle.actionRipple(
                            selected ? AppUiStyle.accentContainer(activity.getAppAccentColor())
                                    : Color.TRANSPARENT, activity.dp(12)));
            row.setOnClickListener(v -> {
                popup.dismiss();
                select.accept(alternate);
            });
            menu.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        if (anchor instanceof SettingsContentBuilder.ChevronView) {
            SettingsContentBuilder.ChevronView chevron = (SettingsContentBuilder.ChevronView) anchor;
            popup.setOnDismissListener(() -> chevron.setOpen(false));
            WindowLayout.showMenu(popup, anchor, 0);
            chevron.setOpen(popup.isShowing());
        } else {
            WindowLayout.showMenu(popup, anchor, 0);
        }
    }

    private boolean canChangeMode() {
        if (!activity.running && !activity.isOverlaySession()) return true;
        android.widget.Toast.makeText(activity, "Stop recording before changing mode",
                android.widget.Toast.LENGTH_SHORT).show();
        return false;
    }

    private void saveMode(int minutes, boolean auto) {
        android.content.SharedPreferences.Editor changes = activity.getPrefs().edit()
                .putBoolean(BenchmarkTimer.ENABLED, minutes > 0);
        if (minutes > 0) changes.putInt(BenchmarkTimer.MINUTES, minutes)
                .putBoolean(BenchmarkTimer.AUTO, auto);
        changes.apply();
        activity.startButton.setText(SessionController.buttonLabel(activity, false));
    }

    private void showBenchmarkSettings() {
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(activity.dp(22), activity.dp(10), activity.dp(22), activity.dp(4));
        int muted = activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : AppUiStyle.MUTED;
        body.addView(activity.text("Duration in minutes", 13, false, muted));
        android.widget.EditText minutes = new android.widget.EditText(activity);
        minutes.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        minutes.setTextColor(AppUiStyle.foreground(activity));
        minutes.setBackgroundTintList(android.content.res.ColorStateList.valueOf(activity.getAppAccentColor()));
        minutes.setText(String.valueOf(BenchmarkTimer.minutes(activity.getPrefs())));
        minutes.setSelectAllOnFocus(true);
        minutes.setContentDescription("Duration in minutes");
        body.addView(minutes, new LinearLayout.LayoutParams(-1, -2));
        SettingsToggle auto = new SettingsToggle(activity);
        auto.setText("Start when overlay turns on");
        auto.setChecked(activity.getPrefs().getBoolean(BenchmarkTimer.AUTO, true));
        body.addView(auto, new LinearLayout.LayoutParams(-1, -2));
        TextView help = activity.text("", 13, false, muted);
        help.setPadding(0, activity.dp(8), 0, 0);
        body.addView(help, new LinearLayout.LayoutParams(-1, -2));
        Runnable update = () -> help.setText(auto.isChecked()
                ? "The timer starts when you turn on the overlay. ONYX saves the session and leaves the overlay on."
                : "Start recording from the overlay, notification or Monitor. The timer starts when recording begins.");
        update.run();
        auto.setOnCheckedChangeListener((v, checked) -> update.run());
        android.widget.ScrollView scroll = new android.widget.ScrollView(activity);
        scroll.addView(body);
        android.app.AlertDialog dialog = activity.darkDialogBuilder().setTitle("Benchmark")
                .setView(scroll).setNegativeButton("Cancel", null).setPositiveButton("Save", null).create();
        activity.dialogStyleManager.show(dialog, false);
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            int value;
            try { value = Integer.parseInt(minutes.getText().toString()); }
            catch (NumberFormatException ignored) { value = 0; }
            if (!BenchmarkTimer.valid(value)) {
                minutes.setError("Enter 1–1,440 minutes");
                return;
            }
            if (canChangeMode()) saveMode(value, auto.isChecked());
            dialog.dismiss();
        });
    }

    private void styleMaterialAction(Button button, boolean primary) {
        button.setTextSize(primary ? 14 : 12);
        button.setLetterSpacing(0f);
        button.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        button.setPadding(activity.dp(8), 0, activity.dp(8), 0);
        button.setAutoSizeTextTypeUniformWithConfiguration(10, primary ? 14 : 12, 1,
                android.util.TypedValue.COMPLEX_UNIT_SP);
        button.setBackgroundTintList(null);
        button.setElevation(activity.dp(primary ? 3 : 2));
        if (!primary) {
            Runnable refresh = () -> button.setBackground(AppUiStyle.monitorAction(
                    activity.getAppAccentColor(), false, activity.dp(26), activity.dp(1)));
            refresh.run();
            activity.appAccentRefreshers.add(refresh);
        }
    }

    private void buildMaterialFps(LinearLayout page) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(activity.dp(20), activity.dp(16), activity.dp(20), activity.dp(16));
        Runnable refresh = () -> card.setBackground(AppUiStyle.raisedSurface(activity.dp(28),
                activity.getAppAccentColor(), true, activity.dp(1)));
        refresh.run();
        activity.appAccentRefreshers.add(refresh);
        card.setElevation(activity.dp(4));
        LinearLayout heading = materialRow();
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.addView(metricIcon(R.drawable.ic_metric_fps, true),
                new LinearLayout.LayoutParams(activity.dp(32), activity.dp(32)));
        TextView source = activity.text("FPS", 13, true, AppUiStyle.MUTED);
        source.setMaxLines(2);
        LinearLayout.LayoutParams sourceParams = new LinearLayout.LayoutParams(0, -2, 1f);
        sourceParams.setMarginStart(activity.dp(10));
        heading.addView(source, sourceParams);
        activity.add(card, heading, 0, 6);

        TextView value = activity.text("—", 48, true, activity.getAppAccentColor());
        value.setMaxLines(1);
        activity.appAccentTextViews.add(value);
        // Keep the compact number-and-sparkline arrangement of the original UI.
        LinearLayout valueRow = materialRow();
        valueRow.setGravity(Gravity.CENTER_VERTICAL);
        valueRow.addView(value, new LinearLayout.LayoutParams(0, -2, 1f));
        activity.fps = value;
        GlassStyle.FrameGraphView graph = new GlassStyle.FrameGraphView(activity);
        LinearLayout.LayoutParams graphParams = new LinearLayout.LayoutParams(0, activity.dp(44), 1f);
        graphParams.setMarginStart(activity.dp(12));
        valueRow.addView(graph, graphParams);
        activity.add(card, valueRow, 0, 0);
        GlassStyle.TileTag tag = new GlassStyle.TileTag();
        tag.label = source;
        tag.graph = graph;
        value.setTag(tag);
        activity.add(page, card, 0, 12);
    }

    private LinearLayout materialRow() {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setClipChildren(false);
        row.setClipToPadding(false);
        return row;
    }

    private void addMaterialRow(LinearLayout page, LinearLayout row) {
        activity.add(page, row, 0, 10);
        equalHeight(row);
    }

    /** Flat text rows reuse the exact same metric views and renderer. */
    private void buildMinimalReadings(LinearLayout page) {
        activity.add(page, activity.section("Live"), 0, 4);
        activity.fps = minimalReading(page, "FPS", true);
        activity.power = minimalReading(page, "Power", false);
        activity.setPowerStateView(addStateBadge(activity.power));
        activity.cpuTile = minimalReading(page, "CPU", false);
        activity.gpuTile = minimalReading(page, "GPU", false);
        activity.current = minimalReading(page, "Current", false);
        activity.voltage = minimalReading(page, "Voltage", false);
        activity.battery = minimalReading(page, "Battery", false);
        activity.temperature = minimalReading(page, "Temp", false);
    }

    private TextView minimalReading(LinearLayout page, String label, boolean fps) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(0, activity.dp(8), 0, activity.dp(8));
        LinearLayout heading = materialRow();
        heading.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = activity.text(label, 12, true, AppUiStyle.minimalMuted(activity));
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(heading);
        TextView value = activity.text("—", fps ? 36 : 22, true,
                fps ? activity.getAppAccentColor() : Color.WHITE);
        value.setFontFeatureSettings("tnum");
        GlassStyle.TileTag tag = new GlassStyle.TileTag();
        tag.label = title;
        value.setTag(tag);
        if (fps) {
            activity.appAccentTextViews.add(value);
            LinearLayout row = materialRow();
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(value, new LinearLayout.LayoutParams(0, -2, 1f));
            GlassStyle.FrameGraphView graph = new GlassStyle.FrameGraphView(activity);
            row.addView(graph, new LinearLayout.LayoutParams(0, activity.dp(40), 1f));
            tag.graph = graph;
            card.addView(row);
        } else if ("Power".equals(label)) {
            // Keep the power value directly under its header for the state label.
            card.addView(value);
        } else {
            value.setTextSize(18);
            value.setGravity(Gravity.END);
            heading.addView(value, new LinearLayout.LayoutParams(-2, -2));
        }
        activity.add(page, card, 0, 0);
        View line = new View(activity);
        line.setBackgroundColor(AppUiStyle.minimalLine(activity));
        page.addView(line, new LinearLayout.LayoutParams(-1, activity.dp(1)));
        return value;
    }

    private void buildMaterialReadings(LinearLayout page) {
        activity.add(page, activity.text("Hardware telemetry", 18, true, Color.WHITE), 0, 10);
        LinearLayout processors = materialRow();
        activity.cpuTile = glassTile(processors, R.drawable.ic_metric_cpu, "CPU", false, false);
        activity.gpuTile = glassTile(processors, R.drawable.ic_metric_gpu, "GPU", true, false);
        addMaterialRow(page, processors);

        activity.add(page, activity.text("Battery & power", 18, true, Color.WHITE), 0, 10);
        LinearLayout power = materialRow();
        activity.power = glassTile(power, R.drawable.ic_metric_bolt, "POWER", true, false);
        activity.setPowerStateView(addStateBadge(activity.power));
        addMaterialRow(page, power);

        LinearLayout electrical = materialRow();
        activity.current = glassTile(electrical, R.drawable.ic_metric_bolt, "CURRENT", false, false);
        activity.voltage = glassTile(electrical, R.drawable.ic_metric_battery, "BATTERY VOLTAGE", true, false);
        addMaterialRow(page, electrical);

        LinearLayout battery = materialRow();
        activity.battery = glassTile(battery, R.drawable.ic_metric_battery, "BATTERY LEVEL", false, false);
        activity.temperature = glassTile(battery, R.drawable.ic_metric_temp, "TEMP", true, false);
        addMaterialRow(page, battery);
    }

    private android.widget.ImageView metricIcon(int iconRes, boolean featured) {
        android.widget.ImageView icon = new android.widget.ImageView(activity);
        icon.setImageResource(iconRes);
        icon.setScaleType(android.widget.ImageView.ScaleType.CENTER_INSIDE);
        icon.setPadding(activity.dp(6), activity.dp(6), activity.dp(6), activity.dp(6));
        Runnable refresh = () -> {
            int accent = activity.getAppAccentColor();
            icon.setColorFilter(Color.WHITE);
            icon.setBackground(AppUiStyle.solid(
                    GlassStyle.mix(AppUiStyle.CONTAINER, accent, featured ? .38f : .22f), activity.dp(12)));
        };
        refresh.run();
        activity.appAccentRefreshers.add(refresh);
        return icon;
    }

    private void equalHeight(LinearLayout row) {
        for (int i = 0; i < row.getChildCount(); i++) {
            row.getChildAt(i).getLayoutParams().height = ViewGroup.LayoutParams.MATCH_PARENT;
        }
    }

    /**
     * One glass metric card: icon + label on top, big value underneath.
     * Returns the value view.
     *
     * @param hasGrid show the accent-coloured dot grid in the bottom-right corner
     */
    private TextView glassTile(LinearLayout row, int iconRes, String label, boolean last,
                               boolean hasGrid) {
        // wrapper lets the dot grid sit in the bottom-right corner over the content
        android.widget.FrameLayout wrap = new android.widget.FrameLayout(activity);
        boolean material = activity.isMaterialUi();
        boolean featured = "POWER".equals(label);
        if (material) {
            if (featured) {
                Runnable refresh = () -> wrap.setBackground(AppUiStyle.raisedSurface(activity.dp(24),
                        activity.getAppAccentColor(), true, activity.dp(1)));
                refresh.run();
                activity.appAccentRefreshers.add(refresh);
            } else {
                wrap.setBackground(AppUiStyle.raisedSurface(activity.dp(24), AppUiStyle.MUTED, false, activity.dp(1)));
            }
            wrap.setElevation(activity.dp(featured ? 3 : 2));
        } else {
            wrap.setBackground(activity.glassBg(16));
        }

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(activity.dp(14), activity.dp(material ? 14 : 11),
                activity.dp(14), activity.dp(material ? 16 : 12));
        wrap.addView(card, new android.widget.FrameLayout.LayoutParams(-1, -2));

        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setMinimumHeight(activity.dp(20));

        android.widget.ImageView icon = material ? metricIcon(iconRes, featured) : new android.widget.ImageView(activity);
        if (!material) {
            icon.setImageResource(iconRes);
            icon.setColorFilter(GlassStyle.MUTED);
        }
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(activity.dp(material ? 28 : 14),
                activity.dp(material ? 28 : 14));
        ip.rightMargin = activity.dp(material ? 8 : 6);
        header.addView(icon, ip);

        TextView title = activity.text(label, material ? 11 : 10, true,
                material ? AppUiStyle.MUTED : GlassStyle.MUTED);
        if (material) title.setMaxLines(2);
        else title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setLetterSpacing(0.02f);
        header.addView(title, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView valueView = activity.text("—", material ? (featured ? 32 : 23) : 24, true, Color.WHITE);
        valueView.setMaxLines(1);
        if (material) {
            // Fixed type size avoids repeated auto-size searches on live readings.
            valueView.setMinHeight(activity.dp(34));
        }
        valueView.setPadding(0, activity.dp(material ? 10 : 4), 0, 0);

        GlassStyle.TileTag tag = new GlassStyle.TileTag();
        tag.label = title;
        if (hasGrid && !activity.isMaterialUi()) {
            GlassStyle.DotMatrixView matrix = new GlassStyle.DotMatrixView(activity);
            android.widget.FrameLayout.LayoutParams mp =
                    new android.widget.FrameLayout.LayoutParams(activity.dp(26), activity.dp(40));
            mp.gravity = Gravity.BOTTOM | Gravity.END;
            mp.rightMargin = activity.dp(12);
            mp.bottomMargin = activity.dp(11);
            wrap.addView(matrix, mp);
            tag.matrix = matrix;
        }
        valueView.setTag(tag);

        card.addView(header);
        card.addView(valueView);

        if (label.equals("FPS")) {
            GlassStyle.FrameGraphView graph = new GlassStyle.FrameGraphView(activity);
            android.widget.FrameLayout.LayoutParams gp =
                    new android.widget.FrameLayout.LayoutParams(activity.dp(88), activity.dp(30));
            gp.gravity = Gravity.BOTTOM | Gravity.END;
            gp.rightMargin = activity.dp(12);
            gp.bottomMargin = activity.dp(12);
            wrap.addView(graph, gp);
            tag.graph = graph;
        }

        // FPS keeps the accent colour like the reference design
        if (label.equals("FPS")) {
            valueView.setTextColor(activity.getAppAccentColor());
            activity.appAccentTextViews.add(valueView);
        }

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        if (!last) lp.rightMargin = activity.dp(8);
        row.addView(wrap, lp);
        return valueView;
    }

    /** CHARGING / DISCHARGING pill in the header row of the power card. */
    private TextView addStateBadge(TextView powerValue) {
        LinearLayout card = (LinearLayout) powerValue.getParent();
        LinearLayout header = (LinearLayout) card.getChildAt(0);

        TextView badge = activity.text("—", activity.isMaterialUi() ? 10 : 8, true,
                activity.isMaterialUi() ? AppUiStyle.MUTED : GlassStyle.MUTED);
        badge.setSingleLine(true);
        badge.setAllCaps(true);
        badge.setLetterSpacing(0.04f);
        badge.setPadding(activity.dp(6), activity.dp(2), activity.dp(6), activity.dp(2));
        header.addView(badge);
        return badge;
    }
}
