package com.onyx.perfmonitor;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Builds the all-averages Stats comparison view for SessionCompareActivity.
 * Compares Session B against Session A (delta = B vs A).
 */
final class SessionCompareStatsBuilder {

    private static final int GREEN = Color.rgb(101, 214, 165);
    private static final int RED = Color.rgb(240, 104, 122);
    private static final int NEUTRAL = Color.rgb(180, 194, 210);
    private static final int MUTED = Color.rgb(145, 158, 175);
    private static final int DIVIDER = Color.rgb(35, 44, 56);

    private static final int HIGHER_BETTER = 1;
    private static final int LOWER_BETTER = -1;
    private static final int POLARITY_NEUTRAL = 0;

    private final Context context;
    private final SessionData a;
    private final SessionData b;
    private final int colorA;
    private final int colorB;

    SessionCompareStatsBuilder(Context context, SessionData a, SessionData b,
                               int colorA, int colorB) {
        this.context = context;
        this.a = a;
        this.b = b;
        this.colorA = colorA;
        this.colorB = colorB;
    }

    View build() {
        LinearLayout page = new LinearLayout(context);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(14), dp(12), dp(14), dp(24));

        // 1. Session A / B legend card
        page.addView(buildLegendCard(), cardMargin());

        // 2. Frame Pacing card
        LinearLayout pacingCard = createSectionCard("FRAME PACING");
        boolean hasPacing = false;
        hasPacing |= addPercentRow(pacingCard, "Avg FPS",
                avgPositive(a.fps), avgPositive(b.fps), "%.1f", "", HIGHER_BETTER);
        hasPacing |= addPercentRow(pacingCard, "1% Low FPS",
                onePercentLowFps(a), onePercentLowFps(b), "%.1f", "", HIGHER_BETTER);
        hasPacing |= addPercentRow(pacingCard, "Avg Frame Time",
                avgPositive(a.averageFrameTime), avgPositive(b.averageFrameTime), "%.1f", " ms", LOWER_BETTER);
        hasPacing |= addPercentRow(pacingCard, "Frame Time Var.",
                avgNonNegative(a.frameTimeStdDev), avgNonNegative(b.frameTimeStdDev), "%.2f", " ms", LOWER_BETTER);
        hasPacing |= addPercentRow(pacingCard, "Total Hitches",
                sumNonNegative(a.stutterCount), sumNonNegative(b.stutterCount), "%.0f", "", LOWER_BETTER);
        if (hasPacing) page.addView(pacingCard, cardMargin());

        // 3. CPU & GPU card
        LinearLayout computeCard = createSectionCard("CPU & GPU");
        boolean hasCompute = false;
        hasCompute |= addPercentRow(computeCard, "Avg CPU Load",
                avgCoreSeries(a.cpu), avgCoreSeries(b.cpu), "%.1f", "%", POLARITY_NEUTRAL);
        hasCompute |= addPercentRow(computeCard, "Avg GPU Load",
                avgNonNegative(a.gpuLoad), avgNonNegative(b.gpuLoad), "%.1f", "%", POLARITY_NEUTRAL);
        hasCompute |= addFreqRow(computeCard, "Avg CPU Freq",
                avgPositiveCoreSeries(a.cpuFreq), avgPositiveCoreSeries(b.cpuFreq));
        hasCompute |= addFreqRow(computeCard, "Avg GPU Freq",
                avgPositive(a.gpuFreq), avgPositive(b.gpuFreq));
        hasCompute |= addPercentRow(computeCard, "Avg RAM Usage",
                avgNonNegative(a.ramUsage), avgNonNegative(b.ramUsage), "%.1f", "%", POLARITY_NEUTRAL);
        if (hasCompute) page.addView(computeCard, cardMargin());

        // 4. Thermal & Battery card
        LinearLayout thermalCard = createSectionCard("THERMAL & BATTERY");
        boolean hasThermal = false;
        hasThermal |= addPercentRow(thermalCard, "Avg CPU Temp",
                avgPositive(a.cpuTemperature), avgPositive(b.cpuTemperature), "%.1f", "\u00B0C", LOWER_BETTER);
        hasThermal |= addPercentRow(thermalCard, "Avg GPU Temp",
                avgPositive(a.gpuTemperature), avgPositive(b.gpuTemperature), "%.1f", "\u00B0C", LOWER_BETTER);
        hasThermal |= addPercentRow(thermalCard, "Avg Battery Temp",
                avgPositive(a.temperature), avgPositive(b.temperature), "%.1f", "\u00B0C", LOWER_BETTER);
        hasThermal |= addPercentRow(thermalCard, "Avg Power Draw",
                avgAbsPower(a.power), avgAbsPower(b.power), "%.2f", " W", LOWER_BETTER);
        hasThermal |= addPercentRow(thermalCard, "Battery Drop",
                batteryDrop(a.battery), batteryDrop(b.battery), "%.0f", "%", LOWER_BETTER);
        if (hasThermal) page.addView(thermalCard, cardMargin());

        if (!hasPacing && !hasCompute && !hasThermal) {
            TextView empty = makeText("No comparable metrics recorded in these sessions.", 13, false, MUTED);
            empty.setPadding(dp(8), dp(24), dp(8), dp(24));
            empty.setGravity(Gravity.CENTER);
            page.addView(empty);
        }

        return page;
    }

    // ---- UI builders ----

    private LinearLayout buildLegendCard() {
        LinearLayout card = createCardShell();
        card.addView(buildLegendRow("A", colorA, a));
        View sep = new View(context);
        sep.setBackgroundColor(DIVIDER);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1)));
        sp.setMargins(0, dp(8), 0, dp(8));
        card.addView(sep, sp);
        card.addView(buildLegendRow("B", colorB, b));
        return card;
    }

    private LinearLayout buildLegendRow(String tag, int color, SessionData d) {
        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView badge = makeText(tag, 10, true, isLight(color) ? Color.rgb(13, 18, 26) : Color.WHITE);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(dp(7), dp(2), dp(7), dp(2));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(6));
        badge.setBackground(bg);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.rightMargin = dp(8);
        row.addView(badge, bp);

        String info = d.deviceLabel() + "  \u00B7  " + formatDuration(d.times) + "  \u00B7  " + d.dateLabel();
        TextView label = makeText(info, 11, false, Color.rgb(220, 228, 238));
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(label, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return row;
    }

    private LinearLayout createSectionCard(String title) {
        LinearLayout card = createCardShell();

        TextView heading = makeText(title, 11, true, colorA);
        heading.setLetterSpacing(0.06f);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        hp.bottomMargin = dp(10);
        card.addView(heading, hp);

        // Column header row: Metric | A | B | Delta
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(0, 0, 0, dp(6));

        header.addView(colText("Metric", 10, true, MUTED, Gravity.START), colParams(1.45f));
        header.addView(colText("A", 10, true, colorA, Gravity.END), colParams(0.85f));
        header.addView(colText("B", 10, true, colorB, Gravity.END), colParams(0.85f));
        header.addView(colText("\u0394 (B vs A)", 10, true, MUTED, Gravity.END), colParams(0.95f));
        card.addView(header);

        return card;
    }

    private LinearLayout createCardShell() {
        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(22, 32, 48), Color.rgb(15, 22, 34)});
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), Color.rgb(43, 52, 65));
        card.setBackground(bg);
        return card;
    }

    private boolean addPercentRow(LinearLayout card, String label,
                                  double valA, double valB,
                                  String fmt, String unit, int polarity) {
        boolean hasA = Double.isFinite(valA) && valA >= 0;
        boolean hasB = Double.isFinite(valB) && valB >= 0;
        if (!hasA && !hasB) return false;

        String textA = hasA ? String.format(Locale.US, fmt, valA) + unit : "\u2014";
        String textB = hasB ? String.format(Locale.US, fmt, valB) + unit : "\u2014";
        DeltaResult delta = computeDelta(hasA, valA, hasB, valB, fmt, unit, polarity);
        appendRow(card, label, textA, textB, delta.text, delta.color);
        return true;
    }

    private boolean addFreqRow(LinearLayout card, String label, double mhzA, double mhzB) {
        boolean hasA = Double.isFinite(mhzA) && mhzA > 0;
        boolean hasB = Double.isFinite(mhzB) && mhzB > 0;
        if (!hasA && !hasB) return false;

        String textA = hasA ? formatFreq(mhzA) : "\u2014";
        String textB = hasB ? formatFreq(mhzB) : "\u2014";
        DeltaResult delta = computeDelta(hasA, mhzA, hasB, mhzB, "%.0f", " MHz", POLARITY_NEUTRAL);
        appendRow(card, label, textA, textB, delta.text, delta.color);
        return true;
    }

    private void appendRow(LinearLayout card, String label, String textA, String textB,
                           String deltaText, int deltaColor) {
        View divider = new View(context);
        divider.setBackgroundColor(DIVIDER);
        card.addView(divider, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, dp(1))));

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, dp(8));

        row.addView(colText(label, 12, false, Color.rgb(225, 232, 240), Gravity.START), colParams(1.45f));
        row.addView(colText(textA, 12, false, Color.WHITE, Gravity.END), colParams(0.85f));
        row.addView(colText(textB, 12, false, Color.WHITE, Gravity.END), colParams(0.85f));
        row.addView(colText(deltaText, 12, true, deltaColor, Gravity.END), colParams(0.95f));
        card.addView(row);
    }

    // ---- Delta calculation ----

    private static final class DeltaResult {
        final String text;
        final int color;

        DeltaResult(String text, int color) {
            this.text = text;
            this.color = color;
        }
    }

    private static DeltaResult computeDelta(boolean hasA, double a, boolean hasB, double b,
                                            String fmt, String unit, int polarity) {
        if (!hasA || !hasB) return new DeltaResult("\u2014", MUTED);

        double diff = b - a;
        if (Math.abs(diff) < 1e-6) return new DeltaResult("0.0%", NEUTRAL);

        String text;
        if (Math.abs(a) < 1e-6) {
            // Avoid divide-by-zero when baseline A is 0 (e.g., 0 hitches vs 4 hitches).
            text = (diff > 0 ? "+" : "") + String.format(Locale.US, fmt, diff) + unit;
        } else {
            double pct = (diff / Math.abs(a)) * 100.0;
            text = String.format(Locale.US, "%+.1f%%", pct);
        }

        int color;
        if (polarity == POLARITY_NEUTRAL) {
            color = NEUTRAL;
        } else {
            boolean improved = (polarity == HIGHER_BETTER) ? (diff > 0) : (diff < 0);
            color = improved ? GREEN : RED;
        }
        return new DeltaResult(text, color);
    }

    // ---- Metric aggregations ----

    private static double avgPositive(List<Double> values) {
        if (values == null) return -1;
        double sum = 0;
        int count = 0;
        for (double v : values) {
            if (Double.isFinite(v) && v > 0) {
                sum += v;
                count++;
            }
        }
        return count > 0 ? sum / count : -1;
    }

    private static double avgNonNegative(List<Double> values) {
        if (values == null) return -1;
        double sum = 0;
        int count = 0;
        for (double v : values) {
            if (Double.isFinite(v) && v >= 0) {
                sum += v;
                count++;
            }
        }
        return count > 0 ? sum / count : -1;
    }

    private static double sumNonNegative(List<Double> values) {
        if (values == null) return -1;
        double sum = 0;
        int count = 0;
        for (double v : values) {
            if (Double.isFinite(v) && v >= 0) {
                sum += v;
                count++;
            }
        }
        return count > 0 ? sum : -1;
    }

    private static double avgAbsPower(List<Double> values) {
        if (values == null) return -1;
        double sum = 0;
        int count = 0;
        for (double v : values) {
            // SessionData uses -1 as unavailable sentinel.
            if (Double.isFinite(v) && v != -1) {
                sum += Math.abs(v);
                count++;
            }
        }
        return count > 0 ? sum / count : -1;
    }

    private static double avgCoreSeries(List<List<Double>> cores) {
        if (cores == null) return -1;
        double sum = 0;
        int count = 0;
        for (List<Double> core : cores) {
            for (double v : core) {
                if (Double.isFinite(v) && v >= 0) {
                    sum += v;
                    count++;
                }
            }
        }
        return count > 0 ? sum / count : -1;
    }

    private static double avgPositiveCoreSeries(List<List<Double>> cores) {
        if (cores == null) return -1;
        double sum = 0;
        int count = 0;
        for (List<Double> core : cores) {
            for (double v : core) {
                if (Double.isFinite(v) && v > 0) {
                    sum += v;
                    count++;
                }
            }
        }
        return count > 0 ? sum / count : -1;
    }

    /** 1% Low FPS from raw frame intervals when available, else lowest 1% of FPS samples. */
    private static double onePercentLowFps(SessionData d) {
        if (d.frameIntervalsMs != null && d.frameIntervalsMs.size() >= 10) {
            List<Double> sorted = new ArrayList<>(d.frameIntervalsMs.size());
            for (double ms : d.frameIntervalsMs) {
                if (Double.isFinite(ms) && ms > 0) sorted.add(ms);
            }
            if (sorted.size() >= 10) {
                Collections.sort(sorted, Collections.reverseOrder());
                int n = Math.max(1, (int) Math.ceil(sorted.size() * 0.01));
                double sumMs = 0;
                for (int i = 0; i < n; i++) sumMs += sorted.get(i);
                double avgSlowMs = sumMs / n;
                return avgSlowMs > 0 ? 1000.0 / avgSlowMs : -1;
            }
        }
        List<Double> validFps = new ArrayList<>();
        for (double v : d.fps) {
            if (Double.isFinite(v) && v > 0) validFps.add(v);
        }
        if (validFps.isEmpty()) return -1;
        Collections.sort(validFps);
        int n = Math.max(1, (int) Math.ceil(validFps.size() * 0.01));
        double sum = 0;
        for (int i = 0; i < n; i++) sum += validFps.get(i);
        return sum / n;
    }

    /** Total battery percentage drop (positive = drained). Returns -1 if unavailable. */
    private static double batteryDrop(List<Double> battery) {
        if (battery == null) return -1;
        double first = -1, last = -1;
        for (double v : battery) {
            if (Double.isFinite(v) && v >= 0 && v <= 100) {
                if (first < 0) first = v;
                last = v;
            }
        }
        if (first < 0 || last < 0) return -1;
        return Math.max(0, first - last);
    }

    private static String formatFreq(double mhz) {
        return mhz >= 1000.0
                ? String.format(Locale.US, "%.2f GHz", mhz / 1000.0)
                : String.format(Locale.US, "%.0f MHz", mhz);
    }

    private static String formatDuration(List<Double> times) {
        if (times == null || times.isEmpty()) return "0 s";
        double sec = times.get(times.size() - 1);
        if (sec < 60) return String.format(Locale.US, "%.0f s", sec);
        int mins = (int) (sec / 60);
        int rem = (int) Math.round(sec % 60);
        return String.format(Locale.US, "%dm %02ds", mins, rem);
    }

    // ---- Layout helpers ----

    private TextView makeText(String text, int sizeSp, boolean bold, int color) {
        TextView tv = new TextView(context);
        tv.setText(text);
        tv.setTextSize(sizeSp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return tv;
    }

    private TextView colText(String text, int sizeSp, boolean bold, int color, int gravity) {
        TextView tv = makeText(text, sizeSp, bold, color);
        tv.setGravity(gravity | Gravity.CENTER_VERTICAL);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        return tv;
    }

    private LinearLayout.LayoutParams colParams(float weight) {
        return new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight);
    }

    private LinearLayout.LayoutParams cardMargin() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = dp(12);
        return p;
    }

    private static boolean isLight(int color) {
        double lum = (0.299 * Color.red(color)
                + 0.587 * Color.green(color)
                + 0.114 * Color.blue(color)) / 255.0;
        return lum > 0.6;
    }

    private int dp(float value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }
}