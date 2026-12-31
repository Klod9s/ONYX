package com.onyx.perfmonitor;

/** Visible samples [first, end). Gestures always use their original window to avoid rounding drift. */
final class ChartViewport {
    final int total;
    int first, count;
    private int origin, width;

    ChartViewport(int total) {
        this.total = total;
        count = total;
    }

    void begin() {
        origin = first;
        width = count;
    }

    boolean move(double fraction) {
        return set(origin - Math.round(fraction * Math.max(0, width - 1)), width);
    }

    boolean scale(double ratio, double pivot) {
        int n = (int) Math.max(Math.min(10, total), Math.min(total, Math.round(width * ratio)));
        return set(origin + Math.round((width - n) * Math.max(0, Math.min(1, pivot))), n);
    }

    boolean reset() { return set(0, total); }

    private boolean set(long start, int n) {
        int left = (int) Math.max(0, Math.min(total - n, start));
        if (left == first && count == n) return false;
        first = left;
        count = n;
        return true;
    }
}
