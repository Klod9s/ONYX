package com.onyx.perfmonitor;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Builds the whole analysis layout (info card, frame pacing, charts, battery drain)
 * for one SessionData. Used by the single analysis screen and the compare screen.
 *
 * Usage:
 *   LinearLayout content = new AnalysisContentBuilder(context, data).build();
 *   // compare pane: new AnalysisContentBuilder(context, data)
 *   //                   .showHeader(false).chartHeightDp(160).build();
 */
public class AnalysisContentBuilder {

    private final Context context;
    private final SessionData d;
    private final boolean material, minimal;

    private boolean showHeader = true;
    private int chartHeightDp = 180;
    private float contentScale = 1f;

    private PrecomputedSummary precomputedSummary;

    /** Immutable heavy statistics computed off the UI thread. */
    public static final class PrecomputedSummary {
        final FramePacingSummaryCalculator.Result frameSummary;
        final double onePercentLow;
        final double worstOnePercentLow;
        final double fpsStability;
        final SessionEfficiency efficiency;
        final String apps, sources;
        final FrameChartData chart;

        private PrecomputedSummary(
                FramePacingSummaryCalculator.Result frameSummary,
                double onePercentLow,
                double worstOnePercentLow,
                double fpsStability, SessionEfficiency efficiency, String apps, String sources, FrameChartData chart) {
            this.chart = chart;
            this.frameSummary = frameSummary;
            this.onePercentLow = onePercentLow;
            this.worstOnePercentLow = worstOnePercentLow;
            this.fpsStability = fpsStability;
            this.efficiency = efficiency;
            this.apps = apps;
            this.sources = sources;
        }

        public static PrecomputedSummary compute(SessionData d) {
            return compute(d, true, true, true);
        }

        static PrecomputedSummary compute(SessionData d, Context context) {
            return compute(d, AnalysisDisplayPreferences.visible(context, AnalysisDisplayPreferences.EFFICIENCY),
                    AnalysisDisplayPreferences.visible(context, AnalysisDisplayPreferences.METADATA),
                    AnalysisDisplayPreferences.visible(context, AnalysisDisplayPreferences.FRAMES));
        }

        private static PrecomputedSummary compute(SessionData d, boolean efficiencyVisible, boolean metadataVisible, boolean framesVisible) {
            FramePacingSummaryCalculator.Result frameSummary = null;
            double onePercentLow = -1;
            double worstOnePercentLow = -1;

            if (OnyxNative.isAvailable() && !d.frameIntervalsMs.isEmpty()) {
                int[] gaps = null;
                int gapCount = 0;
                if (!d.frameCaptureGapIndices.isEmpty()) {
                    gaps = new int[d.frameCaptureGapIndices.size()];
                    for (Integer idx : d.frameCaptureGapIndices) {
                        if (idx != null && idx >= 0) gaps[gapCount++] = idx;
                    }
                }
                double[] stats = OnyxNative.tryComputeFrameStats(
                        d.frameIntervalsMs.rawArray(), d.frameIntervalsMs.size(),
                        d.frameIntervalRefreshPeriodsMs.rawArray(), d.frameIntervalRefreshPeriodsMs.size(),
                        gaps, gapCount, 0.01, 1000);
                if (stats != null && stats.length == 11) {
                    frameSummary = new FramePacingSummaryCalculator.Result(
                            stats[0], stats[1], (int) stats[2], (int) stats[3], (int) stats[4],
                            (int) stats[5], stats[6], (int) stats[7], (int) stats[8]);
                    onePercentLow = stats[9];
                    worstOnePercentLow = stats[10];
                }
            }
            if (frameSummary == null) {
                frameSummary = FramePacingSummaryCalculator.calculate(
                        d.frameIntervalsMs, d.frameIntervalRefreshPeriodsMs);
                onePercentLow = FramePercentileCalculator.averageLowFps(
                        d.frameIntervalsMs, 0.01);
                worstOnePercentLow = FramePercentileCalculator.worstWindowedLowFps(
                        d.frameIntervalsMs, 0.01, 1000, d.frameCaptureGapIndices);
            }

            double fpsStability = computeFpsStability(d.fps);
            return new PrecomputedSummary(
                    frameSummary, onePercentLow, worstOnePercentLow, fpsStability,
                    efficiencyVisible ? SessionEfficiency.compute(d) : null,
                    metadataVisible ? summarizeLabels(d.apps) : "",
                    metadataVisible ? summarizeLabels(d.fpsSource) : "",
                    framesVisible && !d.frameIntervalsMs.isEmpty() ? new FrameChartData(d) : null);
        }

        private static String summarizeLabels(List<String> values) {
            java.util.Map<String, Integer> counts = new java.util.LinkedHashMap<>();
            for (String v : values) {
                if (v == null || v.trim().isEmpty() || "none".equalsIgnoreCase(v) || "Unknown".equalsIgnoreCase(v)) continue;
                counts.put(v, counts.getOrDefault(v, 0) + 1);
            }
            java.util.List<java.util.Map.Entry<String, Integer>> sorted = new java.util.ArrayList<>(counts.entrySet());
            sorted.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
            StringBuilder result = new StringBuilder();
            for (int i = 0; i < Math.min(5, sorted.size()); i++) {
                if (i > 0) result.append("\\n");
                java.util.Map.Entry<String, Integer> e = sorted.get(i);
                result.append(e.getKey()).append(" (").append(e.getValue()).append(" readings)");
            }
            if (sorted.size() > 5) result.append("\\n+").append(sorted.size() - 5).append(" more");
            return result.toString().replace("\\n", "\n");
        }

        private static double computeFpsStability(List<Double> fpsValues) {
            if (fpsValues == null || fpsValues.isEmpty()) return -1;
            int n = fpsValues.size();
            double[] validFps = new double[n];
            int count = 0;
            if (fpsValues instanceof SessionData.DoubleList) {
                double[] raw = ((SessionData.DoubleList) fpsValues).rawArray();
                for (int i = 0; i < n; i++) {
                    double value = raw[i];
                    if (Double.isFinite(value) && value > 0) validFps[count++] = value;
                }
            } else {
                for (int i = 0; i < n; i++) {
                    double value = fpsValues.get(i);
                    if (Double.isFinite(value) && value > 0) validFps[count++] = value;
                }
            }
            if (count == 0) return -1;

            java.util.Arrays.sort(validFps, 0, count);
            int middle = count >>> 1;
            double median = (count & 1) == 0
                    ? (validFps[middle - 1] + validFps[middle]) / 2.0
                    : validFps[middle];
            if (median <= 0) return -1;

            double tolerance = median * 0.05;
            int stableCount = 0;
            for (int i = 0; i < count; i++) {
                if (Math.abs(validFps[i] - median) <= tolerance) stableCount++;
            }
            return stableCount * 100.0 / count;
        }
    }

    public AnalysisContentBuilder precomputedSummary(PrecomputedSummary summary) {
        this.precomputedSummary = summary;
        return this;
    }

    public AnalysisContentBuilder(Context context, SessionData data) {
        this.context = context;
        this.d = data;
        String style = AppUiStyle.selected(context);
        this.material = AppUiStyle.MATERIAL.equals(style);
        this.minimal = AppUiStyle.MINIMAL.equals(style);
        this.contentScale = savedChartZoom(context) / 100f;
    }

    /** false = hide the big ONYX title (used inside the compare panes). */
    public AnalysisContentBuilder showHeader(boolean show) {
        this.showHeader = show;
        return this;
    }

    public AnalysisContentBuilder chartHeightDp(int heightDp) {
        this.chartHeightDp = heightDp;
        return this;
    }

    static final String PREF_CHART_ZOOM = "chart_zoom_percent";
    static final int MIN_CHART_ZOOM = 75;
    static final int MAX_CHART_ZOOM = 125;

    static int savedChartZoom(Context context) {
        int v = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                .getInt(PREF_CHART_ZOOM, 100);
        return Math.max(MIN_CHART_ZOOM, Math.min(MAX_CHART_ZOOM, v));
    }

    static void saveChartZoom(Context context, int percent) {
        int clamped = Math.max(MIN_CHART_ZOOM, Math.min(MAX_CHART_ZOOM, percent));
        context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                .edit().putInt(PREF_CHART_ZOOM, clamped).apply();
    }

    private static final java.util.WeakHashMap<View, BaseMetrics> BASE_METRICS =
            new java.util.WeakHashMap<>();

    private static final class BaseMetrics {
        final float padL, padT, padR, padB;
        final float minW, minH;
        final float lpW, lpH;
        final float marL, marT, marR, marB;
        final float textSizePx;
        final float compoundPad;

        BaseMetrics(View v, float initialScale) {
            float s = initialScale > 0f ? initialScale : 1f;
            padL = v.getPaddingLeft() / s;
            padT = v.getPaddingTop() / s;
            padR = v.getPaddingRight() / s;
            padB = v.getPaddingBottom() / s;
            minW = v.getMinimumWidth() / s;
            minH = v.getMinimumHeight() / s;

            android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
            lpW = (lp != null && lp.width > 0) ? lp.width / s : -1f;
            lpH = (lp != null && lp.height > 0) ? lp.height / s : -1f;
            if (lp instanceof android.view.ViewGroup.MarginLayoutParams) {
                android.view.ViewGroup.MarginLayoutParams mlp =
                        (android.view.ViewGroup.MarginLayoutParams) lp;
                marL = mlp.leftMargin / s;
                marT = mlp.topMargin / s;
                marR = mlp.rightMargin / s;
                marB = mlp.bottomMargin / s;
            } else {
                marL = marT = marR = marB = 0f;
            }

            if (v instanceof TextView) {
                TextView tv = (TextView) v;
                textSizePx = tv.getTextSize() / s;
                compoundPad = tv.getCompoundDrawablePadding() / s;
            } else {
                textSizePx = -1f;
                compoundPad = 0f;
            }
        }
    }

    private static void captureBaseMetrics(View v, float initialScale) {
        BASE_METRICS.put(v, new BaseMetrics(v, initialScale));
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                captureBaseMetrics(group.getChildAt(i), initialScale);
            }
        }
    }

    static void applyContentScale(View root, int zoomPercent, boolean settled) {
        if (root == null) return;
        float scale = Math.max(MIN_CHART_ZOOM, Math.min(MAX_CHART_ZOOM, zoomPercent)) / 100f;
        applyScaleRecursive(root, scale, settled);
    }

    private static void applyScaleRecursive(View v, float scale, boolean settled) {
        BaseMetrics b = BASE_METRICS.get(v);
        if (b != null) {
            v.setPadding(
                    Math.round(b.padL * scale),
                    Math.round(b.padT * scale),
                    Math.round(b.padR * scale),
                    Math.round(b.padB * scale));
            if (b.minW > 0) v.setMinimumWidth(Math.max(1, Math.round(b.minW * scale)));
            if (b.minH > 0) v.setMinimumHeight(Math.max(1, Math.round(b.minH * scale)));

            android.view.ViewGroup.LayoutParams lp = v.getLayoutParams();
            if (lp != null) {
                boolean changed = false;
                if (b.lpW > 0) {
                    int nw = Math.max(1, Math.round(b.lpW * scale));
                    if (lp.width != nw) { lp.width = nw; changed = true; }
                }
                if (b.lpH > 0) {
                    int nh = Math.max(1, Math.round(b.lpH * scale));
                    if (lp.height != nh) { lp.height = nh; changed = true; }
                }
                if (lp instanceof android.view.ViewGroup.MarginLayoutParams) {
                    android.view.ViewGroup.MarginLayoutParams mlp =
                            (android.view.ViewGroup.MarginLayoutParams) lp;
                    int ml = Math.round(b.marL * scale);
                    int mt = Math.round(b.marT * scale);
                    int mr = Math.round(b.marR * scale);
                    int mb = Math.round(b.marB * scale);
                    if (mlp.leftMargin != ml || mlp.topMargin != mt
                            || mlp.rightMargin != mr || mlp.bottomMargin != mb) {
                        mlp.setMargins(ml, mt, mr, mb);
                        changed = true;
                    }
                }
                if (changed) v.setLayoutParams(lp);
            }

            if (v instanceof TextView && b.textSizePx > 0) {
                TextView tv = (TextView) v;
                tv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, b.textSizePx * scale);
                if (b.compoundPad > 0) {
                    tv.setCompoundDrawablePadding(Math.round(b.compoundPad * scale));
                }
            }
            if (v instanceof ChartView) {
                ((ChartView) v).setTextScale(scale, settled);
            }
        }

        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                applyScaleRecursive(group.getChildAt(i), scale, settled);
            }
        }
    }

    // ---------- Helpers ----------

    private int dp(float value) {
        return (int) (value * contentScale * context.getResources().getDisplayMetrics().density + 0.5f);
    }

    private float sp(float value) {
        return value * contentScale;
    }

    private int accentOverride = 0;

    /** Optional: use this color instead of the app accent (the compare screen uses it per pane). */
    public AnalysisContentBuilder accentColor(int color) {
        this.accentOverride = color;
        return this;
    }

    private int getAppAccentColor() {
        return accentOverride != 0 ? accentOverride : AppColors.accent(context);
    }

    private boolean hasPanelRateSource() {
        for (String source : d.fpsSource) {
            if (source != null) {
                String normalized = source.toLowerCase(Locale.US);
                if (normalized.contains("panel") || normalized.contains("display")) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Accent-bar heading, same look as the section headings on Monitor. */
    private TextView sectionHeading(String value) {
        int accent = getAppAccentColor();
        TextView heading = new TextView(context);
        heading.setText(material || minimal ? materialHeading(value) : value);
        heading.setTextSize(sp(material ? 14 : 13));
        heading.setTypeface(null, android.graphics.Typeface.BOLD);
        heading.setTextColor(material ? Color.WHITE : accent);
        if (material || minimal) return heading;
        heading.setCompoundDrawablesRelativeWithIntrinsicBounds(
                R.drawable.ic_section_mark, 0, 0, 0);
        heading.setCompoundDrawablePadding(dp(8));
        heading.setCompoundDrawableTintList(
                android.content.res.ColorStateList.valueOf(accent));
        return heading;
    }

    private String materialHeading(String value) {
        // Preserve technical acronyms while softening all-caps display headings.
        String[] words = value.split(" ");
        StringBuilder title = new StringBuilder();
        for (String word : words) {
            if (title.length() > 0) title.append(' ');
            if (word.equals("FPS") || word.equals("CPU") || word.equals("GPU") || word.equals("RAM") || word.isEmpty()) {
                title.append(word);
            } else {
                title.append(title.length() == 0 ? word.substring(0, 1) : word.substring(0, 1).toLowerCase(Locale.ROOT));
                title.append(word.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return title.toString();
    }

    private static final class ResidencyEntry {
        final String label;
        final double percent;

        ResidencyEntry(String label, double percent) {
            this.label = label;
            this.percent = percent;
        }
    }

    private void addResidencySection(LinearLayout card, boolean isCpu, int accent) {
        int muted = (minimal ? AppUiStyle.minimalMuted(context) : material ? AppUiStyle.MUTED : Color.rgb(145, 160, 180));

        View divider = new View(context);
        divider.setBackgroundColor((minimal ? AppUiStyle.minimalLine(context) : material ? AppUiStyle.OUTLINE : Color.rgb(65, 82, 101)));
        LinearLayout.LayoutParams divParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        divParams.topMargin = dp(8);
        card.addView(divider, divParams);

        LinearLayout toggleRow = new LinearLayout(context);
        toggleRow.setOrientation(LinearLayout.HORIZONTAL);
        toggleRow.setGravity(Gravity.CENTER_VERTICAL);
        toggleRow.setPadding(dp(2), dp(8), dp(2), dp(2));

        TextView toggleLabel = new TextView(context);
        toggleLabel.setText("FREQUENCY RESIDENCY");
        toggleLabel.setTextSize(sp(10));
        toggleLabel.setTypeface(null, android.graphics.Typeface.BOLD);
        toggleLabel.setLetterSpacing(0.08f);
        toggleLabel.setTextColor(muted);
        toggleRow.addView(toggleLabel, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView chevron = new TextView(context);
        chevron.setText("\u25B8");
        chevron.setTextSize(sp(12));
        chevron.setTextColor(muted);
        toggleRow.addView(chevron);

        LinearLayout body = new LinearLayout(context);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(2), dp(6), dp(2), dp(2));
        body.setVisibility(View.GONE);

        final boolean[] populated = {false};
        toggleRow.setOnClickListener(v -> {
            boolean expanding = body.getVisibility() != View.VISIBLE;
            if (expanding && !populated[0]) {
                populated[0] = true;
                contentScale = savedChartZoom(context) / 100f;
                if (isCpu) {
                    populateCpuResidency(body);
                } else {
                    populateGpuResidency(body, accent);
                }
                captureBaseMetrics(body, contentScale);
            }
            body.setVisibility(expanding ? View.VISIBLE : View.GONE);
            chevron.setText(expanding ? "\u25BE" : "\u25B8");
        });

        card.addView(toggleRow);
        card.addView(body);
    }

    private void populateCpuResidency(LinearLayout body) {
        int coreCount = d.activeCpuFreqCoreCount();
        // Group active cores by cluster type while preserving core order.
        java.util.LinkedHashMap<Integer, List<Integer>> clusters =
                new java.util.LinkedHashMap<>();
        for (int core = 0; core < coreCount; core++) {
            int type = CpuCoreClassifier.getCoreType(core);
            List<Integer> list = clusters.get(type);
            if (list == null) {
                list = new ArrayList<>();
                clusters.put(type, list);
            }
            list.add(core);
        }

        boolean first = true;
        for (List<Integer> cores : clusters.values()) {
            int repCore = cores.get(0);
            int lastCore = cores.get(cores.size() - 1);
            String clusterLabel = cores.size() == 1
                    ? "CPU" + repCore
                    : "CPU" + repCore + "\u2013CPU" + lastCore + " (via CPU" + repCore + ")";
            int color = ChartView.colorsForCore(repCore);

            List<ResidencyEntry> entries = computeResidency(d.cpuFreq.get(repCore), 5);
            if (entries.isEmpty()) continue;

            TextView header = new TextView(context);
            header.setText(clusterLabel);
            header.setTextSize(sp(10));
            header.setTypeface(null, android.graphics.Typeface.BOLD);
            header.setTextColor(color);
            header.setPadding(0, first ? 0 : dp(8), 0, dp(4));
            body.addView(header);
            first = false;

            addResidencyBars(body, entries, color);
        }
    }

    private void populateGpuResidency(LinearLayout body, int accent) {
        List<ResidencyEntry> entries = computeResidency(d.gpuFreq, 6);
        if (entries.isEmpty()) {
            TextView empty = new TextView(context);
            empty.setText("No frequency samples recorded.");
            empty.setTextSize(sp(10));
            empty.setTextColor((minimal ? AppUiStyle.minimalMuted(context) : material ? AppUiStyle.MUTED : Color.rgb(145, 160, 180)));
            body.addView(empty);
            return;
        }
        addResidencyBars(body, entries, accent);
    }

    private void addResidencyBars(LinearLayout container,
                                  List<ResidencyEntry> entries, int barColor) {
        int muted = (minimal ? AppUiStyle.minimalMuted(context) : material ? AppUiStyle.MUTED : Color.rgb(145, 160, 180));
        for (ResidencyEntry entry : entries) {
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(2), 0, dp(2));

            TextView freqLabel = new TextView(context);
            freqLabel.setText(entry.label);
            freqLabel.setTextSize(sp(10));
            freqLabel.setTextColor(AppUiStyle.textColor(context, Color.rgb(215, 224, 235)));
            freqLabel.setSingleLine(true);
            row.addView(freqLabel, new LinearLayout.LayoutParams(
                    dp(68), LinearLayout.LayoutParams.WRAP_CONTENT));

            android.widget.ProgressBar bar = new android.widget.ProgressBar(
                    context, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            bar.setProgress((int) Math.round(entry.percent * 10.0));
            bar.setProgressTintList(
                    android.content.res.ColorStateList.valueOf(barColor));
            bar.setProgressBackgroundTintList(
                    android.content.res.ColorStateList.valueOf((material ? AppUiStyle.OUTLINE : Color.rgb(38, 49, 64))));
            LinearLayout.LayoutParams barParams =
                    new LinearLayout.LayoutParams(0, dp(6), 1f);
            barParams.setMargins(dp(6), 0, dp(8), 0);
            row.addView(bar, barParams);

            TextView pctLabel = new TextView(context);
            pctLabel.setText(String.format(Locale.US, "%.1f%%", entry.percent));
            pctLabel.setTextSize(sp(10));
            pctLabel.setTypeface(null, android.graphics.Typeface.BOLD);
            pctLabel.setTextColor(muted);
            pctLabel.setGravity(Gravity.END);
            pctLabel.setSingleLine(true);
            row.addView(pctLabel, new LinearLayout.LayoutParams(
                    dp(42), LinearLayout.LayoutParams.WRAP_CONTENT));

            container.addView(row);
        }
    }

    private List<ResidencyEntry> computeResidency(List<Double> values, int maxEntries) {
        java.util.HashMap<Integer, Integer> counts = new java.util.HashMap<>();
        int total = 0;
        for (double v : values) {
            if (!Double.isFinite(v) || v <= 0) continue;
            int mhz = (int) Math.round(v);
            Integer cur = counts.get(mhz);
            counts.put(mhz, cur == null ? 1 : cur + 1);
            total++;
        }
        List<ResidencyEntry> result = new ArrayList<>();
        if (total == 0) return result;

        List<java.util.Map.Entry<Integer, Integer>> sorted =
                new ArrayList<>(counts.entrySet());
        sorted.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));

        int otherCount = 0;
        for (int i = 0; i < sorted.size(); i++) {
            java.util.Map.Entry<Integer, Integer> e = sorted.get(i);
            if (i < maxEntries) {
                result.add(new ResidencyEntry(
                        e.getKey() + " MHz", (e.getValue() * 100.0) / total));
            } else {
                otherCount += e.getValue();
            }
        }
        if (otherCount > 0) {
            result.add(new ResidencyEntry("Other", (otherCount * 100.0) / total));
        }
        return result;
    }

    private android.graphics.drawable.GradientDrawable cardBackground() {
        if (minimal) return AppUiStyle.minimalSurface(context, dp(6), dp(1));
        if (material) return AppUiStyle.solid(AppUiStyle.CONTAINER, dp(24));
        int a = getAppAccentColor();
        android.graphics.drawable.GradientDrawable bg =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{Color.rgb(22, 32, 48), Color.rgb(15, 22, 34)});
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), Color.argb(110, Color.red(a), Color.green(a), Color.blue(a)));
        return bg;
    }

    // ---------- Main build ----------

    public LinearLayout build() {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(dp(18), dp(showHeader ? 40 : 12), dp(18), dp(28));
        layout.setBackgroundColor(minimal ? AppUiStyle.minimalBg(context) : material ? AppUiStyle.BACKGROUND : Color.rgb(13, 18, 26));

        int green = getAppAccentColor();
        int white = AppUiStyle.foreground(context);
        int muted = (minimal ? AppUiStyle.minimalMuted(context) : material ? AppUiStyle.MUTED : Color.rgb(145, 160, 180));

        // HEADER
        if (showHeader) {
            TextView brand = new TextView(context);
            brand.setText("ONYX");
            brand.setTextSize(sp(36));
            brand.setTypeface(android.graphics.Typeface.create(
                    "sans-serif-black",
                    android.graphics.Typeface.NORMAL));
            brand.setLetterSpacing(0.18f);
            brand.setTextColor(AppUiStyle.foreground(context));
            if (!minimal) brand.setShadowLayer(14f, 0f, 0f, Color.rgb(55, 190, 135));
            layout.addView(brand);

            TextView heading = new TextView(context);
            heading.setText("PERFORMANCE MONITOR");
            heading.setTextSize(sp(12));
            heading.setTypeface(null, android.graphics.Typeface.BOLD);
            heading.setLetterSpacing(0.22f);
            heading.setTextColor(getAppAccentColor());
            heading.setPadding(0, dp(2), 0, dp(16));
            layout.addView(heading);
        }

        // SESSION INFORMATION CARD
        LinearLayout infoCard = new LinearLayout(context);
        infoCard.setOrientation(LinearLayout.VERTICAL);
        infoCard.setPadding(dp(14), dp(14), dp(14), dp(14));
        infoCard.setBackground(cardBackground());
        infoCard.setElevation(material || minimal ? 0 : dp(4));

        java.util.Date when = d.sessionDate();
        String datePart = new java.text.SimpleDateFormat(
                "MMM dd, yyyy", Locale.getDefault()).format(when);
        String timePart = new java.text.SimpleDateFormat(
                "hh:mm a", Locale.getDefault()).format(when);

        android.text.SpannableStringBuilder titleText =
                new android.text.SpannableStringBuilder(datePart + "  \u00B7  " + timePart);
        titleText.setSpan(
                new android.text.style.ForegroundColorSpan(getAppAccentColor()),
                datePart.length() + 5, titleText.length(), 0);

        TextView sessionName = new TextView(context);
        sessionName.setText(titleText);
        sessionName.setTextSize(sp(15));
        sessionName.setTypeface(null, android.graphics.Typeface.BOLD);
        sessionName.setTextColor(white);
        infoCard.addView(sessionName);

        TextView deviceLine = new TextView(context);
        deviceLine.setText(d.deviceLabel()
                + (d.mode.isEmpty() ? "" : "  \u00B7  " + d.mode));
        deviceLine.setTextSize(sp(12));
        deviceLine.setTextColor(getAppAccentColor());
        deviceLine.setPadding(0, dp(5), 0, 0);
        infoCard.addView(deviceLine);

        if (d.imported) {
            TextView importedLine = new TextView(context);
            importedLine.setText("IMPORTED  \u00B7  " + d.originalName);
            importedLine.setTextSize(sp(11));
            importedLine.setTypeface(null, android.graphics.Typeface.BOLD);
            importedLine.setTextColor(AppUiStyle.textColor(context, Color.rgb(255, 190, 80)));
            importedLine.setPadding(0, dp(4), 0, 0);
            infoCard.addView(importedLine);
        }

        TextView readings = new TextView(context);
        readings.setText(coverageText(d));
        readings.setTextSize(sp(12));
        readings.setTextColor(muted);
        readings.setPadding(0, dp(5), 0, 0);
        infoCard.addView(readings);

        if (hasPanelRateSource()) {
            TextView sourceLine = new TextView(context);
            sourceLine.setText("FPS SOURCE: PANEL / COMPOSITION RATE \u2014 may not represent individual-app FPS");
            sourceLine.setTextSize(sp(10));
            sourceLine.setTextColor(muted);
            sourceLine.setPadding(0, dp(4), 0, 0);
            infoCard.addView(sourceLine);
        }

        if (d.frameCaptureGapCount > 0) {
            TextView gapBadge = new TextView(context);
            gapBadge.setText(d.frameCaptureGapCount == 1
                    ? "1 FRAME CAPTURE GAP \u00B7 some frame intervals were missed"
                    : d.frameCaptureGapCount + " FRAME CAPTURE GAPS \u00B7 some frame intervals were missed");
            gapBadge.setTextSize(sp(10));
            gapBadge.setTypeface(null, android.graphics.Typeface.BOLD);
            gapBadge.setTextColor(AppUiStyle.textColor(context, Color.rgb(252, 211, 77)));
            gapBadge.setPadding(dp(8), dp(4), dp(8), dp(4));

            android.graphics.drawable.GradientDrawable gapBg =
                    new android.graphics.drawable.GradientDrawable();
            gapBg.setColor(Color.argb(30, 245, 158, 11));
            gapBg.setCornerRadius(dp(6));
            gapBg.setStroke(dp(1), Color.argb(110, 245, 158, 11));
            gapBadge.setBackground(gapBg);

            LinearLayout.LayoutParams gapParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            gapParams.topMargin = dp(6);
            infoCard.addView(gapBadge, gapParams);
        }

        if (!d.imported) {
            TextView fileLine = new TextView(context);
            fileLine.setText(d.fileName);
            fileLine.setTextSize(sp(10));
            fileLine.setTextColor((material ? AppUiStyle.MUTED : Color.rgb(125, 136, 150)));
            fileLine.setPadding(0, dp(2), 0, 0);
            infoCard.addView(fileLine);
        }

        layout.addView(infoCard);

        // Show only metric groups that contain saved readings. This keeps disabled
        // collection categories out of both Analysis and Comparison.
        boolean hasFps = hasAny(d.fps);
        PrecomputedSummary summary = precomputedSummary != null
                ? precomputedSummary : PrecomputedSummary.compute(d, context);
        if (AnalysisDisplayPreferences.visible(context, AnalysisDisplayPreferences.METADATA)) {
            addAdvancedMetadata(layout, summary);
        }
        if (AnalysisDisplayPreferences.visible(context, AnalysisDisplayPreferences.EFFICIENCY)
                && summary.efficiency != null) {
            addEfficiencyCard(layout, summary.efficiency);
        }
        FramePacingSummaryCalculator.Result capturedFrameSummary = summary.frameSummary;
        boolean hasAverageFrameTime = capturedFrameSummary.valid()
                || hasAny(d.averageFrameTime);
        boolean hasFrameTimeVariation = capturedFrameSummary.valid()
                || hasAny(d.frameTimeStdDev);
        boolean hasStutterData = capturedFrameSummary.valid()
                || (d.frameIntervalsMs.isEmpty()
                && d.legacyStutterCountColumn && hasAny(d.stutterCount));
        boolean hasJankData = capturedFrameSummary.hasRefreshRateData();
        boolean hasRecordingGapData = capturedFrameSummary.recordingGapCount > 0;
        // FPS stability belongs to the optional frame-pacing summary, not the FPS chart.
        boolean hasFpsStability = SessionDataPreferences.framePacingEnabled(context) && hasFps;
        double onePercentLow = summary.onePercentLow;
        double worstOnePercentLow = summary.worstOnePercentLow;
        boolean hasOnePercentLow = onePercentLow >= 0;
        boolean hasWorstOnePercentLow = worstOnePercentLow >= 0;

        // Hide the frame-pacing summary when none
        // of those metrics has any collected data.
        boolean hasFramePacingSummary = hasAverageFrameTime
                || hasFrameTimeVariation
                || hasStutterData
                || hasJankData
                || hasRecordingGapData
                || hasFpsStability
                || hasOnePercentLow
                || hasWorstOnePercentLow;
        if (hasFramePacingSummary) {
            addFramePacingSummary(layout, capturedFrameSummary,
                    onePercentLow, worstOnePercentLow, summary.fpsStability);
        }

        if (hasFps) addChart(layout, "FPS OVER TIME", d.fps, "FPS");
        if (summary.chart != null && summary.chart.maximum > 0
                && AnalysisDisplayPreferences.visible(context, AnalysisDisplayPreferences.FRAMES)) {
            FrameChartData frames = summary.chart;
            LinearLayout card = extraCard(layout, "FRAMETIME");
            card.setPadding(dp(11), dp(10), dp(11), dp(9));
            card.setElevation(material || minimal ? 0 : dp(4));
            addPlot(card, new FrameChartView(context, frames));
            addChartStats(card, new String[]{"AVG", "MIN", "MAX"}, new String[]{
                    String.format(Locale.US, "%.2f ms", frames.average),
                    String.format(Locale.US, "%.2f ms", frames.minimum),
                    String.format(Locale.US, "%.2f ms", frames.maximum)
            }, minimal ? AppUiStyle.minimalMuted(context) : material ? AppUiStyle.MUTED : Color.rgb(145, 160, 180));
        }
        if (hasAny(d.ramUsage)) addChart(layout, "RAM USAGE", d.ramUsage, "%");
        if (hasAny(d.cpuTemperature)) {
            addChart(layout, "CPU TEMPERATURE", d.cpuTemperature, "\u00B0C");
        }
        if (hasAny(d.gpuTemperature)) {
            addChart(layout, "GPU TEMPERATURE", d.gpuTemperature, "\u00B0C");
        }

        if (hasAny(d.socTemperature)) addChart(layout, "SOC TEMPERATURE", d.socTemperature, "\u00B0C");
        if (hasAny(d.socHotspotEstimate)) addChart(layout, "SOC HOTSPOT (ESTIMATED)", d.socHotspotEstimate, "\u00B0C");

        // CPU chart data
        List<List<Double>> cpuSeries = new ArrayList<>();
        List<String> cpuNames = new ArrayList<>();
        for (int i = 0; i < d.activeCpuCoreCount(); i++) {
            cpuSeries.add(d.cpu.get(i));
            cpuNames.add("CPU" + i);
        }

        List<List<Double>> cpuFreqSeries = new ArrayList<>();
        List<String> cpuFreqNames = new ArrayList<>();
        for (int i = 0; i < d.activeCpuFreqCoreCount(); i++) {
            cpuFreqSeries.add(d.cpuFreq.get(i));
            cpuFreqNames.add("CPU" + i);
        }

        if (hasAnySeries(cpuSeries)) {
            addMultiChart(layout, "CPU CORE LOAD", cpuSeries, cpuNames, "%");
        }
        if (hasAnySeries(cpuFreqSeries)) {
            addMultiChart(layout, "CPU CORE FREQUENCY", cpuFreqSeries, cpuFreqNames, "MHz");
        }

        // GPU charts
        List<List<Double>> gpuLoadSeries = new ArrayList<>();
        gpuLoadSeries.add(d.gpuLoad);
        List<String> gpuLoadNames = new ArrayList<>();
        gpuLoadNames.add("GPU");
        if (hasAny(d.gpuLoad)) {
            addMultiChart(layout, "GPU LOAD", gpuLoadSeries, gpuLoadNames, "%");
        }

        List<List<Double>> gpuSeries = new ArrayList<>();
        gpuSeries.add(d.gpuFreq);
        List<String> gpuNames = new ArrayList<>();
        gpuNames.add("GPU");
        if (hasAny(d.gpuFreq)) {
            addMultiChart(layout, "GPU FREQUENCY", gpuSeries, gpuNames, "MHz");
        }

        // BATTERY charts and drain summary
        if (hasAny(d.temperature)) addChart(layout, "BATTERY TEMPERATURE", d.temperature, "\u00B0C");
        if (hasAny(d.battery)) addChart(layout, "BATTERY LEVEL", d.battery, "%");
        if (hasAnySigned(d.current)) addChart(layout, "BATTERY CURRENT", d.current, "mA");
        if (hasAny(d.voltage)) addChart(layout, "BATTERY VOLTAGE", d.voltage, "V");
        if (d.power.stream().anyMatch(Double::isFinite)) addChart(layout, "BATTERY POWER", d.power, "W");
        // Seconds per 1% Drain chart removed from analysis and comparison.
        if (hasAny(d.battery)) addBatteryDrain(layout, green, white, muted);

        captureBaseMetrics(layout, contentScale);
        return layout;
    }

    // ---------- Battery drain ----------

    private void addBatteryDrain(LinearLayout layout, int green, int white, int muted) {
        List<Double> battery = d.battery;
        List<Double> times = d.times;

        TextView drainTitle = sectionHeading("BATTERY DRAIN INTERVALS");
        drainTitle.setPadding(0, dp(18), 0, dp(10));
        layout.addView(drainTitle);

        LinearLayout drainCard = new LinearLayout(context);
        drainCard.setOrientation(LinearLayout.VERTICAL);
        drainCard.setPadding(dp(14), dp(14), dp(14), dp(14));
        drainCard.setBackground(cardBackground());
        drainCard.setElevation(material || minimal ? 0 : dp(4));

        LinearLayout intervalList = new LinearLayout(context);
        intervalList.setOrientation(LinearLayout.VERTICAL);

        int dropNumber = 0;
        int previousBattery = -1;
        double previousTime = 0;

        for (int i = 0; i < battery.size() && i < times.size(); i++) {
            double batteryValue = battery.get(i);
            double currentTime = times.get(i);

            // -1 (and any out-of-range/non-finite value) means the
            // battery reading is unavailable, not an actual percentage.
            if (!Double.isFinite(batteryValue)
                    || batteryValue < 0 || batteryValue > 100
                    || !Double.isFinite(currentTime)) {
                continue;
            }

            int currentBattery = (int) Math.round(batteryValue);

            if (previousBattery >= 0 && currentBattery < previousBattery) {
                dropNumber++;

                long elapsedSeconds = Math.max(0,
                        Math.round(currentTime - previousTime));

                String elapsed = String.format(Locale.US,
                        "%02d:%02d",
                        elapsedSeconds / 60,
                        elapsedSeconds % 60);

                LinearLayout intervalRow = new LinearLayout(context);
                intervalRow.setOrientation(LinearLayout.HORIZONTAL);
                intervalRow.setGravity(Gravity.CENTER_VERTICAL);
                intervalRow.setPadding(0, dp(14), 0, dp(14));

                TextView percentage = new TextView(context);
                percentage.setText(String.format(Locale.US,
                        "%d%% \u2192 %d%%", previousBattery, currentBattery));
                percentage.setTextSize(sp(16));
                percentage.setTypeface(null, android.graphics.Typeface.BOLD);
                percentage.setTextColor(white);

                intervalRow.addView(percentage,
                        new LinearLayout.LayoutParams(
                                0,
                                LinearLayout.LayoutParams.WRAP_CONTENT,
                                1f));

                LinearLayout timeColumn = new LinearLayout(context);
                timeColumn.setOrientation(LinearLayout.VERTICAL);
                timeColumn.setGravity(Gravity.END);

                TextView timeValue = new TextView(context);
                timeValue.setText(elapsed);
                timeValue.setTextSize(sp(22));
                timeValue.setTypeface(null, android.graphics.Typeface.BOLD);
                timeValue.setTextColor(green);

                TextView timeLabel = new TextView(context);
                timeLabel.setText("Time between drops");
                timeLabel.setTextSize(sp(10));
                timeLabel.setTextColor(muted);

                timeColumn.addView(timeValue);
                timeColumn.addView(timeLabel);

                intervalRow.addView(timeColumn);
                intervalList.addView(intervalRow);

                View separator = new View(context);
                separator.setBackgroundColor((minimal ? AppUiStyle.minimalLine(context) : material ? AppUiStyle.OUTLINE : Color.rgb(52, 65, 81)));
                intervalList.addView(separator,
                        new LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                dp(1)));
            }

            if (previousBattery < 0 || currentBattery < previousBattery) {
                previousTime = currentTime;
            }

            previousBattery = currentBattery;
        }

        if (dropNumber == 0) {
            TextView empty = new TextView(context);
            empty.setText("No battery percentage drops recorded.");
            empty.setTextSize(sp(14));
            empty.setTextColor(muted);
            empty.setPadding(0, dp(12), 0, dp(12));
            intervalList.addView(empty);
        }

        drainCard.addView(intervalList);

        View totalSeparator = new View(context);
        totalSeparator.setBackgroundColor((minimal ? AppUiStyle.minimalLine(context) : material ? AppUiStyle.OUTLINE : Color.rgb(52, 65, 81)));
        drainCard.addView(totalSeparator,
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        LinearLayout totalRow = new LinearLayout(context);
        totalRow.setOrientation(LinearLayout.HORIZONTAL);
        totalRow.setGravity(Gravity.CENTER_VERTICAL);
        totalRow.setPadding(0, dp(14), 0, 0);

        TextView totalLabel = new TextView(context);
        totalLabel.setText("TOTAL DROPS");
        totalLabel.setTextSize(sp(12));
        totalLabel.setTypeface(null, android.graphics.Typeface.BOLD);
        totalLabel.setTextColor(muted);

        totalRow.addView(totalLabel,
                new LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f));

        TextView totalValue = new TextView(context);
        totalValue.setText(String.valueOf(dropNumber));
        totalValue.setTextSize(sp(22));
        totalValue.setTypeface(null, android.graphics.Typeface.BOLD);
        totalValue.setTextColor(white);

        totalRow.addView(totalValue);
        drainCard.addView(totalRow);

        layout.addView(drainCard);
    }

    private boolean hasAny(List<Double> values) {
        if (values == null) return false;
        if (values instanceof SessionData.DoubleList) {
            SessionData.DoubleList dl = (SessionData.DoubleList) values;
            double[] raw = dl.rawArray();
            for (int i = 0, n = dl.size(); i < n; i++) {
                double value = raw[i];
                if (Double.isFinite(value) && value >= 0) return true;
            }
            return false;
        }
        for (int i = 0, n = values.size(); i < n; i++) {
            Double value = values.get(i);
            if (value != null && Double.isFinite(value) && value >= 0) return true;
        }
        return false;
    }

    /**
     * Reports how many readings were collected against how many were expected.
     * Sampling is nominally every 500 ms, so a long session with many dropped
     * samples should not look the same as a clean one.
     */
    private String coverageText(SessionData data) {
        int collected = data.times.size();
        if (collected < 2) return collected + " readings collected";

        double spanMs = data.times.get(collected - 1) - data.times.get(0);
        if (!Double.isFinite(spanMs) || spanMs <= 0) {
            return collected + " readings collected";
        }

        int expected = (int) Math.round(spanMs / 500.0) + 1;
        if (expected <= 0) return collected + " readings collected";

        int coverage = (int) Math.round(100.0 * collected / expected);
        if (coverage > 100) coverage = 100;

        return collected + " readings collected \u00B7 "
                + Math.min(coverage, 100) + "% coverage";
    }

    /** Battery current is signed: negative values represent discharge. */
    private boolean hasAnySigned(List<Double> values) {
        return AnalysisMetricAvailability.hasAnySignedValues(values);
    }

    private boolean hasAnySeries(List<List<Double>> series) {
        if (series == null) return false;
        for (List<Double> values : series) {
            if (hasAny(values)) return true;
        }
        return false;
    }

    // ---------- Single chart ----------

    private void addChart(LinearLayout layout, String title,
                          List<Double> values, String unit) {
        List<List<Double>> series = new ArrayList<>();
        series.add(values);

        List<String> names = new ArrayList<>();
        names.add(unit);

        addMultiChart(layout, title, series, names, unit);
    }

    /** Small "i" button that opens a dark-themed info dialog (same look as FPS OVER TIME). */
    private android.widget.FrameLayout createInfoButton(
            String dialogTitle, String message, String description) {
        int muted = (minimal ? AppUiStyle.minimalMuted(context) : material ? AppUiStyle.MUTED : Color.rgb(145, 160, 180));

        TextView infoIcon = new TextView(context);
        infoIcon.setText("i");
        infoIcon.setTextSize(sp(11));
        infoIcon.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        infoIcon.setTextColor(muted);
        infoIcon.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable infoBackground =
                new android.graphics.drawable.GradientDrawable();
        infoBackground.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        infoBackground.setColor(Color.TRANSPARENT);
        infoBackground.setStroke(dp(1), muted);
        infoIcon.setBackground(infoBackground);

        android.widget.FrameLayout touchTarget = new android.widget.FrameLayout(context);
        touchTarget.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(17)));
        infoIcon.setLayoutParams(new android.widget.FrameLayout.LayoutParams(
                dp(17), dp(17), Gravity.CENTER));
        touchTarget.addView(infoIcon);
        touchTarget.setContentDescription(description);
        touchTarget.setClickable(true);
        touchTarget.setFocusable(true);
        touchTarget.setOnClickListener(v -> {
            AlertDialog dialog = new AlertDialog.Builder(
                    context, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
                    .setTitle(dialogTitle)
                    .setMessage(message)
                    .setPositiveButton("OK", null)
                    .create();

            dialog.setOnShowListener(ignored -> {
                android.graphics.drawable.GradientDrawable background =
                        new android.graphics.drawable.GradientDrawable();
                background.setColor(minimal ? AppUiStyle.minimalSurfaceColor(context) : material ? AppUiStyle.CONTAINER : Color.rgb(25, 33, 45));
                background.setCornerRadius(dp(minimal ? 6 : material ? 28 : 16));
                if (!material) background.setStroke(dp(1), minimal ? AppUiStyle.minimalLine(context) : Color.rgb(55, 70, 88));
                if (dialog.getWindow() != null) {
                    dialog.getWindow().setBackgroundDrawable(background);
                }

                int titleId = context.getResources()
                        .getIdentifier("alertTitle", "id", "android");
                TextView titleView = dialog.findViewById(titleId);
                if (titleView != null) titleView.setTextColor(AppUiStyle.foreground(context));

                TextView messageView = dialog.findViewById(android.R.id.message);
                if (messageView != null) {
                    messageView.setTextColor(AppUiStyle.textColor(context, Color.rgb(210, 220, 232)));
                }

                android.widget.Button positive =
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE);
                if (positive != null) positive.setTextColor(getAppAccentColor());
            });
            dialog.show();
        });
        return touchTarget;
    }

    // ---------- Frame pacing ----------

    private LinearLayout extraCard(LinearLayout layout, String title) {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(cardBackground());
        card.addView(sectionHeading(title));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(14);
        layout.addView(card, lp);
        return card;
    }

    private void extraLabel(LinearLayout card, String label) {
        TextView key = new TextView(context);
        key.setText(label);
        key.setTextSize(sp(11));
        key.setTextColor(minimal ? AppUiStyle.minimalMuted(context) : material ? AppUiStyle.MUTED : Color.rgb(145, 160, 180));
        key.setPadding(0, dp(10), 0, 0);
        card.addView(key, new LinearLayout.LayoutParams(-1, -2));
    }

    private TextView extraText(String value) {
        TextView text = new TextView(context);
        text.setText(value == null || value.isEmpty() ? "Not recorded" : value);
        text.setTextSize(sp(13));
        text.setTextColor(AppUiStyle.foreground(context));
        return text;
    }

    private void extraLine(LinearLayout card, String label, String value) {
        extraLabel(card, label);
        card.addView(extraText(value), new LinearLayout.LayoutParams(-1, -2));
    }

    private void addAdvancedMetadata(LinearLayout layout, PrecomputedSummary summary) {
        LinearLayout card = extraCard(layout, "ADVANCED SESSION METADATA");
        extraLine(card, "Recorded foreground apps", summary.apps);
        extraLine(card, "FPS sources", summary.sources);
        extraLine(card, "Frame capture gaps", String.valueOf(d.frameCaptureGapCount));
        for (java.util.Map.Entry<String, String> entry : d.advancedMetadata.entrySet()) {
            extraLine(card, entry.getKey(), entry.getValue());
        }
        if (d.advancedMetadata.isEmpty()) extraLine(card, "Device configuration", "Not recorded in this session");
    }

    private void addEfficiencyCard(LinearLayout layout, SessionEfficiency e) {
        if (e.powerSeconds <= 0) return;
        LinearLayout card = extraCard(layout, "PERFORMANCE EFFICIENCY");
        extraLine(card, "Average discharge power", efficiencyValue(e.averageWatts, "%.2f W"));
        extraLine(card, "Recorded discharge energy", efficiencyValue(e.energyWh, "%.4f Wh"));
        extraLine(card, "Estimated FPS per watt", efficiencyValue(e.fpsPerWatt, "%.2f FPS/W"));
        extraLine(card, "Estimated energy per frame", efficiencyValue(e.milliJoulesPerFrame, "%.2f mJ/frame"));
        extraLabel(card, "Coverage");
        card.addView(coverageRow(SessionEfficiency.POWER_LABEL + ":", e.powerCoverage()));
        card.addView(coverageRow(SessionEfficiency.PAIRED_LABEL + ":", e.pairedCoverage()));
    }

    LinearLayout coverageRow(String label, String value) {
        TextView key = extraText(label);
        TextView amount = extraText(value);
        amount.setGravity(Gravity.END);
        LinearLayout row = new LinearLayout(context) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                // Recheck after zoom or rotation so the value stays together in narrow panes.
                float needed = key.getPaint().measureText(label) + dp(8)
                        + amount.getPaint().measureText(value);
                boolean stack = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED
                        && needed > MeasureSpec.getSize(widthSpec);
                setOrientation(stack ? VERTICAL : HORIZONTAL);
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        row.addView(key, new LinearLayout.LayoutParams(-2, -2));
        row.addView(amount, new LinearLayout.LayoutParams(-1, -2));
        return row;
    }

    private static String efficiencyValue(double value, String format) {
        return value >= 0 && Double.isFinite(value) ? String.format(Locale.US, format, value) : "N/A";
    }

    private void addFramePacingSummary(
            LinearLayout layout,
            FramePacingSummaryCalculator.Result frameSummary,
            double onePercentLow,
            double worstOnePercentLow,
            double stability) {

        int white = AppUiStyle.foreground(context);
        int muted = (minimal ? AppUiStyle.minimalMuted(context) : material ? AppUiStyle.MUTED : Color.rgb(145, 160, 180));

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(14), dp(14), dp(14));
        card.setBackground(cardBackground());
        card.setElevation(material || minimal ? 0 : dp(4));

        // Concise session notes; full formulas live in About > How Metrics Work.
        StringBuilder infoMessage = new StringBuilder();
        if (frameSummary.validIntervalCount == 0) {
            infoMessage.append("Frame-level lows unavailable: no valid individual frame "
                    + "intervals were collected for this session.");
        } else {
            infoMessage.append(frameSummary.validIntervalCount)
                    .append(" valid frame intervals analyzed");
            if (frameSummary.recordingGapCount > 0) {
                infoMessage.append(String.format(Locale.US,
                        " \u00B7 %d recording gaps excluded (%.1f s total)",
                        frameSummary.recordingGapCount,
                        frameSummary.recordingGapDurationMs / 1000.0));
            }
            infoMessage.append(".");
            if (frameSummary.validIntervalCount < 1000) {
                infoMessage.append("\n\nFrame lows need at least 1,000 valid frames. "
                                + "This session has ")
                        .append(frameSummary.validIntervalCount).append(".");
            }
        }
        if (d.frameCaptureGapCount > 0) {
            infoMessage.append("\n\n")
                    .append(d.frameCaptureGapCount)
                    .append(d.frameCaptureGapCount == 1
                            ? " frame capture gap was detected during recording. "
                            : " frame capture gaps were detected during recording. ")
                    .append("Some frame timestamps were dropped before analysis.");
        }
        infoMessage.append("\n\nSee About > How Metrics Work for calculation details.");

        LinearLayout headingRow = new LinearLayout(context);
        headingRow.setOrientation(LinearLayout.HORIZONTAL);
        headingRow.setGravity(Gravity.CENTER_VERTICAL);
        headingRow.setPadding(0, 0, 0, dp(12));

        TextView heading = sectionHeading("FRAME PACING SUMMARY");
        headingRow.addView(heading, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        headingRow.addView(createInfoButton(
                "Frame pacing summary",
                infoMessage.toString(),
                "Frame pacing summary information"));
        card.addView(headingRow);

        double averageFrameTime = frameSummary.averageFrameTimeMs;
        double frameTimeVariation = frameSummary.standardDeviationMs;
        double hitches = frameSummary.hitchCount;
        double janks = frameSummary.jankCount;
        double bigJanks = frameSummary.bigJankCount;
        double recordingGaps = frameSummary.recordingGapCount > 0
                || frameSummary.validIntervalCount > 0
                ? frameSummary.recordingGapCount : -1;
        String hitchLabel = "HITCHES";
        String hitchUnit = "total";

        // Older/imported sessions may contain sampled legacy stutter metrics
        // but no individual intervals. Never relabel those as median-based hitches.
        if (d.frameIntervalsMs.isEmpty()) {
            double frameTimeTotal = 0;
            double stdDevTotal = 0;
            double legacyStutterTotal = 0;
            int frameTimeCount = 0;
            int stdDevCount = 0;
            int legacyStutterCount = 0;

            for (double value : d.averageFrameTime) {
                if (Double.isFinite(value) && value >= 0) {
                    frameTimeTotal += value;
                    frameTimeCount++;
                }
            }
            for (double value : d.frameTimeStdDev) {
                if (Double.isFinite(value) && value >= 0) {
                    stdDevTotal += value;
                    stdDevCount++;
                }
            }
            if (d.legacyStutterCountColumn) {
                for (double value : d.stutterCount) {
                    if (Double.isFinite(value) && value >= 0) {
                        legacyStutterTotal += value;
                        legacyStutterCount++;
                    }
                }
            }

            averageFrameTime = frameTimeCount > 0
                    ? frameTimeTotal / frameTimeCount : -1;
            frameTimeVariation = stdDevCount > 0
                    ? stdDevTotal / stdDevCount : -1;
            hitches = legacyStutterCount > 0
                    ? legacyStutterTotal / legacyStutterCount : -1;
            if (d.legacyStutterCountColumn) {
                hitchLabel = "LEGACY STUTTERS";
                hitchUnit = "avg/1s";
            }
        }

        String[] labels = {
                "AVG FRAME TIME",
                "FRAME-TIME VARIATION",
                hitchLabel,
                "JANK",
                "BIG JANK",
                "RECORDING GAPS",
                "FPS STABILITY",
                "1% FRAME LOW",
                "WORST 1% / 1,000 FRAMES"
        };

        String[] values = {
                averageFrameTime >= 0
                        ? String.format(Locale.US, "%.2f", averageFrameTime) : "--",
                frameTimeVariation >= 0
                        ? String.format(Locale.US, "%.2f", frameTimeVariation) : "--",
                hitches >= 0
                        ? String.format(Locale.US, "%.1f", hitches) : "--",
                janks >= 0
                        ? String.format(Locale.US, "%.0f", janks) : "--",
                bigJanks >= 0
                        ? String.format(Locale.US, "%.0f", bigJanks) : "--",
                recordingGaps >= 0
                        ? String.format(Locale.US, "%.0f", recordingGaps) : "--",
                stability >= 0
                        ? String.format(Locale.US, "%.1f%%", stability) : "--",
                onePercentLow >= 0
                        ? String.format(Locale.US, "%.1f", onePercentLow) : "--",
                worstOnePercentLow >= 0
                        ? String.format(Locale.US, "%.1f", worstOnePercentLow) : "--"
        };

        String[] units = {"ms", "ms", hitchUnit, "total", "total", "total", "", "FPS", "FPS"};

        LinearLayout metricsContainer = new LinearLayout(context);
        metricsContainer.setOrientation(LinearLayout.VERTICAL);

        LinearLayout firstRow = new LinearLayout(context);
        firstRow.setOrientation(LinearLayout.HORIZONTAL);
        firstRow.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout secondRow = new LinearLayout(context);
        secondRow.setOrientation(LinearLayout.HORIZONTAL);
        secondRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout thirdRow = new LinearLayout(context);
        thirdRow.setOrientation(LinearLayout.HORIZONTAL);
        thirdRow.setGravity(Gravity.CENTER_VERTICAL);

        metricsContainer.addView(firstRow);
        metricsContainer.addView(secondRow);
        metricsContainer.addView(thirdRow);

        for (int i = 0; i < labels.length; i++) {

            LinearLayout metric = new LinearLayout(context);
            metric.setOrientation(LinearLayout.VERTICAL);
            metric.setGravity(Gravity.CENTER);

            TextView label = new TextView(context);
            label.setText(labels[i]);
            label.setTextSize(sp(10));
            label.setTextColor(muted);
            label.setGravity(Gravity.CENTER);
            label.setMaxLines(2);
            label.setIncludeFontPadding(false);

            metric.addView(label, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(34)));

            TextView value = new TextView(context);
            value.setText(values[i]);
            value.setTextSize(sp(20));
            value.setTypeface(null, android.graphics.Typeface.BOLD);
            value.setTextColor(white);
            value.setGravity(Gravity.CENTER);
            value.setSingleLine(true);
            value.setIncludeFontPadding(false);

            metric.addView(value, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(32)));

            TextView unit = new TextView(context);
            unit.setText(units[i]);
            unit.setTextSize(sp(12));
            unit.setTextColor(muted);
            unit.setGravity(Gravity.CENTER);
            unit.setIncludeFontPadding(false);

            metric.addView(unit, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(18)));

            LinearLayout currentRow = i < 3 ? firstRow : (i < 6 ? secondRow : thirdRow);

            currentRow.addView(metric, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            if (i % 3 != 2) {
                View divider = new View(context);
                divider.setBackgroundColor((minimal ? AppUiStyle.minimalLine(context) : material ? AppUiStyle.OUTLINE : Color.rgb(52, 65, 81)));

                currentRow.addView(divider,
                        new LinearLayout.LayoutParams(dp(1), dp(82)));
            }
        }

        View horizontalDivider = new View(context);
        horizontalDivider.setBackgroundColor((minimal ? AppUiStyle.minimalLine(context) : material ? AppUiStyle.OUTLINE : Color.rgb(52, 65, 81)));

        LinearLayout.LayoutParams horizontalParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        horizontalParams.topMargin = dp(8);
        horizontalParams.bottomMargin = dp(8);

        metricsContainer.addView(horizontalDivider, 1, horizontalParams);
        View secondHorizontalDivider = new View(context);
        secondHorizontalDivider.setBackgroundColor((minimal ? AppUiStyle.minimalLine(context) : material ? AppUiStyle.OUTLINE : Color.rgb(52, 65, 81)));
        LinearLayout.LayoutParams secondDividerParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        secondDividerParams.topMargin = dp(8);
        secondDividerParams.bottomMargin = dp(8);
        metricsContainer.addView(secondHorizontalDivider, 3, secondDividerParams);

        card.addView(metricsContainer);

        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(14);

        layout.addView(card, params);
    }

    // ---------- Chart card (single and multi-series) ----------

    private void addPlot(LinearLayout card, View chart) {
        android.graphics.drawable.GradientDrawable chartBg =
                new android.graphics.drawable.GradientDrawable();
        chartBg.setColor(minimal ? AppUiStyle.minimalBg(context) : material ? AppUiStyle.SURFACE : Color.rgb(13, 18, 26));
        if (!material) chartBg.setStroke(dp(1), minimal ? AppUiStyle.minimalLine(context) : Color.rgb(55, 70, 88));
        chartBg.setCornerRadius(dp(minimal ? 6 : material ? 16 : 9));
        chart.setBackground(chartBg);

        LinearLayout.LayoutParams chartParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(chartHeightDp));
        chartParams.bottomMargin = dp(8);
        card.addView(chart, chartParams);
    }

    private void addChartStats(LinearLayout card, String[] statLabels, String[] statValues, int muted) {
        LinearLayout statsRow = new LinearLayout(context);
        statsRow.setOrientation(LinearLayout.HORIZONTAL);
        statsRow.setGravity(Gravity.CENTER_VERTICAL);
        statsRow.setPadding(0, dp(5), 0, dp(5));

        for (int i = 0; i < statLabels.length; i++) {

            LinearLayout statColumn = new LinearLayout(context);
            statColumn.setOrientation(LinearLayout.VERTICAL);
            statColumn.setGravity(Gravity.CENTER);
            statColumn.setTranslationY(-dp(3));

            TextView statLabel = new TextView(context);
            statLabel.setText(statLabels[i]);
            statLabel.setTextSize(sp(10));
            statLabel.setTextColor(muted);
            statLabel.setGravity(Gravity.CENTER);
            statLabel.setIncludeFontPadding(false);

            TextView statValue = new TextView(context);
            statValue.setText(statValues[i]);
            statValue.setTextSize(sp(15));
            statValue.setTypeface(null, android.graphics.Typeface.BOLD);
            statValue.setTextColor(AppUiStyle.foreground(context));
            statValue.setGravity(Gravity.CENTER);
            statValue.setSingleLine(true);
            statValue.setIncludeFontPadding(false);

            statColumn.addView(statLabel);
            statColumn.addView(statValue);

            statsRow.addView(statColumn, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            if (i < statLabels.length - 1) {
                View statDivider = new View(context);
                statDivider.setBackgroundColor((minimal ? AppUiStyle.minimalLine(context) : material ? AppUiStyle.OUTLINE : Color.rgb(52, 65, 81)));

                statsRow.addView(statDivider,
                        new LinearLayout.LayoutParams(dp(1), dp(36)));
            }
        }

        card.addView(statsRow);
    }

    private void addMultiChart(LinearLayout layout, String title,
                               List<List<Double>> series,
                               List<String> names, String unit) {

        List<Double> times = d.times;

        int headingColor = getAppAccentColor();
        int green = getAppAccentColor();
        int muted = (minimal ? AppUiStyle.minimalMuted(context) : material ? AppUiStyle.MUTED : Color.rgb(145, 160, 180));

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(11), dp(10), dp(11), dp(9));
        card.setBackground(cardBackground());
        card.setElevation(material || minimal ? 0 : dp(4));

        TextView heading = sectionHeading(title);
        boolean isFpsChart = "FPS OVER TIME".equals(title);
        android.content.SharedPreferences appPrefs =
                context.getSharedPreferences("app_settings", Context.MODE_PRIVATE);

// Master setting (Settings tab) and this chart's own on/off state.
        boolean thermalAllowed = appPrefs.getBoolean("show_thermal_throttling", true);
        boolean thermalOn = isFpsChart && thermalAllowed
                && appPrefs.getBoolean("analysis_thermal_visible", true);

        MiniSwitch thermalSwitch = isFpsChart
                ? new MiniSwitch(context, getAppAccentColor()) : null;

        if (isFpsChart) {
            thermalSwitch.setChecked(thermalOn);

            LinearLayout headingRow = new LinearLayout(context);
            headingRow.setOrientation(LinearLayout.HORIZONTAL);
            headingRow.setGravity(Gravity.CENTER_VERTICAL);
            headingRow.setPadding(0, 0, 0, dp(6));

            headingRow.addView(heading, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            if (thermalAllowed) {
                android.widget.FrameLayout switchHolder = new android.widget.FrameLayout(context);
                switchHolder.setContentDescription("Show thermal throttling");
                switchHolder.setClickable(true);
                switchHolder.setFocusable(true);
                switchHolder.setOnClickListener(v -> thermalSwitch.toggle());
                switchHolder.addView(thermalSwitch, new android.widget.FrameLayout.LayoutParams(
                        dp(28), dp(16), Gravity.CENTER));
                headingRow.addView(switchHolder, new LinearLayout.LayoutParams(
                        dp(36), LinearLayout.LayoutParams.MATCH_PARENT));
            }


            headingRow.addView(createInfoButton(
                    "Thermal throttling",
                    thermalAllowed
                            ? "Data may not be available on all devices. Availability depends on the device's hardware and Android implementation."
                            : "Thermal throttling is turned off in Settings. Turn on \"Show thermal throttling\" under Settings > Analysis Display to use this toggle.\n\nData may not be available on all devices. Availability depends on the device's hardware and Android implementation.",
                    "Thermal throttling information"));
            card.addView(headingRow);
        } else {
            card.addView(heading);
        }

        // GRAPH
        ChartView chart = new ChartView(context, series, times, getAppAccentColor(),
                "CPU CORE LOAD".equals(title),
                isFpsChart ? d.thermalStatus : null,
                thermalOn,
                contentScale,
                unit);

        addPlot(card, chart);

        if (isFpsChart) {
            LinearLayout thermalLegend = new LinearLayout(context);
            thermalLegend.setOrientation(LinearLayout.HORIZONTAL);
            thermalLegend.setGravity(Gravity.CENTER_VERTICAL);
            thermalLegend.setPadding(dp(3), 0, 0, dp(5));

            TextView statusLabel = new TextView(context);
            statusLabel.setText("THERMAL THROTTLING  \u00B7");
            statusLabel.setTextSize(sp(10));
            statusLabel.setTextColor(muted);
            statusLabel.setSingleLine(true);
            thermalLegend.addView(statusLabel,
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT));

            TextView lightLabel = new TextView(context);
            lightLabel.setText("\uD83D\uDFE0 LIGHT");
            lightLabel.setTextSize(sp(10));
            lightLabel.setTextColor(muted);
            lightLabel.setGravity(Gravity.CENTER);
            lightLabel.setSingleLine(true);
            thermalLegend.addView(lightLabel,
                    new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            TextView moderateLabel = new TextView(context);
            moderateLabel.setText("\uD83D\uDD34 MODERATE+");
            moderateLabel.setTextSize(sp(10));
            moderateLabel.setTextColor(muted);
            moderateLabel.setGravity(Gravity.CENTER);
            moderateLabel.setSingleLine(true);
            thermalLegend.addView(moderateLabel,
                    new LinearLayout.LayoutParams(
                            0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            card.addView(thermalLegend);

            thermalLegend.setVisibility(thermalOn ? View.VISIBLE : View.GONE);

            thermalSwitch.setOnCheckedChangeListener(checked -> {
                appPrefs.edit().putBoolean("analysis_thermal_visible", checked).apply();
                chart.setThermalEnabled(checked);
                thermalLegend.setVisibility(checked ? View.VISIBLE : View.GONE);
            });
        }

        // CPU CORE CARDS INSIDE CHART CARD
        if (title.equals("CPU CORE LOAD")
                || title.equals("CPU CORE FREQUENCY")) {

            LinearLayout cpuGrid = new LinearLayout(context);
            cpuGrid.setOrientation(LinearLayout.VERTICAL);
            cpuGrid.setPadding(0, dp(2), 0, 0);

            // Two cards per row; one row per pair of cores this session recorded.
            int coreCards = title.equals("CPU CORE LOAD")
                    ? d.activeCpuCoreCount()
                    : d.activeCpuFreqCoreCount();
            int cardRows = (coreCards + 1) / 2;

            for (int row = 0; row < cardRows; row++) {
                LinearLayout cpuRow = new LinearLayout(context);
                cpuRow.setOrientation(LinearLayout.HORIZONTAL);

                for (int col = 0; col < 2; col++) {
                    int core = row * 2 + col;
                    if (core >= coreCards) {
                        // Odd core count: keep the last card the same width as the others.
                        LinearLayout.LayoutParams spacerParams =
                                new LinearLayout.LayoutParams(
                                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                        spacerParams.setMargins(dp(2), dp(2), dp(2), dp(2));
                        cpuRow.addView(new View(context), spacerParams);
                        continue;
                    }
                    List<Double> values = title.equals("CPU CORE LOAD")
                            ? d.cpu.get(core)
                            : d.cpuFreq.get(core);

                    double total = 0;
                    double min = Double.MAX_VALUE;
                    double max = -Double.MAX_VALUE;
                    int count = 0;

                    for (double value : values) {
                        if (!Double.isFinite(value) || value == -1) continue;

                        total += value;
                        min = Math.min(min, value);
                        max = Math.max(max, value);
                        count++;
                    }

                    LinearLayout coreCard = new LinearLayout(context);
                    coreCard.setOrientation(LinearLayout.VERTICAL);
                    coreCard.setPadding(dp(6), dp(6), dp(6), dp(6));

                    android.graphics.drawable.GradientDrawable coreBg =
                            new android.graphics.drawable.GradientDrawable();
                    coreBg.setColor(minimal ? AppUiStyle.minimalSurfaceColor(context) : material ? AppUiStyle.SURFACE : Color.rgb(31, 42, 56));
                    coreBg.setCornerRadius(dp(8));
                    if (!material) coreBg.setStroke(dp(1), minimal ? AppUiStyle.minimalLine(context) : Color.rgb(55, 70, 88));

                    coreCard.setBackground(coreBg);
                    coreCard.setElevation(minimal ? 0 : dp(2));

                    TextView coreName = new TextView(context);
                    coreName.setText("CPU " + core);
                    coreName.setTextSize(sp(11));
                    coreName.setTypeface(null, android.graphics.Typeface.BOLD);
                    coreName.setTextColor(ChartView.colorsForCore(core));

                    LinearLayout statsRow = new LinearLayout(context);
                    statsRow.setOrientation(LinearLayout.HORIZONTAL);
                    statsRow.setGravity(Gravity.CENTER_VERTICAL);

                    TextView avgValue = null;
                    android.widget.ProgressBar bar = null;

                    if (title.equals("CPU CORE LOAD")) {

                        coreCard.addView(coreName);

                        statsRow.setPadding(0, dp(4), 0, 0);

                        LinearLayout avgColumn = new LinearLayout(context);
                        avgColumn.setOrientation(LinearLayout.VERTICAL);
                        avgColumn.setLayoutParams(
                                new LinearLayout.LayoutParams(
                                        dp(45),
                                        LinearLayout.LayoutParams.WRAP_CONTENT));

                        TextView avgLabel = new TextView(context);
                        avgLabel.setText("AVG LOAD");
                        avgLabel.setTextSize(sp(8));
                        avgLabel.setTextColor(muted);

                        avgValue = new TextView(context);
                        avgValue.setTextSize(sp(14));
                        avgValue.setTypeface(null, android.graphics.Typeface.BOLD);
                        avgValue.setTextColor(green);

                        avgColumn.addView(avgLabel);
                        avgColumn.addView(avgValue);
                        statsRow.addView(avgColumn);

                        bar = new android.widget.ProgressBar(
                                context, null,
                                android.R.attr.progressBarStyleHorizontal);

                        bar.setMax(100);
                        bar.setProgressTintList(
                                android.content.res.ColorStateList.valueOf(green));
                        bar.setProgressBackgroundTintList(
                                android.content.res.ColorStateList.valueOf(
                                        (minimal ? AppUiStyle.minimalLine(context) : material ? AppUiStyle.OUTLINE : Color.rgb(52, 65, 81))));

                        LinearLayout.LayoutParams barParams =
                                new LinearLayout.LayoutParams(0, dp(7), 1f);
                        barParams.setMargins(dp(3), 0, dp(3), 0);
                        statsRow.addView(bar, barParams);

                    } else {
                        coreName.setGravity(Gravity.CENTER_VERTICAL);
                        statsRow.setMinimumHeight(dp(36));

                        statsRow.addView(coreName,
                                new LinearLayout.LayoutParams(0, dp(36), 1f));
                    }

                    if (title.equals("CPU CORE LOAD")) {
                        LinearLayout minMax = new LinearLayout(context);
                        minMax.setOrientation(LinearLayout.VERTICAL);
                        minMax.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
                        minMax.setPadding(dp(3), 0, 0, 0);

                        TextView minValue = new TextView(context);
                        minValue.setTextSize(sp(8));
                        minValue.setTextColor(muted);

                        TextView maxValue = new TextView(context);
                        maxValue.setTextSize(sp(8));
                        maxValue.setTextColor(muted);

                        if (count > 0) {
                            double average = total / count;

                            avgValue.setText(String.format(
                                    Locale.US, "%.0f%%", average));
                            minValue.setText(String.format(
                                    Locale.US, "MIN %.0f%%", min));
                            maxValue.setText(String.format(
                                    Locale.US, "MAX %.0f%%", max));
                            bar.setProgress((int) Math.round(
                                    Math.max(0, Math.min(100, average))));
                        } else {
                            avgValue.setText("--");
                            minValue.setText("MIN --");
                            maxValue.setText("MAX --");
                            bar.setProgress(0);
                        }

                        minMax.addView(minValue);
                        minMax.addView(maxValue);

                        statsRow.addView(minMax);
                    } else {
                        LinearLayout minMax = new LinearLayout(context);
                        minMax.setOrientation(LinearLayout.HORIZONTAL);
                        minMax.setGravity(Gravity.CENTER_VERTICAL);
                        minMax.setPadding(dp(3), 0, 0, 0);

                        LinearLayout labelCol = new LinearLayout(context);
                        labelCol.setOrientation(LinearLayout.VERTICAL);
                        labelCol.setGravity(Gravity.START);

                        TextView minLabel = new TextView(context);
                        minLabel.setText("MIN");
                        minLabel.setTextSize(sp(8));
                        minLabel.setTextColor(muted);

                        TextView maxLabel = new TextView(context);
                        maxLabel.setText("MAX");
                        maxLabel.setTextSize(sp(8));
                        maxLabel.setTextColor(muted);

                        labelCol.addView(minLabel);
                        labelCol.addView(maxLabel);

                        LinearLayout valueCol = new LinearLayout(context);
                        valueCol.setOrientation(LinearLayout.VERTICAL);
                        valueCol.setGravity(Gravity.START);

                        TextView minValue = new TextView(context);
                        minValue.setTextSize(sp(8));
                        minValue.setTextColor(muted);
                        minValue.setSingleLine(true);

                        TextView maxValue = new TextView(context);
                        maxValue.setTextSize(sp(8));
                        maxValue.setTextColor(muted);
                        maxValue.setSingleLine(true);

                        if (count > 0) {
                            minValue.setText(String.format(Locale.US, "%.1f MHz", min));
                            maxValue.setText(String.format(Locale.US, "%.1f MHz", max));
                        } else {
                            minValue.setText("--");
                            maxValue.setText("--");
                        }

                        valueCol.addView(minValue);
                        valueCol.addView(maxValue);

                        int valueColW = (int) Math.ceil(
                                minValue.getPaint().measureText("9999.9 MHz")) + dp(2);

                        LinearLayout.LayoutParams labelParams =
                                new LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams.WRAP_CONTENT,
                                        LinearLayout.LayoutParams.WRAP_CONTENT);
                        labelParams.rightMargin = dp(4);
                        minMax.addView(labelCol, labelParams);
                        minMax.addView(valueCol, new LinearLayout.LayoutParams(
                                valueColW, LinearLayout.LayoutParams.WRAP_CONTENT));

                        statsRow.addView(minMax);
                    }
                    coreCard.addView(statsRow);

                    LinearLayout.LayoutParams cardParams =
                            new LinearLayout.LayoutParams(
                                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    cardParams.setMargins(dp(2), dp(2), dp(2), dp(2));
                    cpuRow.addView(coreCard, cardParams);
                }

                cpuGrid.addView(cpuRow);
            }

            card.addView(cpuGrid);
        }

        // STATISTICS (AVG / MIN / MAX)
        // Use the same full recording range as the chart above.

        if (!title.equals("CPU CORE LOAD")
                && !title.equals("CPU CORE FREQUENCY")) {

            for (int s = 0; s < series.size(); s++) {

                List<Double> values = series.get(s);

                double min = Double.MAX_VALUE;
                double max = -Double.MAX_VALUE;
                double total = 0;
                int count = 0;

                for (int i = 0; i < values.size() && i < times.size(); i++) {
                    double value = values.get(i);

                    if (!Double.isFinite(times.get(i))
                            || !Double.isFinite(value)
                            || (value == -1 && !title.equals("BATTERY POWER"))
                            || (value < 0
                            && !title.equals("BATTERY CURRENT")
                            && !title.equals("BATTERY POWER"))) continue;

                    min = Math.min(min, value);
                    max = Math.max(max, value);
                    total += value;
                    count++;
                }

                boolean minMaxOnly = title.equals("CPU TEMPERATURE")
                        || title.equals("GPU TEMPERATURE")
                        || title.equals("SOC TEMPERATURE") || title.equals("SOC HOTSPOT (ESTIMATED)")
                        || title.equals("GPU FREQUENCY")
                        || title.equals("BATTERY TEMPERATURE")
                        || title.equals("BATTERY VOLTAGE")
                        || title.equals("BATTERY LEVEL");
                String[] statLabels = minMaxOnly
                        ? new String[]{"MIN", "MAX"}
                        : new String[]{"AVG", "MIN", "MAX"};

                String[] statValues = count > 0
                        ? (minMaxOnly
                        ? new String[]{
                        String.format(Locale.US, "%.2f %s", min, unit),
                        String.format(Locale.US, "%.2f %s", max, unit)
                }
                        : new String[]{
                        String.format(Locale.US, "%.2f %s", total / count, unit),
                        String.format(Locale.US, "%.2f %s", min, unit),
                        String.format(Locale.US, "%.2f %s", max, unit)
                })
                        : (minMaxOnly
                        ? new String[]{"--", "--"}
                        : new String[]{"--", "--", "--"});

                if (title.equals("GPU FREQUENCY") && count > 0) {
                    statValues[0] = String.format(Locale.US, "%.1f %s", min, unit);
                    statValues[1] = String.format(Locale.US, "%.1f %s", max, unit);
                }

                if (series.size() > 1) {
                    TextView seriesName = new TextView(context);
                    seriesName.setText(names.get(s));
                    seriesName.setTextSize(sp(11));
                    seriesName.setTextColor(muted);
                    seriesName.setTypeface(null, android.graphics.Typeface.BOLD);
                    seriesName.setPadding(0, dp(8), 0, dp(4));
                    card.addView(seriesName);
                }

                addChartStats(card, statLabels, statValues, muted);
            }
        }

        // CPU cluster legend: align its three equal sections with the
        // two-column core cards above. Other charts have no footer.
        if (title.equals("CPU CORE LOAD")
                || title.equals("CPU CORE FREQUENCY")) {

            View divider = new View(context);
            divider.setBackgroundColor((minimal ? AppUiStyle.minimalLine(context) : material ? AppUiStyle.OUTLINE : Color.rgb(65, 82, 101)));
            card.addView(divider, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

            LinearLayout legendRow = new LinearLayout(context);
            legendRow.setOrientation(LinearLayout.HORIZONTAL);
            legendRow.setGravity(Gravity.CENTER_VERTICAL);
            legendRow.setPadding(dp(3), dp(7), dp(3), 0);

            String[] legendLabels = {
                    "\uD83D\uDD34 Performance",
                    "\uD83D\uDFE2 Normal",
                    "\uD83D\uDD35 Efficiency"
            };

            for (String label : legendLabels) {
                TextView legend = new TextView(context);
                legend.setText(label);
                legend.setTextSize(sp(10));
                legend.setTextColor(muted);
                legend.setGravity(Gravity.CENTER);
                legend.setSingleLine(true);

                legendRow.addView(legend, new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            }

            card.addView(legendRow);
        }

        LinearLayout.LayoutParams cardParams =
                new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT);
        cardParams.topMargin = dp(10);

        if (title.equals("CPU CORE FREQUENCY")) {
            addResidencySection(card, true, getAppAccentColor());
        } else if (title.equals("GPU FREQUENCY")) {
            addResidencySection(card, false, getAppAccentColor());
        }

        layout.addView(card, cardParams);
    }

    // ---------- The line chart itself ----------

    private static class ChartView extends View implements ChartGestures.Plot {

        static int colorsForCore(int index) {
            switch (CpuCoreClassifier.getCoreType(index)) {
                case CpuCoreClassifier.EFFICIENCY:
                    return Color.rgb(65, 190, 255);
                case CpuCoreClassifier.NORMAL:
                    return Color.rgb(100, 220, 130);
                case CpuCoreClassifier.PERFORMANCE:
                    return Color.rgb(255, 100, 100);
                default:
                    int[] fallback = {
                            Color.rgb(65, 190, 255),
                            Color.rgb(255, 100, 100),
                            Color.rgb(100, 220, 130),
                            Color.rgb(255, 190, 70),
                            Color.rgb(190, 130, 255),
                            Color.rgb(255, 130, 200),
                            Color.rgb(100, 220, 220),
                            Color.rgb(220, 220, 220),
                            Color.rgb(170, 210, 90),
                            Color.rgb(240, 150, 100)
                    };
                    return fallback[index % fallback.length];
            }
        }

        private final List<List<Double>> series;
        private final List<Double> times;
        private final double[][] seriesRaw;
        private final double[] timesRaw;
        private final double[] thermalRaw;
        private final boolean material, minimal;
        private final int accent;
        private final boolean wholeNumberYAxis;
        private final List<Double> thermalStatus;
        private boolean thermalEnabled;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final DashPathEffect boundaryDash;
        private final android.graphics.RectF tooltipRect = new android.graphics.RectF();
        private int selectedThermalPeriod = -1;

        // Precomputed immutable session bounds & thermal periods (computed once).
        private final double minVal;
        private final double maxVal;
        private final double valRange;
        private final ChartGestures gestures;
        private final double fullStart, fullEnd;
        private double startTime;
        private double endTime;
        private double timeRange;
        private final boolean hasData;
        private final List<ThermalPeriod> thermalPeriods;
        private final String unit;
        private final float touchSlop;
        private float textScale;
        private boolean liveScaling = false;
        private final android.graphics.RectF liveDestRect = new android.graphics.RectF();

        private int scrubIndex = -1;
        private boolean scrubDragging = false;
        private float touchDownX;
        private float touchDownY;
        private final android.graphics.RectF scrubRect = new android.graphics.RectF();
        private final Paint.FontMetrics scrubFontMetrics = new Paint.FontMetrics();
        private String[] scrubCells = new String[0];

        void setTextScale(float scale, boolean settled) {
            boolean scaleChanged = Math.abs(this.textScale - scale) >= 0.001f;
            this.textScale = scale;
            if (settled) {
                if (liveScaling || scaleChanged) {
                    liveScaling = false;
                    cachedWidth = -1;
                    invalidate();
                }
            } else {
                liveScaling = true;
                invalidate();
            }
        }
        private String startTimeStr;
        private String endTimeStr;

        // Cached geometry built once per (width, height).
        private int cachedWidth = -1;
        private int cachedHeight = -1;
        private Path[] cachedLinePaths;
        private Path cachedFillPath;
        private android.graphics.LinearGradient cachedFillShader;
        private android.graphics.Bitmap cachedBitmap;

        private static class ThermalPeriod {
            final int severity;
            final double start;
            final double end;
            ThermalPeriod(int severity, double start, double end) {
                this.severity = severity;
                this.start = start;
                this.end = end;
            }
        }

        private final float chartLeft = 65f;
        private float chartRight;
        private float chartTop;
        private float chartBottom;

        private boolean validChartValue(double value) {
            return Double.isFinite(value) && (value != -1 || "W".equals(unit));
        }

        ChartView(Context context,
                  List<List<Double>> series,
                  List<Double> times,
                  int accent,
                  boolean wholeNumberYAxis,
                  List<Double> thermalStatus,
                  boolean thermalEnabled,
                  float textScale,
                  String unit) {
            super(context);
            this.material = AppUiStyle.MATERIAL.equals(AppUiStyle.selected(context));
            this.minimal = AppUiStyle.MINIMAL.equals(AppUiStyle.selected(context));
            this.series = series;
            this.times = times;
            this.accent = accent;
            this.wholeNumberYAxis = wholeNumberYAxis;
            this.thermalStatus = thermalStatus;
            this.timesRaw = times instanceof SessionData.DoubleList
                    ? ((SessionData.DoubleList) times).rawArray() : null;
            this.thermalRaw = thermalStatus instanceof SessionData.DoubleList
                    ? ((SessionData.DoubleList) thermalStatus).rawArray() : null;
            this.seriesRaw = new double[series.size()][];
            for (int s = 0; s < series.size(); s++) {
                List<Double> list = series.get(s);
                this.seriesRaw[s] = list instanceof SessionData.DoubleList
                        ? ((SessionData.DoubleList) list).rawArray() : null;
            }
            this.thermalEnabled = thermalEnabled;
            this.textScale = textScale;
            this.unit = unit != null ? unit : "";
            this.touchSlop = android.view.ViewConfiguration.get(context).getScaledTouchSlop();
            this.boundaryDash = new DashPathEffect(
                    new float[]{dp(4), dp(3)}, 0);

            double min = Double.MAX_VALUE;
            double max = -Double.MAX_VALUE;
            for (int s = 0; s < series.size(); s++) {
                List<Double> values = series.get(s);
                double[] vRaw = seriesRaw[s];
                int pointCount = Math.min(values.size(), times.size());
                for (int i = 0; i < pointCount; i++) {
                    double value = vRaw != null ? vRaw[i] : values.get(i);
                    double time = timesRaw != null ? timesRaw[i] : times.get(i);
                    if (validChartValue(value) && Double.isFinite(time)) {
                        if (value < min) min = value;
                        if (value > max) max = value;
                    }
                }
            }

            double tStart = Double.POSITIVE_INFINITY;
            double tEnd = Double.NEGATIVE_INFINITY;
            for (int i = 0, n = times.size(); i < n; i++) {
                double time = timesRaw != null ? timesRaw[i] : times.get(i);
                if (!Double.isFinite(time)) continue;
                if (time < tStart) tStart = time;
                if (time > tEnd) tEnd = time;
            }

            if (min != Double.MAX_VALUE && tStart != Double.POSITIVE_INFINITY) {
                if (max - min < 0.001) {
                    max += 1;
                    min -= 1;
                }
                this.hasData = true;
                this.minVal = min;
                this.maxVal = max;
                this.valRange = max - min;
                this.startTime = tStart;
                this.endTime = tEnd;
                this.timeRange = tEnd - tStart;
                this.startTimeStr = formatTime(tStart);
                this.endTimeStr = formatTime(tEnd);
            } else {
                this.hasData = false;
                this.minVal = 0;
                this.maxVal = 1;
                this.valRange = 1;
                this.startTime = 0;
                this.endTime = 0;
                this.timeRange = 0;
                this.startTimeStr = "";
                this.endTimeStr = "";
            }

            fullStart = startTime;
            fullEnd = endTime;
            gestures = new ChartGestures(this, times.size(), this::windowChanged);
            this.thermalPeriods = computeThermalPeriods();
        }

        @Override public void navigation(boolean enabled) {
            gestures.enable(enabled);
            if (!enabled && cachedBitmap == null) cachedWidth = -1;
            removeCallbacks(hold);
            scrubDragging = false;
            selectedThermalPeriod = scrubIndex = -1;
            invalidate();
        }

        private void windowChanged() {
            ChartViewport range = gestures.window;
            startTime = range.first == 0 ? fullStart : times.get(range.first);
            int end = range.first + range.count;
            endTime = end == times.size() ? fullEnd : times.get(end - 1);
            if (!Double.isFinite(startTime) || !Double.isFinite(endTime) || endTime < startTime) {
                startTime = fullStart;
                endTime = fullEnd;
            }
            timeRange = endTime - startTime;
            startTimeStr = formatTime(startTime);
            endTimeStr = formatTime(endTime);
            cachedWidth = -1;
            invalidate();
        }

        private boolean thermalOn() {
            return thermalStatus != null && thermalEnabled;
        }

        void setThermalEnabled(boolean enabled) {
            thermalEnabled = enabled;
            if (!enabled) selectedThermalPeriod = -1;
            invalidate();
        }

        private List<ThermalPeriod> computeThermalPeriods() {
            List<ThermalPeriod> periods = new ArrayList<>();
            if (thermalStatus == null || series.isEmpty()) return periods;
            int count = Math.min(Math.min(thermalStatus.size(), times.size()),
                    series.get(0).size());
            for (int i = 0; i + 1 < count; i++) {
                double statusValue = thermalRaw != null ? thermalRaw[i] : thermalStatus.get(i);
                double from = timesRaw != null ? timesRaw[i] : times.get(i);
                double to = timesRaw != null ? timesRaw[i + 1] : times.get(i + 1);
                if (!Double.isFinite(statusValue) || statusValue < 1
                        || !Double.isFinite(from) || !Double.isFinite(to) || to <= from) continue;
                int severity = statusValue >= 2 ? 2 : 1;
                if (!periods.isEmpty()) {
                    ThermalPeriod previous = periods.get(periods.size() - 1);
                    if (previous.severity == severity && Math.abs(previous.end - from) < 0.001) {
                        periods.set(periods.size() - 1, new ThermalPeriod(severity, previous.start, to));
                        continue;
                    }
                }
                periods.add(new ThermalPeriod(severity, from, to));
            }
            return periods;
        }

        private void ensureGeometry(int width, int height) {
            if (cachedWidth == width && cachedHeight == height && cachedLinePaths != null) {
                return;
            }
            cachedWidth = width;
            cachedHeight = height;

            chartTop = dp(26); // room for the thermal track + tooltip
            chartRight = width - 15f;
            chartBottom = height - 42f;

            float plotWidth = Math.max(1f, chartRight - chartLeft);
            float plotHeight = Math.max(1f, chartBottom - chartTop);
            // 3 px stroke width: bucketing every 3 px is visually identical and 3x faster.
            int buckets = Math.max(1, (int) Math.ceil(plotWidth / 3f));

            if (cachedBitmap != null) {
                cachedBitmap.recycle();
                cachedBitmap = null;
            }

            cachedLinePaths = new Path[series.size()];
            cachedFillPath = null;
            cachedFillShader = null;

            for (int s = 0; s < series.size(); s++) {
                List<Double> values = series.get(s);
                double[] vRaw = seriesRaw[s];
                int first = gestures.window.first;
                int pointCount = Math.min(values.size(), first + gestures.window.count);
                Path path = new Path();
                boolean started = false;
                float firstX = 0, lastX = 0;

                if (pointCount - first <= buckets * 2) {
                    // Small session: plot exact raw points directly.
                    for (int i = first; i < pointCount; i++) {
                        double value = vRaw != null ? vRaw[i] : values.get(i);
                        double time = timesRaw != null ? timesRaw[i] : times.get(i);
                        if (!validChartValue(value) || !Double.isFinite(time)) {
                            continue;
                        }
                        double timePos = timeRange > 0
                                ? (time - startTime) / timeRange
                                : (double) (i - first) / Math.max(1, gestures.window.count - 1);
                        float x = chartLeft + plotWidth * (float) Math.max(0, Math.min(1, timePos));
                        float y = chartBottom - (float) ((value - minVal) / valRange) * plotHeight;
                        if (!started) {
                            path.moveTo(x, y);
                            firstX = x;
                            started = true;
                        } else {
                            path.lineTo(x, y);
                        }
                        lastX = x;
                    }
                } else {
                    // Large session: min/max envelope decimation per pixel column.
                    int curBucket = -1;
                    float bFirstX = 0, bLastX = 0;
                    float bFirstY = 0, bMinY = 0, bMaxY = 0, bLastY = 0;
                    int bMinIdx = 0, bMaxIdx = 0;
                    int bCount = 0;

                    for (int i = first; i < pointCount; i++) {
                        double value = vRaw != null ? vRaw[i] : values.get(i);
                        double time = timesRaw != null ? timesRaw[i] : times.get(i);
                        if (!validChartValue(value) || !Double.isFinite(time)) {
                            continue;
                        }
                        double timePos = timeRange > 0
                                ? (time - startTime) / timeRange
                                : (double) (i - first) / Math.max(1, gestures.window.count - 1);
                        double clamped = Math.max(0, Math.min(1, timePos));
                        float x = chartLeft + plotWidth * (float) clamped;
                        float y = chartBottom - (float) ((value - minVal) / valRange) * plotHeight;
                        int bucket = Math.min(buckets - 1, (int) (clamped * buckets));

                        if (bucket != curBucket) {
                            if (bCount > 0) {
                                started = flushBucket(path, started,
                                        bFirstX, bLastX, bFirstY, bMinY, bMaxY, bLastY,
                                        bMinIdx, bMaxIdx, bCount);
                                if (firstX == 0 && started) firstX = bFirstX;
                                lastX = bLastX;
                            }
                            curBucket = bucket;
                            bFirstX = x;
                            bLastX = x;
                            bFirstY = y;
                            bMinY = y;
                            bMaxY = y;
                            bLastY = y;
                            bMinIdx = i;
                            bMaxIdx = i;
                            bCount = 1;
                        } else {
                            bLastX = x;
                            bLastY = y;
                            if (y < bMinY) { bMinY = y; bMinIdx = i; }
                            if (y > bMaxY) { bMaxY = y; bMaxIdx = i; }
                            bCount++;
                        }
                    }
                    if (bCount > 0) {
                        started = flushBucket(path, started,
                                bFirstX, bLastX, bFirstY, bMinY, bMaxY, bLastY,
                                bMinIdx, bMaxIdx, bCount);
                        if (firstX == 0 && started) firstX = bFirstX;
                        lastX = bLastX;
                    }
                }

                if (!started) continue;
                cachedLinePaths[s] = path;

                // All themes use the same cached area fade for single-series
                // charts. Minimal's accent is already black or white.
                if (series.size() == 1) {
                    Path fill = new Path(path);
                    fill.lineTo(lastX, chartBottom);
                    fill.lineTo(firstX, chartBottom);
                    fill.close();
                    cachedFillPath = fill;
                    cachedFillShader = new android.graphics.LinearGradient(
                            0, chartTop, 0, chartBottom,
                            Color.argb(80, Color.red(accent), Color.green(accent), Color.blue(accent)),
                            Color.argb(0, Color.red(accent), Color.green(accent), Color.blue(accent)),
                            android.graphics.Shader.TileMode.CLAMP);
                }
            }
            if (!gestures.enabled && width > 0 && height > 0) {
                try {
                    android.graphics.Bitmap bmp = android.graphics.Bitmap.createBitmap(
                            width, height, android.graphics.Bitmap.Config.ARGB_8888);
                    android.graphics.Canvas offscreen = new android.graphics.Canvas(bmp);
                    drawStaticChart(offscreen);
                    cachedBitmap = bmp;
                } catch (OutOfMemoryError ignored) {
                    cachedBitmap = null;
                }
            }
        }

        private static boolean flushBucket(Path path, boolean started,
                                           float firstX, float lastX,
                                           float firstY, float minY, float maxY, float lastY,
                                           int minIdx, int maxIdx, int count) {
            if (!started) {
                path.moveTo(firstX, firstY);
                started = true;
            } else {
                path.lineTo(firstX, firstY);
            }
            if (count == 1) return true;

            float midX = (firstX + lastX) * 0.5f;
            float firstExtY = minIdx <= maxIdx ? minY : maxY;
            float secondExtY = minIdx <= maxIdx ? maxY : minY;
            if (firstExtY != firstY) path.lineTo(midX, firstExtY);
            if (secondExtY != firstExtY) path.lineTo(midX, secondExtY);
            if (lastY != secondExtY || lastX != midX) path.lineTo(lastX, lastY);
            return true;
        }

        private final Runnable hold = () -> {
            scrubDragging = true;
            selectedThermalPeriod = -1;
            scrubIndex = findNearestIndex(touchDownX);
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
            invalidate();
        };

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            if (!hasData || times.isEmpty()) return false;
            if (gestures.enabled) return gestures.touch(event, chartLeft, chartRight);
            if (event.getActionMasked() != MotionEvent.ACTION_MOVE) removeCallbacks(hold);

            float x = event.getX();
            float y = event.getY();

            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (y >= chartTop && y <= chartBottom) postDelayed(hold, 250);
                    touchDownX = x;
                    touchDownY = y;
                    scrubDragging = false;
                    return true;

                case MotionEvent.ACTION_MOVE: {
                    float dx = Math.abs(x - touchDownX);
                    float dy = Math.abs(y - touchDownY);
                    if (dx > touchSlop || dy > touchSlop) removeCallbacks(hold);
                    if (!scrubDragging && dx > touchSlop && dx > dy) {
                        scrubDragging = true;
                        selectedThermalPeriod = -1;
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(true);
                        }
                    }
                    if (scrubDragging) {
                        int idx = findNearestIndex(x);
                        if (idx != scrubIndex) {
                            scrubIndex = idx;
                            invalidate();
                        }
                    }
                    return true;
                }

                case MotionEvent.ACTION_UP:
                    if (scrubDragging) {
                        scrubDragging = false;
                        scrubIndex = -1;
                        if (getParent() != null) {
                            getParent().requestDisallowInterceptTouchEvent(false);
                        }
                        invalidate();
                        performClick();
                        return true;
                    }

                    // Tap on the thermal timeline bar (FPS chart only).
                    if (thermalOn() && timeRange > 0 && y <= chartTop + dp(12)) {
                        int hit = -1;
                        for (int i = 0; i < thermalPeriods.size(); i++) {
                            ThermalPeriod period = thermalPeriods.get(i);
                            if (period.end < startTime || period.start > endTime) continue;
                            float left = chartLeft + (chartRight - chartLeft)
                                    * (float) ((period.start - startTime) / timeRange);
                            float right = chartLeft + (chartRight - chartLeft)
                                    * (float) ((period.end - startTime) / timeRange);
                            if (x >= left - dp(8) && x <= right + dp(8)) {
                                hit = i;
                                break;
                            }
                        }
                        selectedThermalPeriod = hit;
                        scrubIndex = -1;
                        invalidate();
                        performClick();
                        return true;
                    }

                    // Tap inside the plot area to pin/unpin the scrubber.
                    selectedThermalPeriod = -1;
                    if (x >= chartLeft - dp(8) && x <= chartRight + dp(8)
                            && y >= chartTop && y <= chartBottom + dp(12)) {
                        int idx = findNearestIndex(x);
                        if (scrubIndex >= 0 && Math.abs(idx - scrubIndex) <= Math.max(0, gestures.window.count / 40)) {
                            scrubIndex = -1;
                        } else {
                            scrubIndex = idx;
                        }
                    } else {
                        scrubIndex = -1;
                    }
                    invalidate();
                    performClick();
                    return true;

                case MotionEvent.ACTION_CANCEL:
                    if (scrubDragging && getParent() != null) {
                        getParent().requestDisallowInterceptTouchEvent(false);
                    }
                    scrubDragging = false;
                    if (scrubIndex != -1) {
                        scrubIndex = -1;
                        invalidate();
                    }
                    return true;

                default:
                    return super.onTouchEvent(event);
            }
        }

        private int findNearestIndex(float touchX) {
            int first = gestures.window.first;
            int n = first + gestures.window.count;
            if (gestures.window.count <= 1) return first;

            float span = Math.max(1f, chartRight - chartLeft);
            double frac = Math.max(0.0, Math.min(1.0, (touchX - chartLeft) / span));
            if (timeRange <= 0) {
                return Math.min(n - 1, first + (int) Math.round(frac * (n - first - 1)));
            }

            double target = startTime + frac * timeRange;
            int lo = first;
            int hi = n - 1;
            while (lo < hi) {
                int mid = (lo + hi) >>> 1;
                double t = timesRaw != null ? timesRaw[mid] : times.get(mid);
                if (!Double.isFinite(t) || t < target) {
                    lo = mid + 1;
                } else {
                    hi = mid;
                }
            }
            if (lo > first) {
                double tCur = timesRaw != null ? timesRaw[lo] : times.get(lo);
                double tPrev = timesRaw != null ? timesRaw[lo - 1] : times.get(lo - 1);
                if (Double.isFinite(tPrev) && (!Double.isFinite(tCur)
                        || Math.abs(target - tPrev) <= Math.abs(tCur - target))) {
                    return lo - 1;
                }
            }
            return lo;
        }

        private int dp(float value) {
            return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
        }

        @Override
        public boolean performClick() {
            super.performClick();
            return true;
        }

        private String formatTime(double seconds) {
            int total = Math.max(0, (int) seconds);
            int minutes = total / 60;
            int secs = total % 60;

            if (minutes >= 60) {
                return String.format(Locale.US, "%d:%02d:%02d",
                        minutes / 60, minutes % 60, secs);
            }

            return String.format(Locale.US, "%02d:%02d", minutes, secs);
        }

        @Override
        protected void onDetachedFromWindow() {
            removeCallbacks(hold);
            super.onDetachedFromWindow();
            if (cachedBitmap != null) {
                cachedBitmap.recycle();
                cachedBitmap = null;
                cachedWidth = -1;
                cachedHeight = -1;
            }
        }

        private void drawStaticChart(Canvas canvas) {
            paint.setStrokeWidth(1.2f);
            paint.setColor((minimal ? AppUiStyle.minimalLine(getContext()) : material ? AppUiStyle.OUTLINE : Color.rgb(65, 78, 94)));
            paint.setStyle(Paint.Style.STROKE);

            for (int i = 0; i <= 4; i++) {
                float y = chartTop + (chartBottom - chartTop) * i / 4f;
                canvas.drawLine(chartLeft, y, chartRight, y, paint);
            }

            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(8f * getResources().getDisplayMetrics().scaledDensity);
            paint.setColor(minimal ? AppUiStyle.minimalMuted(getContext()) : Color.LTGRAY);

            for (int i = 0; i <= 4; i++) {
                double value = maxVal - valRange * i / 4.0;
                float y = chartTop + (chartBottom - chartTop) * i / 4f;

                canvas.drawText(
                        String.format(Locale.US,
                                wholeNumberYAxis ? "%.0f" : "%.1f", value),
                        5f, y + 3f, paint);
            }

            if (cachedFillPath != null && cachedFillShader != null) {
                paint.setStyle(Paint.Style.FILL);
                paint.setShader(cachedFillShader);
                canvas.drawPath(cachedFillPath, paint);
                paint.setShader(null);
            }

            paint.setStrokeWidth(minimal ? 2f : 3f);
            paint.setStyle(Paint.Style.STROKE);
            for (int s = 0; s < cachedLinePaths.length; s++) {
                Path path = cachedLinePaths[s];
                if (path == null) continue;
                paint.setColor(series.size() == 1 ? accent : colorsForCore(s));
                canvas.drawPath(path, paint);
            }

            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(9f * textScale * getResources().getDisplayMetrics().scaledDensity);
            paint.setColor((minimal ? AppUiStyle.minimalMuted(getContext()) : material ? AppUiStyle.MUTED : Color.rgb(145, 160, 180)));

            float labelY = chartBottom + 29f;
            float startWidth = paint.measureText(startTimeStr);
            float endWidth = paint.measureText(endTimeStr);
            float endLeft = chartRight - endWidth;

            canvas.drawText(startTimeStr, chartLeft, labelY, paint);
            canvas.drawText(endTimeStr, endLeft, labelY, paint);

            if (timeRange >= 4.0) {
                float minGap = dp(6);
                float lastRight = chartLeft + startWidth;
                float span = chartRight - chartLeft;
                for (int i = 1; i <= 3; i++) {
                    double frac = i / 4.0;
                    String label = formatTime(startTime + timeRange * frac);
                    float wLabel = paint.measureText(label);
                    float x = chartLeft + span * (float) frac - (wLabel / 2f);
                    if (x >= lastRight + minGap && x + wLabel + minGap <= endLeft) {
                        canvas.drawText(label, x, labelY, paint);
                        lastRight = x + wLabel;
                    }
                }
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);

            if (!hasData) return;

            int w = getWidth();
            int h = getHeight();
            if (w <= 0 || h <= 0) return;

            if (liveScaling && cachedBitmap != null && !cachedBitmap.isRecycled()) {
                liveDestRect.set(0, 0, w, h);
                canvas.drawBitmap(cachedBitmap, null, liveDestRect, null);
                return;
            }

            ensureGeometry(w, h);

            if (cachedBitmap != null && !cachedBitmap.isRecycled()) {
                canvas.drawBitmap(cachedBitmap, 0f, 0f, null);
            } else {
                drawStaticChart(canvas);
            }

            // Mark the exact start and end of each elevated thermal period.
            if (thermalOn() && timeRange > 0 && !thermalPeriods.isEmpty()) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1));
                paint.setStrokeCap(Paint.Cap.BUTT);
                paint.setPathEffect(boundaryDash);
                for (ThermalPeriod period : thermalPeriods) {
                    if (period.end < startTime || period.start > endTime) continue;
                    int boundaryColor = period.severity >= 2
                            ? Color.rgb(245, 91, 91) : Color.rgb(255, 174, 66);
                    paint.setColor(Color.argb(175,
                            Color.red(boundaryColor),
                            Color.green(boundaryColor),
                            Color.blue(boundaryColor)));

                    float startX = chartLeft + (chartRight - chartLeft)
                            * (float) ((period.start - startTime) / timeRange);
                    float endX = chartLeft + (chartRight - chartLeft)
                            * (float) ((period.end - startTime) / timeRange);
                    float boundaryTop = chartTop - dp(10);
                    if (startX >= chartLeft) canvas.drawLine(startX, boundaryTop, startX, chartBottom, paint);
                    if (endX <= chartRight) canvas.drawLine(endX, boundaryTop, endX, chartBottom, paint);
                }
                paint.setPathEffect(null);
            }

            // Compact thermal timeline; event details are shown only on tap.
            if (thermalOn() && timeRange > 0) {
                float trackY = chartTop - dp(10);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(3));
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setColor((minimal ? AppUiStyle.minimalLine(getContext()) : material ? AppUiStyle.OUTLINE : Color.rgb(52, 65, 81)));
                canvas.drawLine(chartLeft, trackY, chartRight, trackY, paint);
                for (ThermalPeriod period : thermalPeriods) {
                    if (period.end < startTime || period.start > endTime) continue;
                    float left = chartLeft + (chartRight - chartLeft)
                            * (float) ((period.start - startTime) / timeRange);
                    float right = chartLeft + (chartRight - chartLeft)
                            * (float) ((period.end - startTime) / timeRange);
                    left = Math.max(chartLeft, left);
                    float segmentEnd = Math.min(chartRight, Math.max(left + dp(2), right));
                    int segmentColor = period.severity >= 2
                            ? Color.rgb(245, 91, 91) : Color.rgb(255, 174, 66);

                    paint.setStrokeWidth(dp(7));
                    paint.setColor(Color.argb(65,
                            Color.red(segmentColor),
                            Color.green(segmentColor),
                            Color.blue(segmentColor)));
                    canvas.drawLine(left, trackY, segmentEnd, trackY, paint);

                    paint.setStrokeWidth(dp(3));
                    paint.setColor(segmentColor);
                    canvas.drawLine(left, trackY, segmentEnd, trackY, paint);
                }
                paint.setStrokeCap(Paint.Cap.BUTT);

                if (selectedThermalPeriod >= 0 && selectedThermalPeriod < thermalPeriods.size()) {
                    ThermalPeriod selected = thermalPeriods.get(selectedThermalPeriod);
                    String label = (selected.severity >= 2
                            ? "MODERATE+ THERMAL STATUS" : "LIGHT THERMAL STATUS")
                            + " (" + formatTime(selected.start)
                            + " - " + formatTime(selected.end) + ")";
                    paint.setTextSize(9f * textScale * getResources().getDisplayMetrics().scaledDensity);
                    paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                    float textWidth = paint.measureText(label);
                    float boxWidth = Math.min(w - dp(12), textWidth + dp(14));
                    float boxLeft = Math.max(dp(6), Math.min(chartRight - boxWidth, chartLeft));
                    tooltipRect.set(boxLeft, dp(2), boxLeft + boxWidth, chartTop - dp(3));
                    paint.setColor((material ? AppUiStyle.CONTAINER : Color.rgb(39, 48, 61)));
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawRoundRect(tooltipRect, dp(5), dp(5), paint);
                    paint.setColor(selected.severity >= 2
                            ? Color.rgb(255, 125, 125) : Color.rgb(255, 194, 105));
                    canvas.drawText(label, boxLeft + dp(7), chartTop - dp(9), paint);
                    paint.setTypeface(android.graphics.Typeface.DEFAULT);
                }
            }

            if (scrubIndex >= 0 && scrubIndex < times.size()) {
                drawScrubOverlay(canvas, w);
            }
        }

        private void drawScrubOverlay(Canvas canvas, int w) {
            double scrubTime = times.get(scrubIndex);
            if (!Double.isFinite(scrubTime)) return;

            float plotWidth = Math.max(1f, chartRight - chartLeft);
            float plotHeight = Math.max(1f, chartBottom - chartTop);
            double timePos = timeRange > 0
                    ? (scrubTime - startTime) / timeRange
                    : (double) (scrubIndex - gestures.window.first) / Math.max(1, gestures.window.count - 1);
            float scrubX = chartLeft + plotWidth * (float) Math.max(0.0, Math.min(1.0, timePos));

            // Vertical crosshair line.
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(1));
            paint.setColor(Color.argb(170, 220, 232, 245));
            canvas.drawLine(scrubX, chartTop, scrubX, chartBottom, paint);

            // Highlight dot on each series at scrubX.
            float dotR = dp(3.5f);
            for (int s = 0; s < series.size(); s++) {
                List<Double> values = series.get(s);
                if (scrubIndex >= values.size()) continue;
                double v = values.get(scrubIndex);
                if (!validChartValue(v)) continue;

                float y = chartBottom - (float) ((v - minVal) / valRange) * plotHeight;
                int dotColor = series.size() == 1 ? accent : colorsForCore(s);

                paint.setStyle(Paint.Style.FILL);
                paint.setColor(dotColor);
                canvas.drawCircle(scrubX, y, dotR, paint);

                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1.2f));
                paint.setColor((minimal ? AppUiStyle.minimalBg(getContext()) : material ? AppUiStyle.SURFACE : Color.rgb(13, 18, 26)));
                canvas.drawCircle(scrubX, y, dotR, paint);
            }

            float scaledDensity = getResources().getDisplayMetrics().scaledDensity;
            String timeLabel = formatTime(scrubTime);

            if (series.size() == 1) {
                List<Double> values = series.get(0);
                double v = scrubIndex < values.size() ? values.get(scrubIndex) : Double.NaN;
                String valStr = (validChartValue(v))
                        ? String.format(Locale.US, wholeNumberYAxis ? "%.0f" : "%.1f", v)
                        + (unit.isEmpty() ? "" : " " + unit)
                        : "--";
                String text = timeLabel + "  \u00B7  " + valStr;

                paint.setStyle(Paint.Style.FILL);
                paint.setTextSize(9.5f * textScale * scaledDensity);
                paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                Paint.FontMetrics fm = scrubFontMetrics;
                paint.getFontMetrics(fm);
                float textH = fm.descent - fm.ascent;
                float padX = dp(8);
                float padY = dp(4);
                float boxW = paint.measureText(text) + padX * 2f;
                float boxH = textH + padY * 2f;

                float boxLeft = Math.max(chartLeft, Math.min(chartRight - boxW, scrubX - boxW / 2f));
                float boxTop = chartTop + dp(4);
                scrubRect.set(boxLeft, boxTop, boxLeft + boxW, boxTop + boxH);

                paint.setColor(minimal ? AppUiStyle.minimalSurfaceColor(getContext()) : Color.argb(235, 22, 31, 44));
                canvas.drawRoundRect(scrubRect, dp(6), dp(6), paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1));
                paint.setColor(accent);
                canvas.drawRoundRect(scrubRect, dp(6), dp(6), paint);

                paint.setStyle(Paint.Style.FILL);
                paint.setColor(AppUiStyle.foreground(getContext()));
                canvas.drawText(text, boxLeft + padX, boxTop + padY - fm.ascent, paint);
                paint.setTypeface(android.graphics.Typeface.DEFAULT);
            } else {
                // Multi-series (CPU cores): compact 2-column readout beside the crosshair.
                paint.setStyle(Paint.Style.FILL);
                paint.setTextSize(8.5f * textScale * scaledDensity);
                Paint.FontMetrics fm = scrubFontMetrics;
                paint.getFontMetrics(fm);
                float lineH = (fm.descent - fm.ascent) + dp(2);

                int count = series.size();
                int cols = count > 1 ? 2 : 1;
                int rows = (count + cols - 1) / cols;
                String header = unit.isEmpty() ? timeLabel : timeLabel + "  \u00B7  " + unit;

                if (scrubCells.length < count) scrubCells = new String[count];
                String[] cells = scrubCells;
                float colW = 0f;
                for (int s = 0; s < count; s++) {
                    List<Double> values = series.get(s);
                    double v = scrubIndex < values.size() ? values.get(scrubIndex) : Double.NaN;
                    String valStr = (validChartValue(v))
                            ? String.format(Locale.US, wholeNumberYAxis ? "%.0f%%" : "%.0f", v)
                            : "--";
                    cells[s] = "C" + s + " " + valStr;
                    colW = Math.max(colW, paint.measureText(cells[s]));
                }

                float padX = dp(7);
                float padY = dp(5);
                float colGap = dp(8);
                paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                float headerW = paint.measureText(header);
                float contentW = Math.max(headerW, colW * cols + colGap * (cols - 1));
                float boxW = contentW + padX * 2f;
                float boxH = lineH * (rows + 1) + padY * 2f;

                float gap = dp(8);
                float boxLeft = (scrubX + gap + boxW <= chartRight)
                        ? scrubX + gap
                        : Math.max(chartLeft + dp(2), scrubX - gap - boxW);
                float boxTop = chartTop + dp(4);
                scrubRect.set(boxLeft, boxTop, boxLeft + boxW, boxTop + boxH);

                paint.setColor(minimal ? AppUiStyle.minimalSurfaceColor(getContext()) : Color.argb(235, 22, 31, 44));
                canvas.drawRoundRect(scrubRect, dp(6), dp(6), paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1));
                paint.setColor((material ? AppUiStyle.MUTED : Color.rgb(75, 92, 114)));
                canvas.drawRoundRect(scrubRect, dp(6), dp(6), paint);

                paint.setStyle(Paint.Style.FILL);
                paint.setColor(AppUiStyle.foreground(getContext()));
                float yBase = boxTop + padY - fm.ascent;
                canvas.drawText(header, boxLeft + padX, yBase, paint);

                paint.setTypeface(android.graphics.Typeface.DEFAULT);
                for (int s = 0; s < count; s++) {
                    int r = s / cols;
                    int c = s % cols;
                    float tx = boxLeft + padX + c * (colW + colGap);
                    float ty = yBase + lineH * (r + 1);
                    paint.setColor(colorsForCore(s));
                    canvas.drawText(cells[s], tx, ty, paint);
                }
            }
        }
    }

    /** Compact pill switch (28x16dp) for use in section headings. */
    private static class MiniSwitch extends View {
        interface OnChange { void onChange(boolean checked); }

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int accent;
        private final boolean material, minimal;
        private boolean checked;
        private OnChange listener;

        MiniSwitch(Context context, int accent) {
            super(context);
            this.material = AppUiStyle.MATERIAL.equals(AppUiStyle.selected(context));
            this.minimal = AppUiStyle.MINIMAL.equals(AppUiStyle.selected(context));
            this.accent = accent;
        }

        void setChecked(boolean checked) {
            this.checked = checked;
            invalidate();
        }

        void setOnCheckedChangeListener(OnChange listener) {
            this.listener = listener;
        }

        void toggle() {
            checked = !checked;
            invalidate();
            if (listener != null) listener.onChange(checked);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth();
            float h = getHeight();
            float stroke = getResources().getDisplayMetrics().density;
            float r = h / 2f;

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(checked
                    ? Color.argb(70, Color.red(accent), Color.green(accent), Color.blue(accent))
                    : (minimal ? AppUiStyle.minimalLine(getContext()) : material ? AppUiStyle.OUTLINE : Color.rgb(52, 65, 81)));
            canvas.drawRoundRect(0, 0, w, h, r, r, paint);

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setColor(checked ? accent : (material ? AppUiStyle.MUTED : Color.rgb(90, 104, 122)));
            canvas.drawRoundRect(stroke / 2, stroke / 2, w - stroke / 2, h - stroke / 2,
                    r, r, paint);

            float thumbR = r - 3.5f * stroke;
            float cx = checked ? w - r : r;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(checked ? accent : (minimal ? AppUiStyle.minimalMuted(getContext()) : material ? AppUiStyle.MUTED : Color.rgb(145, 160, 180)));
            canvas.drawCircle(cx, h / 2f, thumbR, paint);
        }
    }
}
