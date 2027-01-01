package com.onyx.perfmonitor;


import android.graphics.Color;

import android.view.Gravity;

import android.view.View;

import android.widget.LinearLayout;

import android.widget.TextView;

import android.text.TextUtils;
import android.util.TypedValue;

import androidx.core.widget.TextViewCompat;


final class AboutContentBuilder {

    private final MainActivity activity;


    AboutContentBuilder(MainActivity activity) {

        this.activity = activity;

    }


    void build(android.widget.ScrollView aboutPage) {

        LinearLayout content = (LinearLayout) aboutPage.getChildAt(0);

        content.removeViewAt(0);

        activity.aboutRefreshers.clear();


// Simple header matching the other tabs

        activity.add(content, activity.tabHeader(R.drawable.ic_nav_about, "ABOUT"), 0, 12);


// ================= CARD 1: app info =================
        LinearLayout infoCard = aboutCard();

        LinearLayout titleRow = new LinearLayout(activity);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView appTitle = activity.isMaterialUi()
                ? activity.text("ONYX Performance Monitor", 20, true, Color.WHITE)
                : activity.section("ONYX PERFORMANCE MONITOR");
        appTitle.setHorizontallyScrolling(false);
        appTitle.setSingleLine(false);
        appTitle.setMaxLines(2);
        appTitle.setEllipsize(null);
        appTitle.setMinWidth(0);
        appTitle.setMinimumWidth(0);
        appTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, activity.isMaterialUi() ? 20f : 12f);

        LinearLayout.LayoutParams appTitleParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        appTitleParams.rightMargin = activity.dp(8);
        titleRow.addView(appTitle, appTitleParams);

        String versionName = "unknown";
        try {
            versionName = activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0).versionName;
        } catch (Exception ignored) {
        }

        TextView versionPill = activity.text(AboutUpdateCard.display(versionName), 10, true,
                activity.getAppAccentColor());
        versionPill.setSingleLine(true);
        versionPill.setMinWidth(0);
        versionPill.setPadding(activity.dp(10), activity.dp(4), activity.dp(10), activity.dp(4));

        android.graphics.drawable.GradientDrawable pillBg =
                new android.graphics.drawable.GradientDrawable();
        pillBg.setCornerRadius(activity.dp(50));
        pillBg.setColor(activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : activity.isMaterialUi() ? AppUiStyle.accentContainer(activity.getAppAccentColor()) : Color.rgb(27, 38, 54));
        if (!activity.isMaterialUi()) pillBg.setStroke(activity.dp(1), activity.getAppAccentColor());
        versionPill.setBackground(pillBg);
        activity.appAccentTextViews.add(versionPill);
        activity.aboutRefreshers.add(() -> {
            if (activity.isMaterialUi()) pillBg.setColor(AppUiStyle.accentContainer(activity.getAppAccentColor()));
            else pillBg.setStroke(activity.dp(1), activity.getAppAccentColor());
        });

        LinearLayout.LayoutParams pillParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT, 0f);
        pillParams.leftMargin = activity.dp(8);
        titleRow.addView(versionPill, pillParams);
        activity.add(infoCard, titleRow, 0, 8);
        TextView desc = activity.text(

                "A comprehensive, lightweight performance analysis overlay. Measures FPS, frametime, 1% lows, hitches, refresh-rate-based jank, and hardware telemetry with smart foreground-only refreshing.",

                12, false, (activity.isMaterialUi() ? AppUiStyle.MUTED : Color.rgb(145, 158, 175)));

        desc.setLineSpacing(activity.dp(2), 1f);

        activity.add(infoCard, desc, 0, 12);


        LinearLayout infoRow = new LinearLayout(activity);

        infoRow.setOrientation(LinearLayout.HORIZONTAL);


        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(

                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);

        left.rightMargin = activity.dp(4);

        infoRow.addView(aboutInfoBox("DEVELOPER", "Klod9s"), left);


        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(

                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);

        right.leftMargin = activity.dp(4);

        infoRow.addView(aboutInfoBox("LICENSE", "GNU GPLv3"), right);

        activity.add(infoCard, infoRow, 0, 0);


        activity.add(content, infoCard, 0, 14);

        activity.aboutUpdateCard = new AboutUpdateCard(activity, versionName);
        activity.add(content, activity.aboutUpdateCard.view(), 0, 14);

// ================= CARD 2: support =================

        LinearLayout supportCard = aboutCard();

        activity.add(supportCard, activity.section("SUPPORT DEVELOPMENT"), 0, 8);


        TextView supportText = activity.text(

                "ONYX is free, ad-free, and open source. If this tool helps you benchmark or optimize your device, consider supporting the project.",

                12, false, (activity.isMaterialUi() ? AppUiStyle.MUTED : Color.rgb(145, 158, 175)));

        supportText.setLineSpacing(activity.dp(2), 1f);

        activity.add(supportCard, supportText, 0, 12);


        LinearLayout coffee = aboutButton("BUY ME A COFFEE", true, R.drawable.ic_coffee);

        coffee.setOnClickListener(v -> activity.openUrl(activity.URL_COFFEE));

        LinearLayout.LayoutParams coffeeParams = new LinearLayout.LayoutParams(

                LinearLayout.LayoutParams.MATCH_PARENT, activity.dp(46));

        coffeeParams.bottomMargin = activity.dp(8);

        supportCard.addView(coffee, coffeeParams);


        LinearLayout linkRow = new LinearLayout(activity);

        linkRow.setOrientation(LinearLayout.HORIZONTAL);


        LinearLayout github = aboutButton("GITHUB", false, R.drawable.ic_github);

        github.setOnClickListener(v -> activity.openUrl(activity.URL_GITHUB));

        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(0, activity.dp(44), 1f);

        gp.rightMargin = activity.dp(4);

        linkRow.addView(github, gp);


        LinearLayout xda = aboutButton("XDA THREAD", false, R.drawable.ic_xda);

        xda.setOnClickListener(v -> activity.openUrl(activity.URL_XDA));

        LinearLayout.LayoutParams xp = new LinearLayout.LayoutParams(0, activity.dp(44), 1f);

        xp.leftMargin = activity.dp(4);

        linkRow.addView(xda, xp);

        activity.add(supportCard, linkRow, 0, 0);


        activity.add(content, supportCard, 0, 14);


// ================= CARD 3: how metrics work =================

        LinearLayout metricsCard = aboutCard();

        activity.add(metricsCard, activity.section("HOW METRICS WORK"), 0, 10);


        addAboutBullet(metricsCard, "Frame Pacing & Analysis",

                "Real-time FPS, frametime graph, 1% frame lows, worst 1% / 1,000-frame windows, hitches, refresh-rate jank, and recording-gap exclusion.", 10);

        addAboutBullet(metricsCard, "How monitoring works",
                "The floating overlay reads CPU and GPU load and clocks about once per second. The foreground monitor uses 500 ms. "
                + "Outside recording, RAM and CPU/GPU temperatures normally refresh every 2 s, battery temperature up to every 5 s and capacity up to every 10 s. "
                + "Settings → Floating overlay → Polling overrides only the selected live metrics. Faster checks can increase battery use.", 10);
        addAboutBullet(metricsCard, "Frame spikes",
                "Active FPS checks normally wait 450 ms between batches. The overlay shows the latest peak with the graph enabled and the recent average with it hidden. "
                + "Each point shows the slowest new frame. With FPS polling selected, FPS covers the whole update. At 120 FPS, frames average 8.33 ms, so an 8.7 ms peak is normal. "
                + "Classic tops out at 50 ms and Strip at 20 ms. Custom layouts use their selected range. The label keeps the full peak even above the graph range. "
                + "Missing timestamps leave gaps. Frame pacing saves individual intervals for session graphs and CSV export when supported.", 10);
        addAboutBullet(metricsCard, "Auto-start overlay",
                "Turn on Show overlay and Auto-start overlay in a game profile. Requires Android 12+, overlay permission and Root, Shizuku or Wireless ADB. "
                + "The starting game controls Keep running even when you switch games. Auto-start never starts a benchmark. "
                + "Standby pauses with the screen off and collects no performance metrics. After reboot, unlock and reconnect your backend if needed.", 10);

        addAboutBullet(metricsCard, "Hardware Telemetry & Residency",

                "Live CPU/GPU load, per-core clocks, and sampled frequency residency grouped by CPU cluster and GPU.", 10);

        addAboutBullet(metricsCard, "Thermal & Power",

                "Battery temperature, power draw, and thermal throttling detection. On supported devices, the overlay battery icon changes to indicate throttling:", 6);

        activity.add(metricsCard, thermalLegendRow(), 0, 10);

        addAboutBullet(metricsCard, "Smart Foreground Refresh",

                "Overlay metrics and UI only update when actively in use, minimizing background battery drain.", 10);


        View metricsDivider = new View(activity);

        metricsDivider.setBackgroundColor(activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : activity.isMaterialUi() ? AppUiStyle.OUTLINE : Color.rgb(43, 52, 65));

        metricsCard.addView(metricsDivider, new LinearLayout.LayoutParams(

                LinearLayout.LayoutParams.MATCH_PARENT, activity.dp(1)));


        LinearLayout guideRow = new LinearLayout(activity);

        guideRow.setOrientation(LinearLayout.HORIZONTAL);

        guideRow.setGravity(Gravity.CENTER_VERTICAL);

        guideRow.setPadding(0, activity.dp(12), 0, activity.dp(2));


        guideRow.addView(activity.text("Metric Calculation Guide", 14, false, Color.WHITE),

                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        guideRow.addView(activity.text("\u203A", 20, false, (activity.isMaterialUi() ? AppUiStyle.MUTED : Color.rgb(145, 158, 175))));


        guideRow.setOnClickListener(v -> showMetricGuide());

        metricsCard.addView(guideRow, new LinearLayout.LayoutParams(

                LinearLayout.LayoutParams.MATCH_PARENT,

                LinearLayout.LayoutParams.WRAP_CONTENT));


        activity.add(content, metricsCard, 0, 14);


// ================= CARD 4: credits =================

        LinearLayout creditsCard = aboutCard();

        activity.add(creditsCard, activity.section("CREDITS & ACKNOWLEDGMENTS"), 0, 8);


        TextView creditsText = activity.text(

                "Independently maintained by Klod9s with AI assistance from ChatGPT and Gemini. Human-directed development, real-device testing, and community-driven improvements.\n\nPrivileged telemetry access includes RikkaApps' Shizuku API and libadb-android for Wireless ADB. AI is used during development, not for live monitoring.",

                12, false, (activity.isMaterialUi() ? AppUiStyle.MUTED : Color.rgb(145, 158, 175)));

        creditsText.setLineSpacing(activity.dp(2), 1f);

        activity.add(creditsCard, creditsText, 0, 10);


        View divider = new View(activity);

        divider.setBackgroundColor(activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : activity.isMaterialUi() ? AppUiStyle.OUTLINE : Color.rgb(43, 52, 65));

        creditsCard.addView(divider, new LinearLayout.LayoutParams(

                LinearLayout.LayoutParams.MATCH_PARENT, activity.dp(1)));


        LinearLayout licensesRow = new LinearLayout(activity);

        licensesRow.setOrientation(LinearLayout.HORIZONTAL);

        licensesRow.setGravity(Gravity.CENTER_VERTICAL);

        licensesRow.setPadding(0, activity.dp(12), 0, activity.dp(2));


        licensesRow.addView(activity.text("View Open Source Licenses", 14, false, Color.WHITE),

                new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        licensesRow.addView(activity.text("›", 20, false, (activity.isMaterialUi() ? AppUiStyle.MUTED : Color.rgb(145, 158, 175))));


        licensesRow.setOnClickListener(v -> activity.showDarkDialog(

                activity.darkDialogBuilder()

                        .setTitle("Open Source Licenses")

                        .setMessage("• AndroidX Libraries\n"

                                + " License: Apache License 2.0\n\n"

                                + "• Shizuku API & Provider (RikkaApps)\n"

                                + " License: Apache License 2.0\n\n"

                                + "• ONYX Performance Monitor\n"

                                + " License: GNU General Public License v3.0 (or later)\n\n"

                                + "ONYX is free, open-source software. Tap below to read the full legal license text or view the source code.")

                        .setPositiveButton("CLOSE", null)

                        .setNeutralButton("VIEW LICENSE", (dialog, which) -> {

// Link to your GitHub repo's LICENSE file, or the official GNU site

                            activity.openUrl("https://www.gnu.org/licenses/gpl-3.0.html");

                        }),

                false));

        creditsCard.addView(licensesRow, new LinearLayout.LayoutParams(

                LinearLayout.LayoutParams.MATCH_PARENT,

                LinearLayout.LayoutParams.WRAP_CONTENT));


        activity.add(content, creditsCard, 0, 10);

    }


    private LinearLayout aboutCard() {

        LinearLayout card = new LinearLayout(activity);

        card.setOrientation(LinearLayout.VERTICAL);

        card.setPadding(activity.dp(16), activity.dp(16), activity.dp(16), activity.dp(16));

        card.setBackground(activity.cardBg(activity.isMaterialUi() ? 24 : 16));

        return card;

    }


    private LinearLayout aboutInfoBox(String label, String value) {

        LinearLayout box = new LinearLayout(activity);

        box.setOrientation(LinearLayout.VERTICAL);

        box.setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10));


        android.graphics.drawable.GradientDrawable bg =

                new android.graphics.drawable.GradientDrawable();

        bg.setColor(activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : activity.isMaterialUi() ? AppUiStyle.CONTAINER : Color.rgb(27, 38, 54));
        if (activity.isMinimalUi()) bg.setStroke(activity.dp(1), AppUiStyle.minimalLine(activity));

        bg.setCornerRadius(activity.dp(activity.isMaterialUi() ? 16 : 10));

        box.setBackground(bg);


        TextView l = activity.text(label, 11, true, activity.getAppAccentColor());

        activity.appAccentTextViews.add(l);

        box.addView(l);


        TextView v = activity.text(value, 14, true, Color.WHITE);
        autoFit(v, 9, 14);
        box.addView(v);

        return box;

    }


    private LinearLayout aboutButton(String label, boolean filled, int iconRes) {

        LinearLayout row = new LinearLayout(activity);

        row.setOrientation(LinearLayout.HORIZONTAL);

        row.setGravity(Gravity.CENTER);


        android.widget.ImageView icon = new android.widget.ImageView(activity);

        icon.setImageResource(iconRes);

        LinearLayout.LayoutParams ip =

                new LinearLayout.LayoutParams(activity.dp(18), activity.dp(18));

        ip.rightMargin = activity.dp(8);

        if (!activity.isMinimalUi()) row.addView(icon, ip);


        TextView t = activity.text(label, 13, true, Color.WHITE);
        autoFit(t, 9, 13);
        t.setLetterSpacing(0.04f);
        row.addView(t);


        android.graphics.drawable.GradientDrawable bg =

                new android.graphics.drawable.GradientDrawable();

        bg.setCornerRadius(activity.dp(activity.isMinimalUi() ? 6 : activity.isMaterialUi() ? 24 : 12));


        if (activity.isMinimalUi()) {
            row.setBackground(AppUiStyle.minimalAction(activity, activity.getAppAccentColor(), false, activity.dp(6), activity.dp(1)));
            return row;
        }
        if (filled) {

            Runnable style = () -> {

                int accent = activity.getAppAccentColor();

                bg.setColor(activity.isMaterialUi() ? AppUiStyle.actionColor(accent) : accent);

                t.setTextColor(androidx.core.graphics.ColorUtils

                        .calculateLuminance(activity.isMaterialUi() ? AppUiStyle.actionColor(accent) : accent) > 0.5

                        ? Color.rgb(13, 18, 26) : Color.WHITE);

            };

            style.run();

            activity.aboutRefreshers.add(style);

        } else {

            bg.setColor(Color.TRANSPARENT);

            bg.setStroke(activity.dp(1), activity.isMaterialUi() ? AppUiStyle.OUTLINE : Color.rgb(70, 82, 100));

        }


        row.setBackground(bg);

        return row;

    }


    private void addAboutBullet(LinearLayout card, String title, String body, int bottom) {

        LinearLayout row = new LinearLayout(activity);

        row.setOrientation(LinearLayout.HORIZONTAL);


        View dot = new View(activity);

        android.graphics.drawable.GradientDrawable dotBg =

                new android.graphics.drawable.GradientDrawable();

        dotBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);

        dotBg.setColor(activity.getAppAccentColor());

        dot.setBackground(dotBg);

        activity.aboutRefreshers.add(() -> dotBg.setColor(activity.getAppAccentColor()));


        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(activity.dp(7), activity.dp(7));

        dotParams.topMargin = activity.dp(7);

        dotParams.rightMargin = activity.dp(10);

        row.addView(dot, dotParams);


        LinearLayout column = new LinearLayout(activity);

        column.setOrientation(LinearLayout.VERTICAL);

        column.addView(activity.text(title, 14, true, Color.WHITE));


        TextView desc = activity.text(body, 12, false, (activity.isMaterialUi() ? AppUiStyle.MUTED : Color.rgb(145, 158, 175)));

        desc.setLineSpacing(activity.dp(2), 1f);

        column.addView(desc);


        row.addView(column, new LinearLayout.LayoutParams(

                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));


        activity.add(card, row, 0, bottom);

    }


    private LinearLayout thermalLegendRow() {

        LinearLayout row = new LinearLayout(activity);

        row.setOrientation(LinearLayout.HORIZONTAL);

        row.setPadding(activity.dp(17), 0, 0, 0);


        row.addView(thermalChip(R.drawable.ic_battery_temp, Color.WHITE, "Normal"),

                chipParams(true));

        row.addView(thermalChip(R.drawable.ic_thermal_flame, Color.rgb(255, 174, 66), "Light"),

                chipParams(true));

        row.addView(thermalChip(R.drawable.ic_thermal_flame, Color.rgb(245, 91, 91), "Moderate+"),

                chipParams(false));

        return row;

    }


    private LinearLayout.LayoutParams chipParams(boolean rightGap) {

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(

                LinearLayout.LayoutParams.WRAP_CONTENT,

                LinearLayout.LayoutParams.WRAP_CONTENT);

        if (rightGap) lp.rightMargin = activity.dp(6);

        return lp;

    }


    private LinearLayout thermalChip(int iconRes, int tint, String label) {

        LinearLayout chip = new LinearLayout(activity);

        chip.setOrientation(LinearLayout.HORIZONTAL);

        chip.setGravity(Gravity.CENTER_VERTICAL);

        chip.setPadding(activity.dp(8), activity.dp(4), activity.dp(8), activity.dp(4));


        android.graphics.drawable.GradientDrawable bg =

                new android.graphics.drawable.GradientDrawable();

        bg.setColor(activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : activity.isMaterialUi() ? AppUiStyle.CONTAINER : Color.rgb(27, 38, 54));
        if (activity.isMinimalUi()) bg.setStroke(activity.dp(1), AppUiStyle.minimalLine(activity));

        bg.setCornerRadius(activity.dp(8));

        bg.setStroke(activity.dp(1), activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : activity.isMaterialUi() ? AppUiStyle.OUTLINE : Color.rgb(55, 70, 88));

        chip.setBackground(bg);


        android.widget.ImageView icon = new android.widget.ImageView(activity);

        icon.setImageResource(iconRes);

        // These icons explain the overlay's actual thermal indicator, not app decoration.
        // Preserve the warning colors and make the normal battery readable in Light mode.
        int iconTint = activity.isMinimalUi() && tint == Color.WHITE
                ? AppUiStyle.foreground(activity) : tint;
        icon.setImageTintList(android.content.res.ColorStateList.valueOf(iconTint));

        LinearLayout.LayoutParams ip =

                new LinearLayout.LayoutParams(activity.dp(13), activity.dp(13));

        ip.rightMargin = activity.dp(5);

        chip.addView(icon, ip);


        TextView text = activity.text(label, 11, true, Color.rgb(215, 224, 235));
        autoFit(text, 8, 11);
        chip.addView(text);

        return chip;

    }


    private void showMetricGuide() {
        java.util.List<BuilderDetailDialog.Item> items = new java.util.ArrayList<>();
        items.add(new BuilderDetailDialog.Item(0, "", "", "1% Frame Low",
                "Uses the slowest 1% of valid frame intervals, rounded up. Their frame count divided by their total time in seconds gives the low FPS. Requires 1,000 valid frames.", "", R.drawable.ic_compare_charts, 0xff6caeff, false));
        items.add(new BuilderDetailDialog.Item(1, "", "", "Worst 1% / 1,000 Frames",
                "Slides a 1,000-frame window with a 500-frame step across the session (skipping capture gaps) and reports the lowest 1% low found in any window.", "", R.drawable.ic_builder_clock, 0xfff4a15c, false));
        items.add(new BuilderDetailDialog.Item(2, "", "", "Hitches",
                "Counts frames whose interval spikes significantly above the session's median frame time. Older or imported CSVs without raw frame intervals fall back to sampled Legacy Stutters.", "", R.drawable.ic_metric_bolt, 0xfff6c35b, false));
        items.add(new BuilderDetailDialog.Item(3, "", "", "Jank & Big Jank",
                "Counts frames that exceed the display's refresh-period budget (requires refresh-rate data alongside frame intervals).", "", R.drawable.ic_builder_warning, 0xfff08091, false));
        items.add(new BuilderDetailDialog.Item(4, "", "", "FPS Stability",
                "Percentage of positive, valid FPS samples staying within \u00B15% of the session's median FPS (zero or invalid readings are excluded).", "", R.drawable.ic_builder_target, 0xff65d6a5, false));
        items.add(new BuilderDetailDialog.Item(5, "", "", "Recording & Capture Gaps",
                "Excluded from frame-pacing math when timestamps were delayed or dropped so pauses do not artificially lower frame-low scores.", "", R.drawable.ic_builder_pause, 0xfff08091, false));
        items.add(new BuilderDetailDialog.Item(6, "", "", "Frequency Residency",
                "Sampled share of logged readings at each rounded MHz step (grouped by CPU cluster using a representative core, plus GPU) from recorded session data.", "", R.drawable.ic_builder_frequency, 0xff6caeff, false));
        items.add(new BuilderDetailDialog.Item(7, "", "", "Measurement Notes",
                "Display-sourced FPS reflects panel/composition rate and may differ from foreground app FPS. CPU load is system-wide, and battery power reflects device-level power.", "", R.drawable.ic_builder_info, 0xfff6c35b, true));
        BuilderDetailDialog.guide(activity, items);
    }

    /**
     * Shrinks text (maxSp -> minSp) until it fits its laid-out width.
     */
    private void autoFit(TextView tv, int minSp, int maxSp) {
        tv.setSingleLine(true);
        tv.setMaxLines(1);
        tv.setEllipsize(TextUtils.TruncateAt.END); // last-resort fallback
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, maxSp);

        tv.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int avail = (r - l) - tv.getPaddingLeft() - tv.getPaddingRight();
            if (avail <= 0) return;

            CharSequence text = tv.getText();
            android.graphics.Paint p = new android.graphics.Paint(tv.getPaint());
            float best = minSp;
            for (int sp = maxSp; sp >= minSp; sp--) {
                p.setTextSize(TypedValue.applyDimension(
                        TypedValue.COMPLEX_UNIT_SP, sp,
                        tv.getResources().getDisplayMetrics()));
                if (p.measureText(text, 0, text.length()) <= avail) {
                    best = sp;
                    break;
                }
            }
            float targetPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, best,
                    tv.getResources().getDisplayMetrics());
            if (Math.abs(tv.getTextSize() - targetPx) > 0.5f) {
                tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, targetPx);
            }
        });
    }

}

