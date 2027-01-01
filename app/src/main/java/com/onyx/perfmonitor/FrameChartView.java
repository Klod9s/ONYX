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
    private final ChartRedraw redraw = new ChartRedraw(this);
    private int cachedHeight;
    private float[] lines = new float[0], dots = new float[0], gapLines = new float[0];
    private int lineSize, dotSize, gapSize;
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
        redraw.run();
    }

    private int boundary(int col) {
        if (col == columns) return data.lowerBound(Math.nextUp(timeline.end()));
        return data.lowerBound(timeline.at((double) col / columns));
    }

    // Cache peak indices and gap flags so inspecting a frame never rescans the recording.
    private void prepare() {
        if (cachedWidth == getWidth() && cachedHeight == getHeight()) return;
        cachedHeight = getHeight();
        cachedWidth = getWidth();
        left = 29 * dp;
        right = getWidth() - 7 * dp;
        // A moving window keeps the highest peak per screen dp. Rebuild per pixel on release.
        float step = timeline.navigating ? Math.max(2f, dp) : 1f;
        columns = Math.max(1, (int) ((right - left) / step));
        if (columns > indices.length) {
            indices = new int[columns];
            lines = new float[4 * columns];
            gapLines = new float[4 * columns];
            dots = new float[2 * columns];
        }
        limit = 1;
        float bottom = getHeight() - 19 * dp, height = bottom - 25 * dp;
        gapSize = lineSize = dotSize = 0;
        int from = boundary(0);
        for (int col = 0; col < columns; col++) {
            int to = boundary(col + 1);
            indices[col] = data.peak(from, to);
            if (to > from && data.gap(from, to)) {
                float x = left + (col + .5f) * (right - left) / columns;
                gapLines[gapSize++] = x;
                gapLines[gapSize++] = bottom - height;
                gapLines[gapSize++] = x;
                gapLines[gapSize++] = bottom;
            }
            from = to;
            if (indices[col] >= 0) limit = Math.max(limit, data.value(indices[col]));
        }
        limit = Math.ceil(limit * 1.06 / 4) * 4;
        float px = 0, py = 0;
        int previous = -1;
        for (int col = 0; col < columns; col++) {
            int index = indices[col];
            if (index < 0) continue;
            float x = left + (col + .5f) * (right - left) / columns;
            float y = bottom - (float) (height * data.value(index) / limit);
            if (previous >= 0 && !data.gap(previous + 1, index + 1)) {
                lines[lineSize++] = px;
                lines[lineSize++] = py;
                lines[lineSize++] = x;
                lines[lineSize++] = y;
            } else {
                dots[dotSize++] = x;
                dots[dotSize++] = y;
            }
            previous = index;
            px = x;
            py = y;
        }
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
        timeline.inspect(this, target(downX));
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (gestures.enabled) return gestures.touch(event, 29 * dp, getWidth() - 7 * dp);
        prepare();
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
                if (dragging) timeline.inspect(this, target(x));
                break;
            case MotionEvent.ACTION_UP:
                if (!dragging) timeline.tap(this, target(x));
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

        pen.setStrokeWidth(1.4f * dp);
        pen.setColor(0x88ffae42);
        if (gapSize > 0) c.drawLines(gapLines, 0, gapSize, pen);
        pen.setColor(accent);
        if (lineSize > 0) c.drawLines(lines, 0, lineSize, pen);
        if (dotSize > 0) {
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeWidth(3 * dp);
            c.drawPoints(dots, 0, dotSize, pen);
            pen.setStrokeCap(Paint.Cap.BUTT);
        }
        if (Double.isFinite(timeline.cursor)) {
            float x = left + (float) timeline.fraction(timeline.cursor) * (right - left);
            scrubber.line(c, x, bottom - height, bottom);
            int index = data.nearest(timeline.cursor);
            if (index >= 0) {
                float y = bottom - (float) (height * data.value(index) / limit);
                scrubber.dot(c, x, y, accent);
            }
            if (!timeline.showsLabel(this)) return;
            if (index != selected || detail.isEmpty()) {
                selected = index;
                detail = index < 0 ? "No frame" : String.format(Locale.US, "%.2f ms", data.value(index));
            }
            scrubber.label(c, ChartTimeline.label(timeline.cursor, true) + "  ·  " + detail,
                    x, left, right, bottom - height, textScale);
        }
    }
}
