package com.onyx.perfmonitor;

/** Pure geometry for image backgrounds; offsets are normalized to the available travel. */
final class CustomOverlayImageGeometry {
    private CustomOverlayImageGeometry() {}

    static void bounds(float w, float h, int iw, int ih, int fit, int scale,
                       int x, int y, float[] out) {
        float sx = w / Math.max(1, iw), sy = h / Math.max(1, ih);
        float zoom = Math.max(100, Math.min(400, scale)) / 100f;
        float dw, dh;
        if (fit == CustomOverlayLayout.IMAGE_STRETCH) {
            dw = w * zoom;
            dh = h * zoom;
        } else {
            float ratio = fit == CustomOverlayLayout.IMAGE_FIT ? Math.min(sx, sy) : Math.max(sx, sy);
            dw = iw * ratio * zoom;
            dh = ih * ratio * zoom;
        }
        float left = (w - dw) * Math.max(0, Math.min(1000, x)) / 1000f;
        float top = (h - dh) * Math.max(0, Math.min(1000, y)) / 1000f;
        out[0] = left; out[1] = top;
        out[2] = left + dw; out[3] = top + dh;
    }

    static int drag(int initial, float delta, float availableTravel) {
        if (Math.abs(availableTravel) < .001f) return initial;
        return Math.max(0, Math.min(1000, Math.round(initial + delta * 1000f / availableTravel)));
    }
}
