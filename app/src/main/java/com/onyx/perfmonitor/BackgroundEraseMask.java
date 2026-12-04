package com.onyx.perfmonitor;

import android.graphics.Path;

/** Eraser strokes live in background-relative coordinates, not the source bitmap.
 * Each segment contains endpoints and elliptical brush radii in 1/10000 units.
 * Original image data is never modified. */
final class BackgroundEraseMask {
    static final int UNIT = 10000;
    static final int MAX_SEGMENTS = 1024;
    static final int MAX_DATA = 45056;
    private BackgroundEraseMask() {}

    static int quantize(float value) {
        return Math.max(0, Math.min(UNIT, Math.round(value * UNIT)));
    }

    static String segment(int x, int y, int nextX, int nextY, int rx, int ry) {
        return x + "," + y + "," + nextX + "," + nextY + "," + rx + "," + ry + ";";
    }

    static boolean valid(String data) {
        if (data == null || data.length() > MAX_DATA) return false;
        if (data.isEmpty()) return true;
        if (!data.endsWith(";")) return false;
        String[] segments = data.split(";");
        if (segments.length > MAX_SEGMENTS) return false;
        try {
            for (String segment : segments) {
                String[] parts = segment.split(",", -1);
                if (parts.length != 6) return false;
                for (int i = 0; i < 6; i++) {
                    int n = Integer.parseInt(parts[i]);
                    if (n < (i < 4 ? 0 : 1) || n > UNIT) return false;
                }
            }
        } catch (NumberFormatException ex) { return false; }
        return true;
    }

    static int count(String data) {
        int n = 0;
        for (int i = 0; i < data.length(); i++) if (data.charAt(i) == ';') n++;
        return n;
    }

    static void build(Path path, String data, float left, float top, float w, float h) {
        path.reset();
        if (data == null || data.isEmpty() || !valid(data)) return;
        for (String segment : data.split(";")) {
            String[] p = segment.split(",");
            add(path, Integer.parseInt(p[0]), Integer.parseInt(p[1]),
                    Integer.parseInt(p[2]), Integer.parseInt(p[3]),
                    Integer.parseInt(p[4]), Integer.parseInt(p[5]), left, top, w, h);
        }
    }

    static void add(Path path, int x, int y, int nextX, int nextY, int rx, int ry,
                    float left, float top, float w, float h) {
        float ax = left + x * w / UNIT, ay = top + y * h / UNIT;
        float bx = left + nextX * w / UNIT, by = top + nextY * h / UNIT;
        float radiusX = Math.max(.001f, rx * w / UNIT), radiusY = Math.max(.001f, ry * h / UNIT);
        path.addOval(ax - radiusX, ay - radiusY, ax + radiusX, ay + radiusY, Path.Direction.CW);
        if (x == nextX && y == nextY) return;
        path.addOval(bx - radiusX, by - radiusY, bx + radiusX, by + radiusY, Path.Direction.CW);
        float dx = (bx - ax) / radiusX, dy = (by - ay) / radiusY;
        float length = (float) Math.hypot(dx, dy);
        if (length <= 0) return;
        float px = -dy / length * radiusX, py = dx / length * radiusY;
        // Same winding as the oval contours, so overlapping strokes remain erased.
        path.moveTo(ax - px, ay - py);
        path.lineTo(bx - px, by - py);
        path.lineTo(bx + px, by + py);
        path.lineTo(ax + px, ay + py);
        path.close();
    }
}
