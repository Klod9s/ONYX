package com.onyx.perfmonitor;

import android.graphics.Path;

/** Missing readings consume a time slot, but never become a drawable sample. */
final class GraphSegments {
    static final float GAP = -1f;
    static final int STRAIGHT = 0, QUADRATIC = 1, CUBIC = 2;
    private GraphSegments() {}

    static boolean valid(float value) {
        return Float.isFinite(value) && value > 0;
    }

    static float normalize(float value) {
        return valid(value) ? value : GAP;
    }

    // Screen coordinates can legitimately be zero or negative. Only nonfinite
    // coordinates delimit runs here.
    static int runStart(float[] y, int from, int count) {
        while (from < count && !Float.isFinite(y[from])) from++;
        return from;
    }

    static int runEnd(float[] y, int from, int count) {
        while (from < count && Float.isFinite(y[from])) from++;
        return from;
    }

    static void build(Path line, Path fill, float[] x, float[] y,
                      int count, float bottom, int curve) {
        line.rewind();
        fill.rewind();
        int start = runStart(y, 0, count);
        while (start < count) {
            int end = runEnd(y, start, count);
            line.moveTo(x[start], y[start]);
            if (end == start + 1) {
                // A tiny stroke with the existing round cap renders a lone
                // sample without connecting it across either neighbouring gap.
                line.lineTo(x[start] + 0.01f, y[start]);
            } else {
                fill.moveTo(x[start], y[start]);
                for (int i = start + 1; i < end; i++) {
                    edge(line, x, y, i, curve);
                    edge(fill, x, y, i, curve);
                }
                if (curve == QUADRATIC) {
                    line.lineTo(x[end - 1], y[end - 1]);
                    fill.lineTo(x[end - 1], y[end - 1]);
                }
                fill.lineTo(x[end - 1], bottom);
                fill.lineTo(x[start], bottom);
                fill.close();
            }
            start = runStart(y, end, count);
        }
    }

    static void guide(android.graphics.Canvas canvas, android.graphics.Paint paint,
                      float left, float bottom, float width, float height, float range) {
        if (range <= 1000f / 60f) return;
        float y = bottom - height * (1000f / 60f) / range;
        int alpha = paint.getAlpha();
        float stroke = paint.getStrokeWidth();
        paint.setAlpha(alpha / 2);
        paint.setStrokeWidth(stroke * .55f);
        canvas.drawLine(left, y, left + width, y, paint);
        paint.setAlpha(alpha);
        paint.setStrokeWidth(stroke);
    }

    static void markClipped(android.graphics.Canvas canvas, android.graphics.Paint paint,
                            java.util.List<Float> data, float[] x, int n, float range, float top) {
        int old = paint.getColor();
        float radius = Math.max(1.5f, paint.getStrokeWidth());
        for (int i = 0; i < n; i++) {
            if (GraphPathCache.valueAt(data, i) > range) {
                paint.setColor(0xffffb34d);
                canvas.drawPoint(x[i], top + radius, paint);
            }
        }
        paint.setColor(old);
    }

    private static void edge(Path path, float[] x, float[] y, int i, int curve) {
        float midX = (x[i - 1] + x[i]) / 2f;
        if (curve == QUADRATIC) {
            path.quadTo(x[i - 1], y[i - 1], midX, (y[i - 1] + y[i]) / 2f);
        } else if (curve == CUBIC) {
            path.cubicTo(midX, y[i - 1], midX, y[i], x[i], y[i]);
        } else {
            path.lineTo(x[i], y[i]);
        }
    }
}
