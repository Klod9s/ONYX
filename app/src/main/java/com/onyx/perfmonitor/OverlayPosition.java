package com.onyx.perfmonitor;

/** Normalized position within the available travel of the scaled overlay. */
final class OverlayPosition {
    private static final int MAX = 10000;
    private static final int BASE = MAX + 1;
    static final int UNSET = -1;
    private OverlayPosition() {}

    static int travel(int displaySize, int scaledSize) {
        return Math.max(0, displaySize - Math.max(0, scaledSize));
    }

    static int clamp(int offset, int displaySize, int scaledSize) {
        return Math.max(0, Math.min(offset, travel(displaySize, scaledSize)));
    }

    static int pack(int x, int y, int travelX, int travelY) {
        return normalize(x, travelX) * BASE + normalize(y, travelY);
    }

    static boolean valid(int packed) {
        return packed >= 0 && packed <= MAX * BASE + MAX;
    }

    static int x(int packed, int travel) { return restore(packed / BASE, travel); }
    static int y(int packed, int travel) { return restore(packed % BASE, travel); }

    private static int normalize(int offset, int travel) {
        if (travel <= 0) return 0;
        return Math.round(Math.max(0, Math.min(offset, travel)) * (float) MAX / travel);
    }

    private static int restore(int value, int travel) {
        return Math.round(Math.max(0, travel) * (value / (float) MAX));
    }
}
