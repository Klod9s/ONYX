package com.onyx.perfmonitor;

import android.app.Activity;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Stacked session compare: A on top, B on bottom (side by side in landscape).
 * While LINK SCROLL is on, scrolling either pane scrolls both.
 */
public class SessionCompareActivity extends Activity {

    private final ExecutorService loadExecutor =
            Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "onyx-session-compare");
                thread.setDaemon(true);
                return thread;
            });

    private boolean linked = true;
    private boolean syncing = false;
    private boolean statsMode = false;
    private ScrollView activeLeader = null;

    private boolean material, minimal;

    private int pageBackground() {
        return minimal ? AppUiStyle.minimalBg(this) : material ? AppUiStyle.BACKGROUND : Color.rgb(13, 18, 26);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String style = AppUiStyle.selected(this);
        material = AppUiStyle.MATERIAL.equals(style);
        minimal = AppUiStyle.MINIMAL.equals(style);
        AppUiStyle.applySystemBars(this);

        String firstName = getIntent().getStringExtra("a");
        String secondName = getIntent().getStringExtra("b");
        if (!isValidSessionName(firstName) || !isValidSessionName(secondName)) {
            showError("Invalid session file.");
            return;
        }

        showLoading();
        loadExecutor.execute(() -> {
            SessionData a = loadSession(firstName);
            SessionData b = loadSession(secondName);
            AnalysisContentBuilder.PrecomputedSummary summaryA = a != null
                    ? AnalysisContentBuilder.PrecomputedSummary.compute(a, this) : null;
            AnalysisContentBuilder.PrecomputedSummary summaryB = b != null
                    ? AnalysisContentBuilder.PrecomputedSummary.compute(b, this) : null;
            SessionCompareSummary statsA = a != null ? SessionCompareSummary.compute(a, summaryA) : null;
            SessionCompareSummary statsB = b != null ? SessionCompareSummary.compute(b, summaryB) : null;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (a == null || b == null) {
                    showError("Could not load one of the sessions. A file may be "
                            + "damaged or too large for this device.");
                } else {
                    showComparison(a, summaryA, b, summaryB, statsA, statsB);
                }
            });
        });
    }

    private View createModeIcon(int drawableRes, String description) {
        if (minimal) {
            TextView label = new TextView(this);
            label.setText(description);
            label.setTextSize(10);
            label.setGravity(Gravity.CENTER);
            label.setFocusable(true);
            label.setContentDescription(description);
            return label;
        }
        ImageView icon = new ImageView(this);
        icon.setImageResource(drawableRes);
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int padding = ChartZoomControl.headerDp(this, 5);
        icon.setPadding(padding, padding, padding, padding);
        icon.setContentDescription(description);
        icon.setFocusable(true);
        return icon;
    }

    private static GradientDrawable createModeSelection(int accent, float leftRadius,
                                                        float rightRadius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(accent);
        bg.setCornerRadii(new float[]{
                leftRadius, leftRadius, rightRadius, rightRadius,
                rightRadius, rightRadius, leftRadius, leftRadius});
        return bg;
    }

    private boolean isValidSessionName(String filename) {
        return SessionFileManager.isSafeSessionFilename(filename);
    }

    private void showLoading() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(pageBackground());

        android.widget.ProgressBar progress = new android.widget.ProgressBar(this);
        root.addView(progress, new LinearLayout.LayoutParams(dp(36), dp(36)));

        TextView label = new TextView(this);
        label.setText("Loading sessions…");
        label.setTextSize(13);
        label.setTextColor(minimal ? AppUiStyle.minimalMuted(this) : material ? AppUiStyle.MUTED : Color.rgb(180, 194, 210));
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(14);
        root.addView(label, params);
        setContentView(root);
        WindowLayout.inset(root);
    }

    private void showComparison(SessionData a,
                                AnalysisContentBuilder.PrecomputedSummary summaryA,
                                SessionData b,
                                AnalysisContentBuilder.PrecomputedSummary summaryB,
                                 SessionCompareSummary statsA, SessionCompareSummary statsB) {
        final int accent = getAppAccentColor();
        final int colorB = compareBColor();

        LinkedScrollView scrollA = new LinkedScrollView(this);
        LinkedScrollView scrollB = new LinkedScrollView(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(pageBackground());

        // ---- header: back arrow, title, link, zoom, mode pill ----
        float hs = ChartZoomControl.headerScale(this);
        int actionHeight = ChartZoomControl.headerDp(this, 30);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(
                ChartZoomControl.headerDp(this, 4),
                ChartZoomControl.headerDp(this, 6),
                ChartZoomControl.headerDp(this, 10),
                ChartZoomControl.headerDp(this, 6));
        header.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(21, 29, 41), Color.rgb(14, 20, 29)}));
        if (minimal) header.setBackgroundColor(AppUiStyle.minimalBg(this));
        else if (material) header.setBackgroundColor(AppUiStyle.SURFACE);
        header.setElevation(material || minimal ? 0 : dp(6));

        TextView back = new TextView(this);
        back.setText(minimal ? "Back" : material ? "‹" : "✕");
        back.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, (minimal ? 11f : 18f) * hs);
        back.setTextColor(AppUiStyle.foreground(this));
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("Back");
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(
                ChartZoomControl.headerDp(this, 40),
                ChartZoomControl.headerDp(this, 38)));

        TextView title = new TextView(this);
        title.setText(minimal ? "Compare" : material ? "Session compare" : "SESSION COMPARE");
        ChartZoomControl.styleHeaderTitle(title, this);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.rightMargin = ChartZoomControl.headerDp(this, 8);
        if (minimal) header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        else header.addView(title, titleParams);

        View zoomBtn = ChartZoomControl.createButton(
                this, accent, (percent, settled) -> {
                    AnalysisContentBuilder.applyContentScale(scrollA, percent, settled);
                    AnalysisContentBuilder.applyContentScale(scrollB, percent, settled);
                });
        LinearLayout.LayoutParams zoomParams = new LinearLayout.LayoutParams(
                minimal ? ChartZoomControl.headerDp(this, 44) : actionHeight, actionHeight);
        zoomParams.rightMargin = ChartZoomControl.headerDp(this, 6);

        // link pill: dot + label, same style as the status pill on Monitor
        LinearLayout linkPill = new LinearLayout(this);
        linkPill.setGravity(Gravity.CENTER_VERTICAL);
        int pillPadX = ChartZoomControl.headerDp(this, 10);
        linkPill.setPadding(pillPadX, 0, pillPadX, 0);

        android.graphics.drawable.GradientDrawable pillBg =
                new android.graphics.drawable.GradientDrawable();
        pillBg.setColor(material ? AppUiStyle.CONTAINER : Color.rgb(25, 33, 45));
        pillBg.setCornerRadius(dp(50));
        linkPill.setBackground(pillBg);

        View dot = new View(this);
        android.graphics.drawable.GradientDrawable dotBg =
                new android.graphics.drawable.GradientDrawable();
        dotBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dot.setBackground(dotBg);
        int dotSize = ChartZoomControl.headerDp(this, 6);
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dotSize, dotSize);
        dotParams.rightMargin = ChartZoomControl.headerDp(this, 6);
        if (!minimal) linkPill.addView(dot, dotParams);

        TextView linkLabel = new TextView(this);
        linkLabel.setText(minimal ? "Link" : material ? "Link scroll" : "LINK SCROLL");
        linkLabel.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 9.5f * hs);
        linkLabel.setTypeface(null, android.graphics.Typeface.BOLD);
        linkLabel.setLetterSpacing(material ? 0f : 0.05f);
        linkLabel.setSingleLine(true);
        linkPill.addView(linkLabel);

        Runnable refreshLink = () -> {
            if (minimal) {
                pillBg.setColor(AppUiStyle.minimalSurfaceColor(this));
                pillBg.setStroke(dp(1), linked ? accent : AppUiStyle.minimalLine(this));
                linkLabel.setText(linked ? "Linked" : "Link");
            } else if (material) {
                pillBg.setColor(linked ? AppUiStyle.accentContainer(accent) : AppUiStyle.CONTAINER);
            } else {
                pillBg.setStroke(dp(1), linked ? accent : Color.rgb(43, 52, 65));
            }
            dotBg.setColor(linked ? accent : Color.rgb(90, 102, 118));
            linkLabel.setTextColor(linked ? AppUiStyle.foreground(this) : (minimal ? AppUiStyle.minimalMuted(this) : material ? AppUiStyle.MUTED : Color.rgb(145, 160, 180)));
        };
        refreshLink.run();

        linkPill.setOnClickListener(v -> {
            linked = !linked;
            refreshLink.run();
            if (linked) {                       // snap B to A when linking again
                activeLeader = scrollA;
                scrollA.blockFling = false;
                scrollB.blockFling = true;
                scrollA.fling(0);
                scrollB.fling(0);
                syncing = true;
                scrollB.scrollTo(0, scrollA.getScrollY());
                syncing = false;
            } else {
                scrollA.blockFling = false;
                scrollB.blockFling = false;
            }
        });
        LinearLayout.LayoutParams linkParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, actionHeight);
        linkParams.rightMargin = ChartZoomControl.headerDp(this, 6);
        header.addView(linkPill, linkParams);
        View navigation = ChartZoomControl.addNavigation(header, accent, actionHeight);
        header.addView(zoomBtn, zoomParams);

        // Keep the mode switch anchored at the right, even when chart actions are hidden.
        LinearLayout segmented = new LinearLayout(this);
        segmented.setOrientation(LinearLayout.HORIZONTAL);
        int segmentInset = ChartZoomControl.headerDp(this, 2);
        segmented.setPadding(segmentInset, segmentInset, segmentInset, segmentInset);
        GradientDrawable segBg = new GradientDrawable();
        segBg.setColor(minimal ? AppUiStyle.minimalSurfaceColor(this) : material ? AppUiStyle.CONTAINER : Color.rgb(24, 32, 44));
        segBg.setCornerRadius(actionHeight / 2f);
        if (!material) segBg.setStroke(dp(1), minimal ? AppUiStyle.minimalLine(this) : Color.rgb(43, 52, 65));
        segmented.setBackground(segBg);

        View chartsTab = createModeIcon(R.drawable.ic_compare_charts, "Charts");
        View statsTab = createModeIcon(R.drawable.ic_compare_stats, "Stats");
        segmented.addView(chartsTab, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        segmented.addView(statsTab, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        header.addView(segmented, new LinearLayout.LayoutParams(
                ChartZoomControl.headerDp(this, minimal ? 90 : 64), actionHeight));

        root.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // ---- line under the header: fades from A's color into B's ----
        View line = new View(this);
        line.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{
                        Color.argb(0, Color.red(accent), Color.green(accent), Color.blue(accent)),
                        Color.argb(210, Color.red(accent), Color.green(accent), Color.blue(accent)),
                        Color.argb(210, Color.red(colorB), Color.green(colorB), Color.blue(colorB)),
                        Color.argb(0, Color.red(colorB), Color.green(colorB), Color.blue(colorB))}));
        if (minimal) line.setBackgroundColor(AppUiStyle.minimalLine(this));
        else if (material) line.setBackgroundColor(AppUiStyle.OUTLINE);
        root.addView(line, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        // ---- Mode container: CHARTS (dual panes) + STATS (all-averages table) ----
        android.widget.FrameLayout contentContainer = new android.widget.FrameLayout(this);

        View divider = new View(this);
        if (material) divider.setBackgroundColor(AppUiStyle.OUTLINE);
        else divider.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{accent, colorB}));
        ComparisonPanes panes = new ComparisonPanes(this,
                buildPane("A", a, summaryA, accent, scrollA), divider,
                buildPane("B", b, summaryB, colorB, scrollB));

        ScrollView statsScroll = new ScrollView(this);
        statsScroll.setFillViewport(true);
        statsScroll.setBackgroundColor(pageBackground());
        statsScroll.addView(new SessionCompareStatsBuilder(this, a, b, statsA, statsB, accent, colorB).build());

        contentContainer.addView(panes, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));
        contentContainer.addView(statsScroll, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT));

        root.addView(contentContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        float outerRadius = (actionHeight - 2 * segmentInset) / 2f;
        float innerRadius = ChartZoomControl.headerDp(this, 2);
        GradientDrawable chartsActiveBg = createModeSelection(accent, outerRadius, innerRadius);
        GradientDrawable statsActiveBg = createModeSelection(accent, innerRadius, outerRadius);

        double accentLum = (0.299 * Color.red(accent)
                + 0.587 * Color.green(accent)
                + 0.114 * Color.blue(accent)) / 255.0;
        int activeTabText = accentLum > 0.6 ? Color.rgb(13, 18, 26) : Color.WHITE;
        int idleTabText = minimal ? AppUiStyle.minimalMuted(this) : material ? AppUiStyle.MUTED : Color.rgb(145, 160, 180);

        Runnable applyMode = () -> {
            panes.setVisibility(statsMode ? View.GONE : View.VISIBLE);
            statsScroll.setVisibility(statsMode ? View.VISIBLE : View.GONE);
            navigation.setVisibility(statsMode ? View.GONE : View.VISIBLE);
            zoomBtn.setVisibility(statsMode ? View.GONE : View.VISIBLE);
            linkPill.setVisibility(statsMode ? View.GONE : View.VISIBLE);

            chartsTab.setSelected(!statsMode);
            chartsTab.setBackground(statsMode ? null : chartsActiveBg);
            if (chartsTab instanceof TextView) ((TextView) chartsTab).setTextColor(statsMode ? idleTabText : activeTabText);
            else ((ImageView) chartsTab).setImageTintList(ColorStateList.valueOf(statsMode ? idleTabText : activeTabText));
            statsTab.setSelected(statsMode);
            statsTab.setBackground(statsMode ? statsActiveBg : null);
            if (statsTab instanceof TextView) ((TextView) statsTab).setTextColor(statsMode ? activeTabText : idleTabText);
            else ((ImageView) statsTab).setImageTintList(ColorStateList.valueOf(statsMode ? activeTabText : idleTabText));
        };
        applyMode.run();

        chartsTab.setOnClickListener(v -> {
            if (!statsMode) return;
            statsMode = false;
            applyMode.run();
        });
        statsTab.setOnClickListener(v -> {
            if (statsMode) return;
            statsMode = true;
            applyMode.run();
        });

        link(scrollA, scrollB);
        link(scrollB, scrollA);

        setContentView(root);

        WindowLayout.inset(root);
    }

    private SessionData loadSession(String filename) {
        File file = getFileStreamPath(filename);
        return SessionData.load(this, file);
    }

    @Override
    protected void onDestroy() {
        loadExecutor.shutdownNow();
        super.onDestroy();
    }

    /** Pinned label bar + scrolling analysis content. */
    private LinearLayout buildPane(String tag, SessionData d,
                                   AnalysisContentBuilder.PrecomputedSummary summary,
                                   int color, ScrollView scroll) {
        LinearLayout pane = new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);

        // Label bar: filled A/B badge + info text, tinted with the pane colour
        LinearLayout labelBar = new LinearLayout(this);
        labelBar.setOrientation(LinearLayout.HORIZONTAL);
        labelBar.setGravity(Gravity.CENTER_VERTICAL);
        labelBar.setPadding(dp(10), dp(6), dp(10), dp(6));
        labelBar.setBackgroundColor(minimal ? AppUiStyle.minimalSurfaceColor(this) : material ? AppUiStyle.accentContainer(color) : paneBarColor(color));

        TextView chip = new TextView(this);
        chip.setText(tag);
        chip.setTextSize(11);
        chip.setTypeface(null, android.graphics.Typeface.BOLD);
        double lum = (0.299 * Color.red(color)
                + 0.587 * Color.green(color)
                + 0.114 * Color.blue(color)) / 255.0;
        chip.setTextColor(lum > 0.6 ? Color.rgb(13, 18, 26) : Color.WHITE);
        chip.setPadding(dp(7), dp(2), dp(7), dp(2));
        android.graphics.drawable.GradientDrawable chipBg =
                new android.graphics.drawable.GradientDrawable();
        chipBg.setColor(minimal ? ("A".equals(tag) ? Color.BLACK : Color.WHITE) : color);
        if (minimal) {
            chipBg.setStroke(dp(1), AppUiStyle.minimalLine(this));
            chip.setTextColor("A".equals(tag) ? Color.WHITE : Color.BLACK);
        }
        chipBg.setCornerRadius(dp(material ? 12 : 6));
        chip.setBackground(chipBg);
        LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        chipParams.setMargins(0, 0, dp(8), 0);
        labelBar.addView(chip, chipParams);

        TextView label = new TextView(this);
        label.setText(d.deviceLabel()
                + (d.imported ? "  ·  IMPORTED " + d.originalName : "")
                + "  ·  " + d.dateLabel());
        label.setTextSize(11);
        label.setTypeface(null, android.graphics.Typeface.BOLD);
        label.setTextColor(minimal ? AppUiStyle.foreground(this) : Color.rgb(225, 232, 240));
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        labelBar.addView(label, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        pane.addView(labelBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // Thin underline in the pane colour: unmistakable start of each pane
        View underline = new View(this);
        underline.setBackgroundColor(material ? AppUiStyle.OUTLINE : color);
        pane.addView(underline, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(2)));

        scroll.setFillViewport(true);
        scroll.setBackgroundColor(pageBackground());
        scroll.addView(new AnalysisContentBuilder(this, d)
                .showHeader(false)
                .chartHeightDp(160)
                .precomputedSummary(summary)
                .build());

        pane.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        return pane;
    }

    /** Scrolling "from" moves "to" to the same offset. Only the last-touched pane leads. */
    private void link(LinkedScrollView from, LinkedScrollView to) {
        from.onTouchDown = () -> {
            activeLeader = from;
            from.blockFling = false;
            if (linked) {
                to.blockFling = true;
                to.fling(0);
            }
        };
        from.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            if (!linked || syncing) return;
            if (activeLeader != null && activeLeader != from) return;
            syncing = true;
            to.scrollTo(0, y);
            syncing = false;
        });
    }

    private static final class LinkedScrollView extends ScrollView {
        Runnable onTouchDown;
        boolean blockFling = false;

        LinkedScrollView(android.content.Context context) {
            super(context);
        }

        @Override
        public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
            if (ev.getActionMasked() == android.view.MotionEvent.ACTION_DOWN
                    && onTouchDown != null) {
                onTouchDown.run();
            }
            return super.dispatchTouchEvent(ev);
        }

        @Override
        public void computeScroll() {
            if (blockFling) return;
            super.computeScroll();
        }
    }

    /** Keep the existing chart views alive while the comparison window reflows. */
    static final class ComparisonPanes extends LinearLayout {
        private static final int MIN_SPLIT_WIDTH_DP = 480;
        private final View first, divider, second;

        ComparisonPanes(android.content.Context context, View first, View divider, View second) {
            super(context);
            this.first = first;
            this.divider = divider;
            this.second = second;
            setOrientation(VERTICAL);
            addView(first, paneParams(false));
            addView(divider, dividerParams(false));
            addView(second, paneParams(false));
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            // The content height excludes the toolbar; comparing it to width can
            // accidentally split a short portrait window. Use window orientation
            // and actual inset-adjusted available width instead.
            boolean landscape = getResources().getConfiguration().orientation
                    == Configuration.ORIENTATION_LANDSCAPE;
            boolean split = landscape && MeasureSpec.getSize(widthSpec)
                    >= Math.round(MIN_SPLIT_WIDTH_DP * getResources().getDisplayMetrics().density);
            if (split != (getOrientation() == HORIZONTAL)) {
                setOrientation(split ? HORIZONTAL : VERTICAL);
                first.setLayoutParams(paneParams(split));
                second.setLayoutParams(paneParams(split));
                divider.setLayoutParams(dividerParams(split));
                if (divider.getBackground() instanceof GradientDrawable) {
                    ((GradientDrawable) divider.getBackground()).setOrientation(split
                            ? GradientDrawable.Orientation.LEFT_RIGHT
                            : GradientDrawable.Orientation.TOP_BOTTOM);
                }
            }
            super.onMeasure(widthSpec, heightSpec);
        }

        private static LinearLayout.LayoutParams paneParams(boolean split) {
            return split ? new LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                    : new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        }

        private LinearLayout.LayoutParams dividerParams(boolean split) {
            int thickness = Math.max(1, Math.round(3 * getResources().getDisplayMetrics().density));
            return split ? new LinearLayout.LayoutParams(thickness, LayoutParams.MATCH_PARENT)
                    : new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, thickness);
        }
    }

    private int getAppAccentColor() {
        return AppColors.accent(this);
    }

    /** B's colour: the app accent with its hue rotated 120°, kept vivid.
     *  Default green accent lands on the familiar amber; any other accent
     *  gets a contrasting partner that still belongs to the theme. */
    private int compareBColor() {
        return AppColors.compareB(this);
    }

    /** Mix a pane colour into the dark label-bar base (19,26,36). */
    /** Dark version of the pane colour that keeps its hue — no muddy gray. */
    private int paneBarColor(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hsv[1] = Math.min(1f, hsv[1] * 0.9f);  // keep the colour's saturation
        hsv[2] = 0.26f;                        // dark, but clearly tinted
        return Color.HSVToColor(hsv);
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void showError(String message) {
        TextView view = new TextView(this);
        view.setText(message);
        view.setTextSize(17);
        view.setTextColor(AppUiStyle.foreground(this));
        view.setPadding(24, 32, 24, 24);
        view.setBackgroundColor(minimal ? AppUiStyle.minimalBg(this) : material ? AppUiStyle.BACKGROUND : Color.rgb(18, 18, 18));
        setContentView(view);
        WindowLayout.inset(view);
    }
}