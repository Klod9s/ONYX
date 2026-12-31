package com.onyx.perfmonitor;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;

/** Metric visibility and its display unit are independent controls on one row. */
final class RamFormatRow extends LinearLayout {
    private final MainActivity activity;
    private final SettingsToggle visibility;
    private final TextView label;
    private final CheckBox gb;
    private android.graphics.drawable.Drawable metricIcon;

    RamFormatRow(MainActivity activity, int textSize, boolean shown, boolean inGb,
                 Consumer<Boolean> onVisibility, Consumer<Boolean> onUnit) {
        this(activity, textSize, shown, inGb, onVisibility, onUnit, false);
    }

    RamFormatRow(MainActivity activity, int textSize, boolean shown, boolean inGb,
                 Consumer<Boolean> onVisibility, Consumer<Boolean> onUnit, boolean graph) {
        super(activity);
        this.activity = activity;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setMinimumHeight(activity.dp(36));
        label = new TextView(activity);
        label.setText(graph ? "Show frame-time graph" : "Show RAM usage");
        label.setTextSize(textSize);
        label.setTextColor(AppUiStyle.foreground(activity));
        label.setGravity(Gravity.CENTER_VERTICAL);
        label.setMinHeight(activity.dp(36));
        addView(label, new LayoutParams(0, -2, 1f));
        gb = new CheckBox(activity);
        gb.setButtonDrawable((android.graphics.drawable.Drawable) null);
        gb.setBackgroundTintList(null);
        gb.setText("GB");
        gb.setTextSize(10);
        gb.setTypeface(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD);
        gb.setGravity(Gravity.CENTER);
        gb.setIncludeFontPadding(false);
        gb.setMinWidth(0);
        gb.setMinimumWidth(0);
        gb.setMinHeight(0);
        gb.setMinimumHeight(0);
        gb.setPadding(0, 0, 0, 0);
        gb.setContentDescription("Display RAM usage in GB instead of percent");
        gb.setChecked(inGb);
        if (graph) {
            gb.setText("");
            gb.setButtonDrawable((android.graphics.drawable.Drawable) null);
            gb.setCompoundDrawables(null, null, null, null);
            gb.setForeground(new CurveIcon());
        }
        LayoutParams chipParams = new LayoutParams(activity.dp(34), activity.dp(24));
        chipParams.setMarginStart(activity.dp(6));
        chipParams.setMarginEnd(activity.dp(8));
        addView(gb, chipParams);
        visibility = new SettingsToggle(activity);
        visibility.setTextSize(textSize);
        visibility.setContentDescription(label.getText());
        visibility.setChecked(shown);
        addView(visibility, new LayoutParams(-2, -2));
        label.setOnClickListener(v -> visibility.performClick());
        visibility.setOnCheckedChangeListener((button, checked) -> onVisibility.accept(checked));
        gb.setOnCheckedChangeListener((button, checked) -> {
            refreshAccent();
            onUnit.accept(checked);
        });
        refreshAccent();
    }

    private final class CurveIcon extends android.graphics.drawable.Drawable {
        private final android.graphics.Paint pen = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        @Override public void draw(android.graphics.Canvas c) {
            float w = getBounds().width(), h = getBounds().height();
            pen.setStyle(android.graphics.Paint.Style.STROKE);
            pen.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            pen.setStrokeWidth(1.6f * getResources().getDisplayMetrics().density);
            pen.setColor(gb.getCurrentTextColor());
            path.rewind();
            path.moveTo(w * .2f, h * .7f);
            if (gb.isChecked()) {
                path.lineTo(w * .48f, h * .25f);
                path.lineTo(w * .65f, h * .68f);
                path.lineTo(w * .82f, h * .45f);
            } else {
                path.cubicTo(w * .35f, h * .7f, w * .32f, h * .29f, w * .48f, h * .29f);
                path.cubicTo(w * .64f, h * .29f, w * .61f, h * .8f, w * .82f, h * .45f);
            }
            c.drawPath(path, pen);
        }
        @Override public void setAlpha(int alpha) { pen.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { pen.setColorFilter(filter); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    void setMetricIcon(int resource) {
        if (activity.isMinimalUi()) return;
        metricIcon = activity.getDrawable(resource).mutate();
        metricIcon.setBounds(0, 0, activity.dp(18), activity.dp(18));
        label.setCompoundDrawablesRelative(metricIcon, null, null, null);
        label.setCompoundDrawablePadding(activity.dp(9));
        refreshAccent();
    }

    void setAvailability(boolean visibilityEnabled, boolean unitEnabled) {
        label.setEnabled(visibilityEnabled);
        label.setAlpha(visibilityEnabled ? 1f : .45f);
        visibility.setEnabled(visibilityEnabled);
        visibility.setAlpha(visibilityEnabled ? 1f : .45f);
        gb.setEnabled(unitEnabled);
        gb.setAlpha(unitEnabled ? 1f : .45f);
    }

    void refreshAccent() {
        int accent = activity.getAppAccentColor();
        if (metricIcon != null) metricIcon.setTint(accent);
        boolean material = activity.isMaterialUi();
        int neutral = material ? AppUiStyle.SURFACE : 0xff19212d;
        int outline = material ? AppUiStyle.OUTLINE : 0xff374658;
        int muted = material ? AppUiStyle.MUTED : 0xff9baec2;
        boolean checked = gb.isChecked();
        if (gb.getForeground() instanceof CurveIcon) {
            String style = checked ? "Sharp" : "Smooth";
            gb.setContentDescription("Frame-time graph style: " + style);
            gb.setTooltipText(style);
            gb.invalidate();
        }
        label.setTextColor(AppUiStyle.foreground(activity));
        if (activity.isMinimalUi()) {
            gb.setBackground(AppUiStyle.minimalAction(activity, accent, checked,
                    activity.dp(6), activity.dp(1)));
            gb.setTextColor(checked ? AppUiStyle.foreground(activity) : AppUiStyle.minimalMuted(activity));
            visibility.refreshAccent();
            return;
        }
        GradientDrawable shape = AppUiStyle.solid(checked
                ? AppUiStyle.accentContainer(accent) : neutral, activity.dp(12));
        shape.setStroke(activity.dp(1), checked ? accent : outline);
        gb.setBackground(new RippleDrawable(ColorStateList.valueOf(0x28ffffff), shape,
                AppUiStyle.solid(Color.WHITE, activity.dp(12))));
        gb.setTextColor(checked ? accent : muted);
        visibility.refreshAccent();
    }
}
