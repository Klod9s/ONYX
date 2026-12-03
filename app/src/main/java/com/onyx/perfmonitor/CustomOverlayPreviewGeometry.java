package com.onyx.perfmonitor;

/** Editor viewport only; never stored in a layout or applied to a live overlay. */
final class CustomOverlayPreviewGeometry {
    private CustomOverlayPreviewGeometry() {}
    static float clampPan(float offset, float viewport, float content) {
        float max = Math.max(0f, (content - viewport) / 2f);
        return Math.max(-max, Math.min(max, offset));
    }
}
