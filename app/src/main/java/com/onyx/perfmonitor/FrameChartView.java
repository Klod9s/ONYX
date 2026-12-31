package com.onyx.perfmonitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import java.util.Locale;

/** Frame numbers remain meaningful across dropped batches and legacy CSVs without wall timestamps. */
@android.annotation.SuppressLint("ViewConstructor") // Programmatic only, requires a session's frame index.
final class FrameChartView extends View {
    private final FrameChartData data;
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int accent, text;
    private final float dp;
    private final ScaleGestureDetector zoom;
    private int first, span, selected = -1;
    private float downX, downY;
    private int origin;
    private boolean moved;
    private String detail = "", range;
    private final String stats;

    FrameChartView(Context context, FrameChartData data) {
        super(context);
        this.data = data;
        span = data.count;
        accent = AppColors.accent(context);
        text = AppUiStyle.foreground(context);
        dp = getResources().getDisplayMetrics().density;
        pen.setTextSize(11 * dp);
        stats = String.format(Locale.US, "Avg %.2f ms    Peak %.2f ms", data.average, data.maximum);
        setContentDescription("Frametime by recorded frame. " + stats);
        setClickable(true);
        zoom = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScale(ScaleGestureDetector d) {
                float pivot = fraction(d.getFocusX());
                int width = Math.min(data.count, Math.max(10, Math.round(span / d.getScaleFactor())));
                window(first + Math.round((span - width) * pivot), width);
                return true;
            }
        });
        window(0, span);
    }

    void reset() { window(0, data.count); }

    private void window(int start, int width) {
        span = width;
        first = Math.max(0, Math.min(data.count - span, start));
        selected = -1;
        range = "Frames " + (first + 1) + " – " + (first + span);
        invalidate();
    }

    private float fraction(float x) {
        return Math.max(0, Math.min(1, x / Math.max(1, getWidth())));
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        zoom.onTouchEvent(event);
        float x = event.getX();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                origin = first;
                downX = x;
                downY = event.getY();
                moved = false;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                moved = true;
                getParent().requestDisallowInterceptTouchEvent(true);
                break;
            case MotionEvent.ACTION_POINTER_UP:
                downX = event.getX(event.getActionIndex() == 0 ? 1 : 0);
                origin = first;
                break;
            case MotionEvent.ACTION_MOVE:
                if (event.getPointerCount() == 1 && !zoom.isInProgress()
                        && Math.abs(x - downX) > Math.max(5 * dp, Math.abs(event.getY() - downY))) {
                    moved = true;
                    getParent().requestDisallowInterceptTouchEvent(true);
                    window(origin - Math.round((x - downX) * span / Math.max(1, getWidth())), span);
                }
                break;
            case MotionEvent.ACTION_UP:
                if (!moved) {
                    int columns = Math.max(1, Math.min(span, getWidth()));
                    int col = Math.min(columns - 1, (int) (fraction(x) * columns));
                    selected = data.peak(boundary(col, columns), boundary(col + 1, columns));
                    if (selected >= 0) detail = String.format(Locale.US, "Frame %,d    %.3f ms",
                            selected + 1, data.value(selected));
                    performClick();
                    invalidate();
                }
                getParent().requestDisallowInterceptTouchEvent(false);
                break;
            case MotionEvent.ACTION_CANCEL:
                getParent().requestDisallowInterceptTouchEvent(false);
                break;
        }
        return true;
    }

    @Override public boolean performClick() { super.performClick(); return true; }

    private int boundary(int col, int columns) {
        return first + (int) ((long) span * col / columns);
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        int columns = Math.min(span, getWidth());
        if (columns < 1) return;
        float bottom = getHeight() - 22 * dp, height = bottom - 28 * dp;
        int highest = data.peak(first, first + span);
        double limit = Math.max(20, highest < 0 ? 20 : data.value(highest) * 1.08);
        pen.setColor(text);
        c.drawText(selected < 0 ? stats : detail, 0, 15 * dp, pen);
        c.drawText(range, 0, getHeight() - 4 * dp, pen);
        pen.setAlpha(105);
        pen.setStrokeWidth(dp);
        c.drawLine(0, bottom, getWidth(), bottom, pen);
        float budget = bottom - (float) (height * (1000.0 / 60) / limit);
        c.drawLine(0, budget, getWidth(), budget, pen);
        c.drawText("16.7 ms", getWidth() - 47 * dp, budget - 3 * dp, pen);
        float px = 0, py = 0;
        boolean connect = false;
        pen.setStrokeWidth(1.4f * dp);
        for (int col = 0; col < columns; col++) {
            int start = boundary(col, columns), end = boundary(col + 1, columns);
            int index = data.peak(start, end);
            float x = (col + .5f) * getWidth() / columns;
            boolean gap = data.gap(start, end);
            if (gap) {
                pen.setColor(0x88ffae42);
                c.drawLine(x, bottom - height, x, bottom, pen);
            }
            if (index < 0) { connect = false; continue; }
            float y = bottom - (float) (height * data.value(index) / limit);
            pen.setColor(accent);
            if (connect && !gap) c.drawLine(px, py, x, y, pen);
            else c.drawCircle(x, y, 1.5f * dp, pen);
            if (index == selected) {
                pen.setColor(text);
                c.drawCircle(x, y, 3 * dp, pen);
            }
            px = x;
            py = y;
            connect = !gap || end == start + 1;
        }
    }
}
