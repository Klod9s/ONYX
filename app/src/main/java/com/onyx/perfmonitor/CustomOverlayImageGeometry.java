package com.onyx.perfmonitor;

/** Pure geometry for image backgrounds; offsets are normalized to the available travel. */
final class CustomOverlayImageGeometry {
    private CustomOverlayImageGeometry() {}

    static void bounds(float w, float h, int iw, int ih, int fit, int scale,
                       int x, int y, float[] out) {
        bounds(w, h, iw, ih, fit, scale, x, y, 100, 100, out);
    }

    static void bounds(float w, float h, int iw, int ih, int fit, int scale,
                       int x, int y, int widthScale, int heightScale, float[] out) {
        float sx = w / Math.max(1, iw), sy = h / Math.max(1, ih);
        float zoom = Math.max(100, Math.min(400, scale)) / 100f;
        float dw, dh;
        if (fit == CustomOverlayLayout.IMAGE_FREE) {
            dw = w * CustomOverlayLayout.clamp(widthScale, CustomOverlayLayout.IMAGE_FREE_MIN,
                    CustomOverlayLayout.IMAGE_FREE_MAX) / 100f;
            dh = h * CustomOverlayLayout.clamp(heightScale, CustomOverlayLayout.IMAGE_FREE_MIN,
                    CustomOverlayLayout.IMAGE_FREE_MAX) / 100f;
        } else if (fit == CustomOverlayLayout.IMAGE_STRETCH) {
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

    /**
     * Resize from one of four corners (0 TL, 1 TR, 2 BL, 3 BR).
     * Project the drag onto the diagonal and keep the opposite corner fixed
     * as far as the selected fit mode's positioning bounds allow.
     * out = scale %, normalized x, normalized y.
     */
    static void resize(float canvasW, float canvasH, float left, float top,
                       float width, float height, int scale, int x, int y,
                       int corner, float dx, float dy, int[] out) {
        float vx = (corner & 1) == 0 ? -width : width;
        float vy = (corner & 2) == 0 ? -height : height;
        float lengthSquared = vx * vx + vy * vy;
        int next = lengthSquared < .001f ? scale :
                Math.max(100, Math.min(400, Math.round(scale *
                        (1f + (dx * vx + dy * vy) / lengthSquared))));
        if (next == scale) {
            out[0] = scale; out[1] = x; out[2] = y;
            return;
        }
        float ratio = next / (float) scale;
        float newW = width * ratio, newH = height * ratio;
        float newLeft = (corner & 1) == 0 ? left + width - newW : left;
        float newTop = (corner & 2) == 0 ? top + height - newH : top;
        out[0] = next;
        out[1] = position(newLeft, canvasW - newW, x);
        out[2] = position(newTop, canvasH - newH, y);
    }

    // Handles 0..3 are corners (TL, TR, BL, BR); 4..7 are left, right, top, bottom.
    static float handleX(int handle) {
        return handle == 4 ? 0f : handle == 5 ? 1f : handle >= 6 ? .5f : (handle & 1);
    }

    static float handleY(int handle) {
        return handle == 6 ? 0f : handle == 7 ? 1f : handle >= 4 ? .5f : ((handle & 2) >> 1);
    }

    static int freeScale(float size, float canvasSize) {
        return CustomOverlayLayout.clamp(Math.round(size * 100f / Math.max(1f, canvasSize)),
                CustomOverlayLayout.IMAGE_FREE_MIN, CustomOverlayLayout.IMAGE_FREE_MAX);
    }

    /** Independent axis resize. Preserve the opposite edge where position bounds permit.
     * out = width %, height %, normalized x, normalized y. */
    static void resizeFree(float canvasW, float canvasH, float left, float top,
                           float width, float height, int widthScale, int heightScale,
                           int x, int y, int handle, float dx, float dy, int[] out) {
        float hx = handleX(handle), hy = handleY(handle);
        int nextW = hx == .5f ? widthScale : freeScale(width + (hx == 0f ? -dx : dx), canvasW);
        int nextH = hy == .5f ? heightScale : freeScale(height + (hy == 0f ? -dy : dy), canvasH);
        float newW = canvasW * nextW / 100f, newH = canvasH * nextH / 100f;
        out[0] = nextW;
        out[1] = nextH;
        out[2] = nextW == widthScale ? x : position(hx == 0f ? left + width - newW : left,
                canvasW - newW, x);
        out[3] = nextH == heightScale ? y : position(hy == 0f ? top + height - newH : top,
                canvasH - newH, y);
    }

    /** Resize the independent frame inside the canvas, keeping the opposite edge fixed.
     * out = left, top, width, height in canvas dp. Handle -1 moves the entire frame. */
    static void resizeFrame(int canvasW, int canvasH, int left, int top,
                            int width, int height, int handle, float dx, float dy,
                            boolean snap, int[] out) {
        int right = left + width, bottom = top + height;
        if (handle < 0) {
            left = CustomOverlayLayout.clamp(frameCoordinate(left + dx, snap), 0, canvasW - width);
            top = CustomOverlayLayout.clamp(frameCoordinate(top + dy, snap), 0, canvasH - height);
            right = left + width; bottom = top + height;
        } else {
            float hx = handleX(handle), hy = handleY(handle);
            if (hx == 0f) left = CustomOverlayLayout.clamp(frameCoordinate(left + dx, snap), 0, right - 1);
            else if (hx == 1f) right = CustomOverlayLayout.clamp(frameCoordinate(right + dx, snap), left + 1, canvasW);
            if (hy == 0f) top = CustomOverlayLayout.clamp(frameCoordinate(top + dy, snap), 0, bottom - 1);
            else if (hy == 1f) bottom = CustomOverlayLayout.clamp(frameCoordinate(bottom + dy, snap), top + 1, canvasH);
        }
        out[0] = left; out[1] = top; out[2] = right - left; out[3] = bottom - top;
    }

    private static int frameCoordinate(float value, boolean snap) {
        return snap ? Math.round(value / 5f) * 5 : Math.round(value);
    }

    private static int position(float offset, float travel, int fallback) {
        if (Math.abs(travel) < .001f) return fallback;
        return Math.max(0, Math.min(1000, Math.round(offset * 1000f / travel)));
    }

    static int drag(int initial, float delta, float availableTravel) {
        if (Math.abs(availableTravel) < .001f) return initial;
        return Math.max(0, Math.min(1000, Math.round(initial + delta * 1000f / availableTravel)));
    }
}
