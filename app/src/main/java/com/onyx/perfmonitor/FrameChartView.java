package com.onyx.perfmonitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;
import android.view.View;
import java.util.Locale;
import java.util.Collections;

/** Frame peaks mapped to the shared, estimated elapsed-time axis. */
@android.annotation.SuppressLint("ViewConstructor")
final class FrameChartView extends View implements ChartGestures.Plot {
    private final FrameChartData data;
    private final ChartScrubber scrubber;
    private float textScale = 1f;

    void setTextScale(float scale) {
        textScale = scale;
        invalidate();
    }
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int accent, text, grid, slop;
    private final float dp;
    private final ChartGestures gestures;
    private final ChartTimeline timeline;
    private int revision = -1;
    private int selected = -1, columns, cachedWidth;
    private int[] indices = new int[0];
    private boolean[] gaps = new boolean[0];
    private final String[] labels = new String[5];
    private float downX, downY, left, right;
    private boolean dragging;
    private String detail = "", start, end;
    private double limit;

    FrameChartView(Context context, FrameChartData data) {
        this(context, data, ChartTimeline.session(Collections.emptyList(), data));
    }

    FrameChartView(Context context, FrameChartData data, ChartTimeline timeline) {
        super(context);
        this.timeline = timeline;
        this.data = data;
        accent = AppColors.accent(context);
        scrubber = new ChartScrubber(context, accent);
        text = AppUiStyle.foreground(context);
        String style = AppUiStyle.selected(context);
        grid = AppUiStyle.MINIMAL.equals(style) ? AppUiStyle.minimalLine(context)
                : AppUiStyle.MATERIAL.equals(style) ? AppUiStyle.OUTLINE : Color.rgb(65, 78, 94);
        dp = getResources().getDisplayMetrics().density;
        slop = android.view.ViewConfiguration.get(context).getScaledTouchSlop();
        gestures = new ChartGestures(this, timeline);
        timeline.observe(this::windowChanged);
        setClickable(true);
        windowChanged();
    }

    @Override public void navigation(boolean enabled) {
        gestures.enable(enabled);
        dragging = false;
        removeCallbacks(hold);
        timeline.clear();
        invalidate();
    }

    private void windowChanged() {
        if (revision != timeline.revision) {
            revision = timeline.revision;
            cachedWidth = 0;
            boolean precise = timeline.end() - timeline.start() < 10;
            start = ChartTimeline.label(timeline.start(), precise);
            end = ChartTimeline.label(timeline.end(), precise);
            setContentDescription("Frametime in milliseconds, approximate time " + start + " to " + end);
        }
        invalidate();
    }

    private int boundary(int col) {
        if (col == columns) return data.lowerBound(Math.nextUp(timeline.end()));
        return data.lowerBound(timeline.at((double) col / columns));
    }

    // Cache peak indices and gap flags so inspecting a frame never rescans the recording.
    private void prepare() {
        if (cachedWidth == getWidth()) return;
        cachedWidth = getWidth();
        left = 29 * dp;
        right = getWidth() - 7 * dp;
        columns = Math.max(1, (int) (right - left));
        if (columns > indices.length) {
            indices = new int[columns];
            gaps = new boolean[columns];
        }
        limit = 1;
        int from = boundary(0);
        for (int col = 0; col < columns; col++) {
            int to = boundary(col + 1);
            indices[col] = data.peak(from, to);
            gaps[col] = from < to && data.gap(from, to);
            from = to;
            if (indices[col] >= 0) limit = Math.max(limit, data.value(indices[col]));
        }
        limit = Math.ceil(limit * 1.06 / 4) * 4;
        for (int i = 0; i <= 4; i++) labels[i] = String.valueOf((int) (limit * i / 4));
    }

    private double target(float x) {
        double fraction = (x - left) / Math.max(1, right - left);
        int col = Math.max(0, Math.min(columns - 1, (int) (fraction * columns)));
        int index = indices[col];
        return index >= 0 ? data.time(index) : timeline.at(fraction);
    }

    private final Runnable hold = this::beginInspection;

    private void beginInspection() {
        dragging = true;
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        timeline.inspect(target(downX));
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        prepare();
        if (gestures.enabled) return gestures.touch(event, left, right);
        float x = event.getX();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x;
                downY = event.getY();
                dragging = false;
                postDelayed(hold, 250);
                break;
            case MotionEvent.ACTION_MOVE:
                float dx = Math.abs(x - downX);
                if (dx > slop || Math.abs(event.getY() - downY) > slop) removeCallbacks(hold);
                if (!dragging && dx > slop && dx > Math.abs(event.getY() - downY)) {
                    dragging = true;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                }
                if (dragging) timeline.inspect(target(x));
                break;
            case MotionEvent.ACTION_UP:
                if (!dragging) timeline.tap(target(x));
                performClick();
                release();
                break;
            case MotionEvent.ACTION_CANCEL:
                release();
                break;
        }
        return true;
    }

    private void release() {
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        removeCallbacks(hold);
        if (dragging) timeline.release();
        dragging = false;
        invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(hold);
        super.onDetachedFromWindow();
    }

    @Override public boolean performClick() { super.performClick(); return true; }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        prepare();
        if (columns < 1 || right <= left) return;
        float bottom = getHeight() - 19 * dp, height = bottom - 25 * dp;
        if (height <= 0) return;
        pen.setTextSize(9 * dp);
        pen.setStrokeWidth(1.2f);
        pen.setTextAlign(Paint.Align.RIGHT);
        for (int i = 0; i <= 4; i++) {
            float y = bottom - height * i / 4;
            pen.setColor(grid);
            c.drawLine(left, y, right, y, pen);
            pen.setColor(text);
            c.drawText(labels[i], left - 4 * dp, y + 3 * dp, pen);
        }
        c.drawText(end, right, getHeight() - 5 * dp, pen);
        pen.setTextAlign(Paint.Align.LEFT);
        if (pen.measureText(start) + pen.measureText(end) + 6 * dp < right - left)
            c.drawText(start, left, getHeight() - 5 * dp, pen);

        float px = 0, py = 0;
        boolean connect = false;
        pen.setStrokeWidth(1.4f * dp);
        for (int col = 0; col < columns; col++) {
            int index = indices[col];
            float x = left + (col + .5f) * (right - left) / columns;
            if (gaps[col]) {
                pen.setColor(0x88ffae42);
                c.drawLine(x, bottom - height, x, bottom, pen);
            }
            if (index < 0) { if (gaps[col]) connect = false; continue; }
            float y = bottom - (float) (height * data.value(index) / limit);
            pen.setColor(accent);
            if (connect && !gaps[col]) c.drawLine(px, py, x, y, pen);
            else c.drawCircle(x, y, 1.5f * dp, pen);
            px = x;
            py = y;
            connect = !gaps[col] || boundary(col + 1) == boundary(col) + 1;
        }
        if (Double.isFinite(timeline.cursor)) {
            float x = left + (float) timeline.fraction(timeline.cursor) * (right - left);
            scrubber.line(c, x, bottom - height, bottom);
            int index = data.nearest(timeline.cursor);
            if (index >= 0) {
                float y = bottom - (float) (height * data.value(index) / limit);
                scrubber.dot(c, x, y, accent);
            }
            if (index != selected || detail.isEmpty()) {
                selected = index;
                detail = index < 0 ? "No frame" : String.format(Locale.US, "#%,d  ·  %.2f ms", index + 1, data.value(index));
            }
            scrubber.label(c, "≈" + ChartTimeline.label(timeline.cursor, true) + "  ·  " + detail,
                    x, left, right, bottom - height, textScale);
        }
    }
}
