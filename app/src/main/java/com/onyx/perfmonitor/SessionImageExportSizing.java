package com.onyx.perfmonitor;

/**
 * Calculates safe bitmap dimensions for full-session PNG exports.
 * Keeps both the maximum edge length and total pixel count within limits.
 */
final class SessionImageExportSizing {
    static final int MAX_IMAGE_DIMENSION = 30000;
    static final long MAX_IMAGE_PIXELS = 20_000_000L;

    static final class Dimensions {
        final double scale;
        final int width;
        final int height;

        Dimensions(double scale, int width, int height) {
            this.scale = scale;
            this.width = width;
            this.height = height;
        }
    }

    private SessionImageExportSizing() {
    }

    /** Returns null when the source view has no measurable area. */
    static Dimensions calculate(int sourceWidth, int sourceHeight) {
        if (sourceWidth <= 0 || sourceHeight <= 0) return null;

        double scale = Math.min(1.0,
                (double) MAX_IMAGE_DIMENSION / Math.max(sourceWidth, sourceHeight));
        long sourcePixels = (long) sourceWidth * sourceHeight;
        if (sourcePixels > MAX_IMAGE_PIXELS) {
            scale = Math.min(scale,
                    Math.sqrt((double) MAX_IMAGE_PIXELS / sourcePixels));
        }

        int width = Math.max(1, (int) Math.floor(sourceWidth * scale));
        int height = Math.max(1, (int) Math.floor(sourceHeight * scale));
        return new Dimensions(scale, width, height);
    }
}
