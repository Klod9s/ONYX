package com.onyx.perfmonitor;

import java.util.List;

/** Exact visual-state guards; owned by the overlay main thread. */
final class OverlayRenderState {
    private Object strokeTarget;
    private int strokeWidth, strokeColor;

    boolean needsStroke(Object target, int width, int color) {
        return strokeTarget != target || strokeWidth != width || strokeColor != color;
    }

    void strokeApplied(Object target, int width, int color) {
        strokeTarget = target;
        strokeWidth = width;
        strokeColor = color;
    }

    /** A full constant history shifted by the same value is visually identical. */
    static boolean appendGraphPoint(List<Float> history, float value, int capacity) {
        if (capacity <= 0) return false;
        value = GraphSegments.normalize(value);
        int size = history.size();
        if (size == capacity) {
            boolean same = true;
            for (int i = 0; i < size; i++) {
                if (history.get(i) != value) {
                    same = false;
                    break;
                }
            }
            if (same) return false;
        }
        while (history.size() >= capacity) history.remove(0);
        history.add(value);
        return true;
    }
}
