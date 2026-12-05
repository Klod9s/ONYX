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

        // BACKGROUND ACTIVITY CARD
        LinearLayout backgroundCard = new LinearLayout(activity);
        backgroundCard.setOrientation(LinearLayout.VERTICAL);
        backgroundCard.setPadding(
                activity.dp(16), activity.dp(16), activity.dp(16), activity.dp(16));
        backgroundCard.setBackground(activity.cardBg(16));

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
        LinearLayout checkCard = new LinearLayout(activity);
        checkCard.setOrientation(LinearLayout.VERTICAL);
        checkCard.setPadding(
                activity.dp(16), activity.dp(16), activity.dp(16), activity.dp(16));
        checkCard.setBackground(activity.cardBg(16));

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
        terminalBg.setColor(activity.isMaterialUi() ? AppUiStyle.BACKGROUND : Color.rgb(8, 11, 15));
        terminalBg.setCornerRadius(activity.dp(activity.isMaterialUi() ? 18 : 10));
        terminalBg.setStroke(activity.dp(1), activity.isMaterialUi() ? AppUiStyle.OUTLINE : Color.rgb(38, 46, 58));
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
                int dash = Color.rgb(105, 118, 135);
                int dot = Color.rgb(230, 190, 110);

                // Legend: one row, three fixed-width cells. Text that does not
                // fit wraps inside its own cell instead of pushing the next
                // entry out of place.
                String[] legendMarks = {"✓", "●", "–"};
                String[] legendLabels = {"supported", "test in a game", "not available"};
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
                    labelView.setTextColor(Color.rgb(145, 158, 175));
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
                        labelColor = Color.rgb(210, 220, 232);
                    } else if (row.state == DeviceCapabilityCheck.UNTESTED) {
                        mark = "●";
                        markColor = dot;
                        labelColor = Color.rgb(210, 220, 232);
                    } else {
                        mark = "–";
                        markColor = dash;
                        labelColor = dash;
                    }

                    // Two columns (left a little wider so the longest label
                    // fits on one line): label centered in the left one,
                    // indicator centered in the right one.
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
                    name.setSingleLine(true);
                    name.setPadding(activity.dp(44), 0, 0, 0);   // indent labels like the reference
                    lineRow.addView(name, new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

                    TextView markView = new TextView(activity);
                    markView.setText(mark);
                    markView.setTextSize(13);
                    markView.setTextColor(markColor);
                    markView.setGravity(Gravity.CENTER);
                    markView.setTypeface(android.graphics.Typeface.MONOSPACE);
                    lineRow.addView(markView, new LinearLayout.LayoutParams(
                            activity.dp(100), LinearLayout.LayoutParams.WRAP_CONTENT));  // marks centered in a wide right column

                    checkResults.addView(lineRow, new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT));
                }

                // Explain the one state that isn't pass/fail.
                TextView hint = new TextView(activity);
                hint.setText("Frame pacing needs a game open — start a session "
                        + "in a game to confirm it.");
                hint.setTextSize(11);
                hint.setTextColor(Color.rgb(145, 158, 175));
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
        addHardwarePathScan(checkCard);
        LinearLayout.LayoutParams diagnosticsDivider = rowDividerParams();
        diagnosticsDivider.topMargin = activity.dp(14);
        diagnosticsDivider.bottomMargin = activity.dp(12);
        checkCard.addView(rowDivider(), diagnosticsDivider);
        addInfoSectionHeader(checkCard, "HARDWARE DIAGNOSTICS",
                "Generate a read-only CPU/GPU compatibility report with raw sensor values, "
                        + "frequency tables and parser results. Review the report before sharing it "
                        + "with the developer. This does not change the active hardware profile.", false);
        checkCard.addView(new HardwareDiagnosticsSettings(activity).build());

        LinearLayout.LayoutParams experimentDivider = rowDividerParams();
        experimentDivider.topMargin = activity.dp(14);
        experimentDivider.bottomMargin = activity.dp(12);
        checkCard.addView(rowDivider(), experimentDivider);
        activity.add(checkCard, plainSection("MONITORING COMPATIBILITY"), 0, 8);
        android.widget.CheckBox binderFps = new android.widget.CheckBox(activity);
        binderFps.setText("Direct Binder FPS transport");
        binderFps.setTextColor(Color.WHITE);
        binderFps.setTextSize(12);
        binderFps.setGravity(Gravity.CENTER_VERTICAL);
        binderFps.setPadding(0, activity.dp(3), 0, activity.dp(3));
        binderFps.setButtonTintList(android.content.res.ColorStateList.valueOf(activity.getAppAccentColor()));
        activity.appAccentCheckBoxes.add(binderFps);
        binderFps.setChecked(activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean(ExperimentalLatencyTransport.PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED));
        binderFps.setOnCheckedChangeListener((button, enabled) ->
                activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                        .edit().putBoolean(ExperimentalLatencyTransport.PREF, enabled).apply());
        addInfoRow(activity, checkCard, binderFps, "Direct Binder latency",
                "Use direct read-only SurfaceFlinger Binder dumps instead of launching dumpsys "
                        + "for each latency poll. ONYX validates timestamps and automatically falls back "
                        + "if unavailable. Enabled by default; disable only if FPS becomes unreliable.", 0);

        android.widget.CheckBox binderForeground = new android.widget.CheckBox(activity);
        binderForeground.setText("Direct Binder foreground lookup");
        binderForeground.setTextColor(Color.WHITE);
        binderForeground.setTextSize(12);
        binderForeground.setGravity(Gravity.CENTER_VERTICAL);
        binderForeground.setPadding(0, activity.dp(3), 0, activity.dp(3));
        binderForeground.setButtonTintList(android.content.res.ColorStateList.valueOf(activity.getAppAccentColor()));
        activity.appAccentCheckBoxes.add(binderForeground);
        binderForeground.setChecked(activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean(ExperimentalForegroundTransport.PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED));
        binderForeground.setOnCheckedChangeListener((button, enabled) ->
                activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                        .edit().putBoolean(ExperimentalForegroundTransport.PREF, enabled).apply());
        addInfoRow(activity, checkCard, binderForeground, "Direct Binder foreground lookup",
                "Avoid subprocesses for foreground app checks. "
                + "Verifies against the existing lookup on app changes and periodically. Enabled by default.", 0);

        android.widget.CheckBox structuredForeground = new android.widget.CheckBox(activity);
        structuredForeground.setText("Structured foreground lookup");
        structuredForeground.setTextColor(Color.WHITE);
        structuredForeground.setTextSize(12);
        structuredForeground.setGravity(Gravity.CENTER_VERTICAL);
        structuredForeground.setPadding(0, activity.dp(3), 0, activity.dp(3));
        structuredForeground.setButtonTintList(android.content.res.ColorStateList.valueOf(activity.getAppAccentColor()));
        activity.appAccentCheckBoxes.add(structuredForeground);
        structuredForeground.setChecked(activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean(StructuredForegroundQuery.PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED));
        structuredForeground.setOnCheckedChangeListener((button, enabled) ->
                activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                        .edit().putBoolean(StructuredForegroundQuery.PREF, enabled).apply());
        addInfoRow(activity, checkCard, structuredForeground, "Structured Binder foreground lookup",
                "Query focused task information directly without a text dump. "
                + "Checks the previous foreground method on app changes and regularly. "
                + "Task focus may differ from window focus; disable if app switching becomes inaccurate. Enabled by default.", 0);

        android.widget.CheckBox taskListener = new android.widget.CheckBox(activity);
        taskListener.setText("Task change listener");
        taskListener.setTextColor(Color.WHITE);
        taskListener.setTextSize(12);
        taskListener.setGravity(Gravity.CENTER_VERTICAL);
        taskListener.setPadding(0, activity.dp(3), 0, activity.dp(3));
        taskListener.setButtonTintList(android.content.res.ColorStateList.valueOf(activity.getAppAccentColor()));
        activity.appAccentCheckBoxes.add(taskListener);
        taskListener.setChecked(activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean(StructuredForegroundQuery.EVENT_PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED));
        taskListener.setOnCheckedChangeListener((button, enabled) ->
                activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                        .edit().putBoolean(StructuredForegroundQuery.EVENT_PREF, enabled).apply());
        addInfoRow(activity, checkCard, taskListener, "Task change listener",
                "Android 12+. Requires structured Binder foreground lookup. "
                + "Task callbacks invalidate the cache; periodic queries and the original foreground checks "
                + "remain as safety nets. Enabled by default on supported devices.", 0);

        android.widget.CheckBox eagerForeground = new android.widget.CheckBox(activity);
        eagerForeground.setText("Eager foreground refresh");
        eagerForeground.setTextColor(Color.WHITE);
        eagerForeground.setTextSize(12);
        eagerForeground.setGravity(Gravity.CENTER_VERTICAL);
        eagerForeground.setPadding(0, activity.dp(3), 0, activity.dp(3));
        eagerForeground.setButtonTintList(android.content.res.ColorStateList.valueOf(activity.getAppAccentColor()));
        activity.appAccentCheckBoxes.add(eagerForeground);
        eagerForeground.setChecked(activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean(StructuredForegroundQuery.EAGER_PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED));
        eagerForeground.setOnCheckedChangeListener((button, enabled) ->
                activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                        .edit().putBoolean(StructuredForegroundQuery.EAGER_PREF, enabled).apply());
        addInfoRow(activity, checkCard, eagerForeground, "Eager task change refresh",
                "Requires structured foreground lookup and the task change listener. "
                + "Debounces task changes for 120 ms (350 ms max wait) and wakes a background foreground lookup. "
                + "Periodic checks remain enabled. Enabled by default.", 0);

        android.widget.CheckBox performanceTiming = new android.widget.CheckBox(activity);
        performanceTiming.setText("Performance timing logs (diagnostics)");
        performanceTiming.setTextColor(Color.WHITE);
        performanceTiming.setTextSize(12);
        performanceTiming.setGravity(Gravity.CENTER_VERTICAL);
        performanceTiming.setPadding(0, activity.dp(3), 0, activity.dp(3));
        performanceTiming.setButtonTintList(android.content.res.ColorStateList.valueOf(activity.getAppAccentColor()));
        activity.appAccentCheckBoxes.add(performanceTiming);
        performanceTiming.setChecked(activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean(PerformanceTimings.PREF, false));
        performanceTiming.setOnCheckedChangeListener((button, enabled) ->
                activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                        .edit().putBoolean(PerformanceTimings.PREF, enabled).apply());
        addInfoRow(activity, checkCard, performanceTiming, "Performance timing logs",
                "Log aggregate FPS and foreground round-trip times, plus Root helper waiting "
                + "and execution times. Disable for ordinary monitoring.", 0);

        LinearLayout appAppearanceCard = new LinearLayout(activity);
        appAppearanceCard.setOrientation(LinearLayout.VERTICAL);
        appAppearanceCard.setPadding(
                activity.dp(16), activity.dp(16), activity.dp(16), activity.dp(16));

        android.graphics.drawable.GradientDrawable appCardBg =
                new android.graphics.drawable.GradientDrawable();

        appCardBg.setColor(Color.rgb(25, 32, 42));
        appCardBg.setCornerRadius(activity.dp(16));
        appCardBg.setStroke(activity.dp(1), Color.rgb(43, 52, 65));

        appAppearanceCard.setBackground(activity.cardBg(16));

        activity.add(appAppearanceCard, plainSection("APP UI STYLE"), 0, 8);
        android.widget.RadioGroup uiStyles = new android.widget.RadioGroup(activity);
        uiStyles.setOrientation(LinearLayout.HORIZONTAL);
        final String[] styleValues = {AppUiStyle.ONYX, AppUiStyle.MATERIAL};
        for (String styleValue : styleValues) {
            android.widget.RadioButton option = new android.widget.RadioButton(activity);
            option.setId(View.generateViewId());
            option.setText(AppUiStyle.label(styleValue));
            option.setTextSize(14);
            option.setTextColor(Color.WHITE);
            option.setMinimumHeight(activity.dp(48));
            option.setButtonTintList(android.content.res.ColorStateList.valueOf(activity.getAppAccentColor()));
            option.setTag(styleValue);
            activity.appAccentRadioButtons.add(option);
            uiStyles.addView(option, new android.widget.RadioGroup.LayoutParams(0, -2, 1f));
            if (styleValue.equals(AppUiStyle.selected(activity))) uiStyles.check(option.getId());
        }
        TextView uiHint = activity.text("Changes app appearance only. Reopen ONYX to apply.", 12,
                false, activity.isMaterialUi() ? AppUiStyle.MUTED : Color.rgb(155, 174, 194));
        if (AppUiStyle.MATERIAL.equals(AppUiStyle.selected(activity)) != activity.isMaterialUi()) {
            uiHint.setText("Style saved. Reopen ONYX after finishing any recording to apply.");
        }
        activity.add(appAppearanceCard, uiStyles, 0, 4);
        activity.add(appAppearanceCard, uiHint, 0, 16);
        uiStyles.setOnCheckedChangeListener((group, checkedId) -> {
            View option = group.findViewById(checkedId);
            if (option == null || !(option.getTag() instanceof String)) return;
            String styleValue = AppUiStyle.normalize((String) option.getTag());
            activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                    .edit().putString(AppUiStyle.PREF, styleValue).apply();
            boolean pending = AppUiStyle.MATERIAL.equals(styleValue) != activity.isMaterialUi();
            uiHint.setText(pending
                    ? "Style saved. Reopen ONYX after finishing any recording to apply."
                    : "Selected style is active. Changes app appearance only.");
        });

        activity.add(appAppearanceCard, plainSection("APP ACCENT COLOR"), 0, 8);

        LinearLayout appColorRow = new LinearLayout(activity);
        appColorRow.setOrientation(LinearLayout.HORIZONTAL);

        String[] appColorNames = {"ONYX", "EMERALD", "VIOLET", "CRIMSON", "CUSTOM"};
        int[] appColors = {
                Color.rgb(69, 168, 245),
                Color.rgb(101, 214, 165),
                Color.rgb(167, 139, 250),
                Color.rgb(241, 107, 117),
                0   // custom
        };

        for (int i = 0; i < appColorNames.length; i++) {
            final boolean isCustom = i == 4;
            final int presetColor = appColors[i];
            boolean isSelected = !isCustom && activity.getAppAccentColor() == presetColor;

            // Tile
            LinearLayout tile = new LinearLayout(activity);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER);
            tile.setPadding(activity.dp(2), activity.dp(12), activity.dp(2), activity.dp(10));

            android.graphics.drawable.GradientDrawable tileBg =
                    new android.graphics.drawable.GradientDrawable();
            tileBg.setColor(activity.isMaterialUi() ? (isSelected ? AppUiStyle.accentContainer(activity.getAppAccentColor()) : AppUiStyle.CONTAINER) : Color.rgb(30, 38, 49));
            tileBg.setCornerRadius(activity.dp(activity.isMaterialUi() ? 18 : 12));
            tileBg.setStroke(activity.dp(isSelected ? 2 : 1),
                    isSelected ? activity.getAppAccentColor() : (activity.isMaterialUi() ? AppUiStyle.OUTLINE : Color.rgb(55, 65, 80)));
            tile.setBackground(tileBg);

            // Circle + check
            android.widget.FrameLayout swatchFrame = new android.widget.FrameLayout(activity);

            View circle = new View(activity);
            android.graphics.drawable.GradientDrawable circleBg =
                    new android.graphics.drawable.GradientDrawable();
            circleBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            if (isCustom) {
                circleBg.setGradientType(
                        android.graphics.drawable.GradientDrawable.SWEEP_GRADIENT);
                circleBg.setColors(new int[]{Color.RED, Color.YELLOW, Color.GREEN,
                        Color.CYAN, Color.BLUE, Color.MAGENTA, Color.RED});
            } else {
                circleBg.setColor(presetColor);
            }
            circle.setBackground(circleBg);
            swatchFrame.addView(circle,
                    new android.widget.FrameLayout.LayoutParams(activity.dp(30), activity.dp(30)));

            TextView check = new TextView(activity);
            check.setText("✓");
            check.setTextSize(16);
            check.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            check.setIncludeFontPadding(false);
            check.setTextColor(Color.WHITE);
            check.setGravity(Gravity.CENTER);
            check.setVisibility(isSelected ? View.VISIBLE : View.GONE);
            swatchFrame.addView(check,
                    new android.widget.FrameLayout.LayoutParams(activity.dp(30), activity.dp(30)));

            tile.addView(swatchFrame, new LinearLayout.LayoutParams(activity.dp(30), activity.dp(30)));

            // Label
            TextView name = activity.text(appColorNames[i], 9, true, Color.WHITE);
            name.setSingleLine(true);
            name.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            nameParams.topMargin = activity.dp(8);
            tile.addView(name, nameParams);

            if (isCustom) {
                activity.customColorButtonBg = tileBg;
                activity.customColorCheck = check;
                activity.customRainbowDrawable = circleBg;
                tile.setOnClickListener(v -> activity.showCustomAppColorPicker());
            } else {
                activity.appColorOptions.add(tile);
                activity.appColorChecks.add(check);
                activity.appColorPillBackgrounds.add(tileBg);
                tile.setOnClickListener(v -> {
                    activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                            .edit()
                            .putInt("app_accent_color", presetColor)
                            .apply();
                    activity.updateAppAccentColor();
                    activity.refreshOverlayColorRows();
                    activity.updateAppColorSelection();
                });
            }

            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            tp.setMargins(i == 0 ? 0 : activity.dp(4), 0, i == 4 ? 0 : activity.dp(4), 0);
            appColorRow.addView(tile, tp);
        }

        activity.add(appAppearanceCard, appColorRow, 0, 12);

        android.widget.CheckBox allowAnimations = new android.widget.CheckBox(activity);
        allowAnimations.setText("Allow animations");
        allowAnimations.setTextColor(Color.WHITE);
        allowAnimations.setTextSize(13);
        allowAnimations.setGravity(Gravity.CENTER_VERTICAL);
        allowAnimations.setPadding(0, activity.dp(4), 0, activity.dp(4));
        allowAnimations.setButtonTintList(android.content.res.ColorStateList.valueOf(
                activity.getAppAccentColor()));
        activity.appAccentCheckBoxes.add(allowAnimations);
        allowAnimations.setChecked(activity.getSharedPreferences(
                        "app_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean("allow_animations", true));
        allowAnimations.setOnCheckedChangeListener((button, enabled) -> {
            activity.getSharedPreferences("app_settings", android.content.Context.MODE_PRIVATE)
                    .edit().putBoolean("allow_animations", enabled).apply();
            activity.setAnimationsEnabled(enabled);
        });
        activity.add(appAppearanceCard, allowAnimations, 0, 0);

        // OVERLAY APPEARANCE CARD
        LinearLayout overlayAppearanceCard = new LinearLayout(activity);
        overlayAppearanceCard.setOrientation(LinearLayout.VERTICAL);
        overlayAppearanceCard.setPadding(
                activity.dp(16), activity.dp(16), activity.dp(16), activity.dp(16));

        android.graphics.drawable.GradientDrawable overlayCardBg =
                new android.graphics.drawable.GradientDrawable();

        overlayCardBg.setColor(Color.rgb(25, 32, 42));
        overlayCardBg.setCornerRadius(activity.dp(16));
        overlayCardBg.setStroke(activity.dp(1), Color.rgb(43, 52, 65));

        overlayAppearanceCard.setBackground(activity.cardBg(16));

        activity.overlayColorRefreshers.clear();
        // Freeze all legacy custom-layout palettes before the built-in colors can change.
        CustomOverlayStore.preserveReferencedLayouts(activity, activity.getPrefs());
        for (int style : CustomOverlayStore.savedStyles(activity.getPrefs())) {
            CustomOverlayStore.load(activity.getPrefs(), style);
        }
        overlayColors = new LinearLayout(activity);
        overlayColors.setOrientation(LinearLayout.VERTICAL);
        addInfoRow(activity, overlayAppearanceCard, plainSection("OVERLAY ACCENT COLOR"),
                "Overlay accent color", "Custom layout colors and background opacity are edited in Overlay Builder. "
                        + "These color presets apply to Classic and Strip.", 8);
        overlayAppearanceCard.addView(overlayColors);
        activity.addOverlayColorRow(overlayColors, "overlay_accent_color",
                Color.rgb(69, 168, 245), "Custom Accent Color", 8);
        activity.addOverlayDivider(overlayColors);

        activity.add(overlayColors, plainSection("OVERLAY TEXT COLOR"), 0, 8);
        activity.addOverlayColorRow(overlayColors, "overlay_text_color",
                Color.WHITE, "Custom Text Color", 8);
        activity.addOverlayDivider(overlayColors);

        activity.add(overlayColors, plainSection("OVERLAY BACKGROUND COLOR"), 0, 8);
        activity.addOverlayColorRow(overlayColors, "overlay_background_color",
                Color.rgb(20, 25, 32), "Custom Background Color", 0);

        // ANALYSIS DISPLAY OPTIONS
        LinearLayout analysisDisplayCard = new LinearLayout(activity);
        analysisDisplayCard.setOrientation(LinearLayout.VERTICAL);
        analysisDisplayCard.setPadding(
                activity.dp(16), activity.dp(16), activity.dp(16), activity.dp(12));
        analysisDisplayCard.setBackground(activity.cardBg(16));

        addInfoSectionHeader(analysisDisplayCard, "ANALYSIS DISPLAY",
                "Choose which visual indicators appear in Session Analysis and Comparison. "
                        + "Turning off thermal throttling also stops saving thermal status to new sessions.",
                false);

        android.widget.CheckBox showThermalThrottling =
                new android.widget.CheckBox(activity);
        showThermalThrottling.setText("Show thermal throttling");
        showThermalThrottling.setTextColor(Color.WHITE);
        showThermalThrottling.setTextSize(12);
        showThermalThrottling.setGravity(Gravity.CENTER_VERTICAL);
        showThermalThrottling.setPadding(0, activity.dp(3), 0, activity.dp(3));
        showThermalThrottling.setButtonTintList(
                android.content.res.ColorStateList.valueOf(activity.getAppAccentColor()));
        activity.appAccentCheckBoxes.add(showThermalThrottling);
        showThermalThrottling.setChecked(activity.getSharedPreferences(
                        "app_settings", android.content.Context.MODE_PRIVATE)
                .getBoolean("show_thermal_throttling", true));
        showThermalThrottling.setOnCheckedChangeListener((button, enabled) ->
                activity.getSharedPreferences(
                                "app_settings", android.content.Context.MODE_PRIVATE)
                        .edit().putBoolean("show_thermal_throttling", enabled).apply());
        activity.add(analysisDisplayCard, showThermalThrottling, 0, 0);

        // DATA COLLECTION OPTIONS
        LinearLayout dataCollectionCard = new LinearLayout(activity);
        dataCollectionCard.setOrientation(LinearLayout.VERTICAL);
        dataCollectionCard.setPadding(
                activity.dp(16), activity.dp(16), activity.dp(16), activity.dp(12));
        dataCollectionCard.setBackground(activity.cardBg(16));

        addInfoSectionHeader(dataCollectionCard, "DATA COLLECTION",
                "Choose exactly which metrics are saved to session files and shown in Session Analysis and Session Comparison. "
                        + "Disabled metrics are not stored or collected. Existing sessions are unchanged.\n\n"
                        + "Frame pacing needs SurfaceFlinger frame timestamps, which most games provide. "
                        + "Without them FPS still works, but frame time, hitches and jank are unavailable.");

        addDataCollectionCategory(dataCollectionCard, "FPS & FRAME PACING",
                new String[][]{
                        {"FPS", SessionDataPreferences.FPS_VALUE},
                        {"Frame pacing summary (all metrics)", SessionDataPreferences.FRAME_PACING}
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
            addRowDividers(overlayCard);
        }

        addGroup(content, "appearance", "APPEARANCE", true,
                () -> {
                    String accent = "Custom";
                    int current = activity.getAppAccentColor();
                    for (int i = 0; i < appColorNames.length - 1; i++) {
                        if (appColors[i] == current) {
                            String n = appColorNames[i];
                            accent = n.charAt(0) + n.substring(1).toLowerCase(java.util.Locale.US);
                            break;
                        }
                    }
                    boolean anim = activity.getSharedPreferences(
                                    "app_settings", android.content.Context.MODE_PRIVATE)
                            .getBoolean("allow_animations", true);
                    return AppUiStyle.label(AppUiStyle.selected(activity)) + " · " + accent + " accent · animations " + (anim ? "on" : "off");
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
                dataCollectionCard, analysisDisplayCard);

        addGroup(content, "backup", "BACKUP & RESTORE", false,
                () -> "Export or restore your ONYX configuration",
                AppBackupSettings.build(activity));

        addGroup(content, "advanced", "ADVANCED", false,
                () -> "Device check · Hardware diagnostics · Background activity",
                checkCard, backgroundCard);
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
            if (i > 0) {
                View prev = sections[i - 1];
                boolean afterRow = false;
                if (prev instanceof LinearLayout) {
                    LinearLayout prevCard = (LinearLayout) prev;
                    afterRow = prevCard.getChildCount() > 0
                            && prevCard.getChildAt(prevCard.getChildCount() - 1)
                            instanceof android.widget.CheckBox;
                }
                View line = new View(activity);
                line.setBackgroundColor(activity.isMaterialUi() ? AppUiStyle.OUTLINE : Color.rgb(43, 52, 65));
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
        if (activity.isMaterialUi()) {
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
    private static final class ChevronView extends View {
        private final android.graphics.Paint paint = new android.graphics.Paint(
                android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private final float density;
        private boolean open;

        ChevronView(android.content.Context context, float density) {
            super(context);
            this.density = density;
            paint.setStyle(android.graphics.Paint.Style.STROKE);
            paint.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            paint.setStrokeJoin(android.graphics.Paint.Join.ROUND);
            paint.setStrokeWidth(2f * density);
            paint.setColor(context instanceof MainActivity && ((MainActivity) context).isMaterialUi()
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
            float halfW = 7f * density;   // wide
            float halfH = 3.5f * density;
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
            addView(icon, new LayoutParams(activity.dp(18), activity.dp(18)));

            label = new TextView(activity);
            label.setText(text);
            label.setTextSize(13);
            label.setTypeface(activity.isMaterialUi() ? Typeface.create("sans-serif-medium", Typeface.NORMAL) : Typeface.DEFAULT_BOLD);
            label.setAllCaps(false);
            label.setSingleLine(true);
            LayoutParams lp = new LayoutParams(
                    LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            lp.setMarginStart(activity.dp(8));
            addView(label, lp);

            activity.appAccentRefreshers.add(this::refreshAccent);
            refreshAccent();
        }

        private void refreshAccent() {
            int accent = activity.getAppAccentColor();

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
        line.setBackgroundColor(activity.isMaterialUi() ? AppUiStyle.OUTLINE : Color.rgb(35, 44, 56));
        return line;
    }

    private LinearLayout.LayoutParams rowDividerParams() {
        return new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, activity.dp(1)));
    }

    // One thin divider between neighbouring checkbox rows.
    private void addRowDividers(LinearLayout card) {
        for (int i = card.getChildCount() - 1; i > 0; i--) {
            if (card.getChildAt(i) instanceof android.widget.CheckBox
                    && card.getChildAt(i - 1) instanceof android.widget.CheckBox) {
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
        header.addView(sectionTitle, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        header.addView(createInfoIcon(activity, title, message), infoIconParams(activity));
        activity.add(parent, header, 0, 8);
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
                if (messageView != null) messageView.setTextColor(Color.WHITE);
                int titleId = activity.getResources().getIdentifier(
                        "alertTitle", "id", "android");
                TextView titleView = titleId != 0
                        ? dialog.findViewById(titleId) : null;
                if (titleView != null) titleView.setTextColor(Color.WHITE);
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
        activity.add(parent, plainSection(category), 0, 6);
        for (int i = 0; i < options.length; i++) {
            if (i > 0) parent.addView(rowDivider(), rowDividerParams());
            addDataCollectionOption(parent, options[i][0], options[i][1], legacyCategory);
        }
    }

    private void addDataCollectionSpacer(LinearLayout parent) {
        View spacer = new View(activity);
        parent.addView(spacer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, activity.dp(10)));
    }

    private void addDataCollectionOption(
            LinearLayout parent, String title, String key, String legacyCategory) {
        android.widget.CheckBox option = new android.widget.CheckBox(activity);
        option.setText(title);
        option.setTextColor(Color.WHITE);
        option.setTextSize(12);
        option.setGravity(Gravity.CENTER_VERTICAL);
        option.setMinHeight(0);
        option.setMinimumHeight(0);
        option.setPadding(0, activity.dp(6), 0, activity.dp(6));
        option.setButtonTintList(
                android.content.res.ColorStateList.valueOf(activity.getAppAccentColor()));
        activity.appAccentCheckBoxes.add(option); // recolours live when the accent changes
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

    private final java.util.LinkedHashMap<String, android.widget.CheckBox> metricBoxes =
            new java.util.LinkedHashMap<>();
    private TextView scanStatus;
    private ActionButton scanButton;
    private android.widget.ProgressBar scanProgress;
    private TextView scanProgressText;

    private void addHardwarePathScan(LinearLayout card) {
        LinearLayout.LayoutParams dividerParams = rowDividerParams();
        dividerParams.topMargin = activity.dp(14);
        dividerParams.bottomMargin = activity.dp(12);
        card.addView(rowDivider(), dividerParams);

        addInfoSectionHeader(card, "HARDWARE PATH SCAN",
                "The check above shows which metrics ONYX can read. This scan goes one step further: "
                        + "it tests the individual sensor files on your device and saves the ones that work, "
                        + "so dead ones stop being polled. It only reads files, never writes, "
                        + "and only runs when you start it.",
                false);

        scanStatus = scanNote("", Color.rgb(210, 220, 232));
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
    void refreshHardwareProfileUi() {
        if (scanStatus != null) {
            String mode = activity.monitoringEngine.getMonitoringMode();
            scanStatus.setText(HardwareScanSummary.status(
                    mode, HardwarePathProfileManager.get(activity).active(mode)));
        }
        for (java.util.Map.Entry<String, android.widget.CheckBox> e : metricBoxes.entrySet()) {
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

    private void refreshOverlayMetricAvailability() {
        boolean custom = CustomOverlayLayout.isCustom(activity.getPrefs().getInt("overlay_style", 0));
        if (overlayColors != null) setControlsEnabled(overlayColors, !custom);
        if (activity.overlayOpacityLabel != null) activity.overlayOpacityLabel.setAlpha(custom ? .45f : 1f);
        if (activity.overlayOpacitySlider != null) {
            activity.overlayOpacitySlider.setEnabled(!custom);
            activity.overlayOpacitySlider.setAlpha(custom ? .45f : 1f);
        }
        LinearLayout card = activity.overlaySettingsCard;
        if (card != null) {
            for (int i = 0; i < card.getChildCount(); i++) {
                View child = card.getChildAt(i);
                if (!(child instanceof android.widget.CheckBox)) continue;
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
    private void setBoxAvailability(android.widget.CheckBox box, String metric) {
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