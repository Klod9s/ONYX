package com.onyx.perfmonitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;

/** Shared inspection marker and value bubble for analysis plots. */
final class ChartScrubber {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF scrubRect = new RectF();
    private final Paint.FontMetrics scrubFontMetrics = new Paint.FontMetrics();
    private final int surface, background, foreground, accent;
    private final float density, scaledDensity;

    ChartScrubber(Context context, int accent) {
        this.accent = accent;
        String style = AppUiStyle.selected(context);
        boolean minimal = AppUiStyle.MINIMAL.equals(style);
        surface = minimal ? AppUiStyle.minimalSurfaceColor(context) : Color.argb(235, 22, 31, 44);
        background = minimal ? AppUiStyle.minimalBg(context)
                : AppUiStyle.MATERIAL.equals(style) ? AppUiStyle.SURFACE : Color.rgb(13, 18, 26);
        foreground = AppUiStyle.foreground(context);
        density = context.getResources().getDisplayMetrics().density;
        scaledDensity = context.getResources().getDisplayMetrics().scaledDensity;
        paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    }

    private int dp(float value) { return Math.round(value * density); }

    void line(Canvas canvas, float x, float top, float bottom) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1));
        paint.setColor(Color.argb(170, 220, 232, 245));
        canvas.drawLine(x, top, x, bottom, paint);
    }

    void dot(Canvas canvas, float x, float y, int color) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(color);
        canvas.drawCircle(x, y, dp(3.5f), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.2f));
        paint.setColor(background);
        canvas.drawCircle(x, y, dp(3.5f), paint);
    }

    void label(Canvas canvas, String text, float scrubX, float chartLeft, float chartRight,
               float chartTop, float textScale) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(9.5f * textScale * scaledDensity);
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

        paint.setColor(surface);
        canvas.drawRoundRect(scrubRect, dp(6), dp(6), paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1));
        paint.setColor(accent);
        canvas.drawRoundRect(scrubRect, dp(6), dp(6), paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(foreground);
        canvas.drawText(text, boxLeft + padX, boxTop + padY - fm.ascent, paint);
    }
}
