package com.onyx.perfmonitor;

import java.util.List;

/** Exact graph history and geometry key; all state belongs to one UI view. */
final class GraphPathCache {
    private final float[] points;
    private int count = -1;
    private float x, y, width, height, range;
    private boolean preview;
    private OverlayGraphHistory lastHistory;
    private long lastRevision;

    GraphPathCache(int capacity) { points = new float[capacity]; }

    void invalidate() { count = -1; }

    boolean changed(List<Float> history, float[] previewPoints, int n,
                    float x, float y, float width, float height, float range) {
        boolean isPreview = previewPoints != null;
        boolean changed = n != count || x != this.x || y != this.y
                || width != this.width || height != this.height
                || range != this.range || preview != isPreview;
        OverlayGraphHistory ring = !isPreview && history instanceof OverlayGraphHistory
                ? (OverlayGraphHistory) history : null;
        if (!changed && ring != null && ring == lastHistory && ring.revision() == lastRevision)
            return false;
        for (int i = 0; i < n; i++) {
            float next = isPreview ? previewPoints[i] : valueAt(history, i);
            if (points[i] != next) {
                changed = true;
                points[i] = next;
            }
        }
        lastHistory = ring;
        lastRevision = ring == null ? 0 : ring.revision();
        count = n;
        this.x = x; this.y = y; this.width = width; this.height = height;
        this.range = range; preview = isPreview;
        return changed;
    }

    static float valueAt(List<Float> history, int i) {
        return history instanceof OverlayGraphHistory
                ? ((OverlayGraphHistory) history).valueAt(i) : history.get(i);
    }
}
