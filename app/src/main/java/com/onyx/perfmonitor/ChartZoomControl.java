package com.onyx.perfmonitor;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.SeekBar;
import android.widget.TextView;

/** Floating non-dimming zoom slider anchored below a header settings icon. */
final class ChartZoomControl {

    interface Listener {
        void onZoomChanged(int percent, boolean settled);
    }

    private ChartZoomControl() {
    }

    static float headerScale(Context context) {
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        float widthDp = dm.widthPixels / dm.density;
        return Math.max(0.82f, Math.min(1.0f, widthDp / 411f));
    }

    static int headerDp(Context context, float value) {
        return Math.max(1, Math.round(
                value * headerScale(context) * context.getResources().getDisplayMetrics().density));
    }

    static void styleHeaderTitle(TextView title, Context context) {
        float s = headerScale(context);
        boolean material = AppUiStyle.MATERIAL.equals(AppUiStyle.selected(context));
        int minDp = Math.max(9, Math.round(10f * s));
        int maxDp = Math.max(minDp + 1, Math.round((material ? 16f : 13f) * s));
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setLetterSpacing(material ? 0f : 0.08f);
        title.setTextColor(Color.WHITE);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
                title, minDp, maxDp, 1, android.util.TypedValue.COMPLEX_UNIT_DIP);
    }

    private static void navigation(View view, boolean on) {
        if (view instanceof ChartGestures.Plot) ((ChartGestures.Plot) view).navigation(on);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) navigation(group.getChildAt(i), on);
        }
    }

    static View addNavigation(LinearLayout header, int accent, int size) {
        Context context = header.getContext();
        boolean minimal = AppUiStyle.MINIMAL.equals(AppUiStyle.selected(context));
        boolean material = AppUiStyle.MATERIAL.equals(AppUiStyle.selected(context));
        View button;
        if (minimal) {
            TextView label = new TextView(context);
            label.setText(R.string.chart_hand);
            label.setTextSize(11);
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            button = label;
        } else {
            ImageView icon = new ImageView(context);
            icon.setImageResource(R.drawable.ic_chart_navigation);
            int pad = headerDp(context, 5);
            icon.setPadding(pad, pad, pad, pad);
            button = icon;
        }
        button.setFocusable(true);
        Runnable update = () -> {
            boolean on = button.isSelected();
            button.setContentDescription(context.getString(on ? R.string.chart_hand_on : R.string.chart_hand_off));
            int ink = on && !minimal ? (androidx.core.graphics.ColorUtils.calculateLuminance(accent) > .4 ? Color.BLACK : Color.WHITE)
                    : minimal ? AppUiStyle.foreground(context) : Color.WHITE;
            if (minimal) {
                ((TextView) button).setTextColor(ink);
                button.setBackground(AppUiStyle.minimalAction(context, accent, on, dp(context, 6), dp(context, 1)));
                return;
            }
            ((ImageView) button).setImageTintList(ColorStateList.valueOf(ink));
            GradientDrawable bg = AppUiStyle.solid(on ? accent : material ? AppUiStyle.accentContainer(accent) : Color.rgb(31, 48, 65),
                    headerDp(context, material ? 24 : 8));
            if (!on && !material) bg.setStroke(dp(context, 1), Color.rgb(65, 82, 101));
            button.setBackground(bg);
        };
        update.run();
        button.setOnClickListener(v -> {
            button.setSelected(!button.isSelected());
            update.run();
            navigation(header.getRootView(), button.isSelected());
            android.widget.Toast.makeText(context, button.isSelected()
                    ? R.string.chart_hand_hint
                    : R.string.chart_inspect_hint, android.widget.Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(minimal ? headerDp(context, 44) : size, size);
        params.rightMargin = headerDp(context, 6);
        header.addView(button, params);
        return button;
    }

    static View createButton(Context context, int accent, Listener listener) {
        String style = AppUiStyle.selected(context);
        if (AppUiStyle.MINIMAL.equals(style)) {
            TextView text = new TextView(context);
            text.setText(R.string.chart_scale);
            text.setTextSize(11);
            text.setGravity(Gravity.CENTER);
            text.setTextColor(AppUiStyle.foreground(context));
            text.setContentDescription(context.getString(R.string.chart_adjust_scale));
            text.setFocusable(true);
            text.setBackground(AppUiStyle.minimalAction(context, accent, false, dp(context, 6), dp(context, 1)));
            text.setOnClickListener(v -> showPopup(context, v, accent, listener));
            return text;
        }
        boolean material = AppUiStyle.MATERIAL.equals(style);
        ImageView button = new ImageView(context);
        button.setImageResource(R.drawable.ic_nav_settings);
        button.setImageTintList(ColorStateList.valueOf(Color.WHITE));
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int pad = headerDp(context, 7);
        button.setPadding(pad, pad, pad, pad);
        button.setContentDescription(context.getString(R.string.chart_adjust_scale));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.rgb(31, 48, 65));
        bg.setCornerRadius(headerDp(context, 8));
        bg.setStroke(dp(context, 1), Color.rgb(65, 82, 101));
        button.setBackground(material ? AppUiStyle.solid(AppUiStyle.accentContainer(accent), headerDp(context, 24)) : bg);

        button.setOnClickListener(v -> showPopup(context, v, accent, listener));
        return button;
    }

    private static void showPopup(Context context, View anchor, int accent, Listener listener) {
        boolean minimal = AppUiStyle.MINIMAL.equals(AppUiStyle.selected(context));
        boolean material = AppUiStyle.MATERIAL.equals(AppUiStyle.selected(context));
        int popupWidth = dp(context, 220);

        LinearLayout card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10));

        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(Color.rgb(21, 29, 41));
        cardBg.setCornerRadius(dp(context, 10));
        cardBg.setStroke(dp(context, 1), Color.rgb(65, 82, 101));
        card.setBackground(minimal ? AppUiStyle.minimalSurface(context, dp(context, 6), dp(context, 1)) : material ? AppUiStyle.solid(AppUiStyle.CONTAINER, dp(context, 24)) : cardBg);
        card.setElevation(dp(context, 8));

        LinearLayout topRow = new LinearLayout(context);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        TextView title = new TextView(context);
        title.setText(material || minimal ? R.string.chart_scale : R.string.chart_scale_title);
        title.setTextSize(10);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        title.setLetterSpacing(material ? 0f : 0.08f);
        title.setTextColor(minimal ? AppUiStyle.minimalMuted(context) : material ? AppUiStyle.MUTED : Color.rgb(160, 176, 196));
        topRow.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        int initialZoom = AnalysisContentBuilder.savedChartZoom(context);
        TextView valueLabel = new TextView(context);
        valueLabel.setText(initialZoom + "%");
        valueLabel.setTextSize(11);
        valueLabel.setTypeface(null, android.graphics.Typeface.BOLD);
        valueLabel.setTextColor(accent);
        valueLabel.setPadding(dp(context, 6), dp(context, 2), 0, dp(context, 2));
        topRow.addView(valueLabel);

        card.addView(topRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int steps = AnalysisContentBuilder.MAX_CHART_ZOOM - AnalysisContentBuilder.MIN_CHART_ZOOM;
        SeekBar slider = new SeekBar(context);
        slider.setMax(steps);
        slider.setProgress(initialZoom - AnalysisContentBuilder.MIN_CHART_ZOOM);
        slider.setProgressTintList(ColorStateList.valueOf(accent));
        slider.setThumbTintList(ColorStateList.valueOf(accent));
        slider.setProgressBackgroundTintList(
                ColorStateList.valueOf(minimal ? AppUiStyle.minimalLine(context) : material ? AppUiStyle.OUTLINE : Color.rgb(55, 70, 88)));

        LinearLayout.LayoutParams sliderParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sliderParams.topMargin = dp(context, 6);
        card.addView(slider, sliderParams);

        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int percent = AnalysisContentBuilder.MIN_CHART_ZOOM + progress;
                valueLabel.setText(percent + "%");
                if (fromUser && listener != null) {
                    listener.onZoomChanged(percent, false);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
                int percent = AnalysisContentBuilder.MIN_CHART_ZOOM + seekBar.getProgress();
                AnalysisContentBuilder.saveChartZoom(context, percent);
                if (listener != null) {
                    listener.onZoomChanged(percent, true);
                }
            }
        });

        valueLabel.setOnClickListener(v -> {
            slider.setProgress(100 - AnalysisContentBuilder.MIN_CHART_ZOOM);
            valueLabel.setText("100%");
            AnalysisContentBuilder.saveChartZoom(context, 100);
            if (listener != null) listener.onZoomChanged(100, true);
        });

        PopupWindow popup = new PopupWindow(
                card, popupWidth, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setOutsideTouchable(true);
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setElevation(dp(context, 8));

        WindowLayout.showMenu(popup, anchor, dp(context, 6));
    }

    private static int dp(Context context, float value) {
        return (int) (value * context.getResources().getDisplayMetrics().density + 0.5f);
    }
}