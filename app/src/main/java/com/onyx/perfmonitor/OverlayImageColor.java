package com.onyx.perfmonitor;

import android.graphics.ColorFilter;
import android.graphics.ColorMatrixColorFilter;

/** Non-destructive image adjustments. No second bitmap or per-draw matrix allocation. */
final class OverlayImageColor {
    private OverlayImageColor() {}

    static float[] hueMatrix(int degrees) {
        double radians = Math.toRadians(degrees);
        float c = (float) Math.cos(radians), s = (float) Math.sin(radians);
        // Standard luminance-based hue rotation; neutral grays and alpha are unchanged.
        return new float[] {
                .213f + .787f*c - .213f*s, .715f - .715f*c - .715f*s, .072f - .072f*c + .928f*s, 0, 0,
                .213f - .213f*c + .143f*s, .715f + .285f*c + .140f*s, .072f - .072f*c - .283f*s, 0, 0,
                .213f - .213f*c - .787f*s, .715f - .715f*c + .715f*s, .072f + .928f*c + .072f*s, 0, 0,
                0, 0, 0, 1, 0
        };
    }

    /** Map luminance to the selected color, keeping shadows and highlights rather than
     * replacing all opaque pixels with a solid silhouette. A small floor also lets black icons take color. Alpha is passed through. */
    static float[] colorizeMatrix(int color) {
        float r = ((color >>> 16) & 255) / 255f;
        float g = ((color >>> 8) & 255) / 255f;
        float b = (color & 255) / 255f;
        return new float[] {
                .213f*r*.75f, .715f*r*.75f, .072f*r*.75f, 0, 63.75f*r,
                .213f*g*.75f, .715f*g*.75f, .072f*g*.75f, 0, 63.75f*g,
                .213f*b*.75f, .715f*b*.75f, .072f*b*.75f, 0, 63.75f*b,
                0, 0, 0, 1, 0
        };
    }

    static final class Cache {
        private int hue, color;
        private boolean colorize, initialized;
        private ColorFilter filter;

        ColorFilter get(int degrees, boolean recolor, int tint) {
            // Colorize replaces hue rotation; the original hue setting is retained.
            int h = recolor ? 0 : degrees;
            int rgb = recolor ? tint : 0;
            if (!initialized || hue != h || colorize != recolor || color != rgb) {
                initialized = true;
                hue = h; colorize = recolor; color = rgb;
                filter = recolor ? new ColorMatrixColorFilter(colorizeMatrix(rgb))
                        : h == 0 ? null : new ColorMatrixColorFilter(hueMatrix(h));
            }
            return filter;
        }
    }
}
