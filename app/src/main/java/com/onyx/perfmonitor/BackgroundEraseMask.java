package com.onyx.perfmonitor;

import android.graphics.Path;

/** Non-destructive background cutouts in normalized coordinates. Legacy brush
 * segments remain readable; new cutouts are shape + four bounding coordinates. */
final class BackgroundEraseMask {
    static final int UNIT = 10000;
    static final int MAX_SEGMENTS = 1024;
    static final int SQUARE = 1, CIRCLE = 2, DIAMOND = 3;
    static final int MAX_DATA = 45056;
    private BackgroundEraseMask() {}

    static int quantize(float value) {
        return Math.max(0, Math.min(UNIT, Math.round(value * UNIT)));
    }

    static String segment(int x, int y, int nextX, int nextY, int rx, int ry) {
        return x + "," + y + "," + nextX + "," + nextY + "," + rx + "," + ry + ";";
    }

    static String shape(int type, int x1, int y1, int x2, int y2) {
        return type + "," + Math.min(x1, x2) + "," + Math.min(y1, y2) + ","
                + Math.max(x1, x2) + "," + Math.max(y1, y2) + ";";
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
                if (parts.length == 5) {
                    int type = Integer.parseInt(parts[0]);
                    if (type < SQUARE || type > DIAMOND) return false;
                    int x1 = Integer.parseInt(parts[1]), y1 = Integer.parseInt(parts[2]);
                    int x2 = Integer.parseInt(parts[3]), y2 = Integer.parseInt(parts[4]);
                    if (x1 < 0 || y1 < 0 || x2 > UNIT || y2 > UNIT || x2 <= x1 || y2 <= y1) return false;
                    continue;
                }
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
            if (p.length == 5) {
                addShape(path, Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                        Integer.parseInt(p[3]), Integer.parseInt(p[4]), left, top, w, h);
                continue;
            }
            add(path, Integer.parseInt(p[0]), Integer.parseInt(p[1]),
                    Integer.parseInt(p[2]), Integer.parseInt(p[3]),
                    Integer.parseInt(p[4]), Integer.parseInt(p[5]), left, top, w, h);
        }
    }

    static void addShape(Path path, int type, int x1, int y1, int x2, int y2,
                         float left, float top, float w, float h) {
        float l = left + Math.min(x1, x2) * w / UNIT;
        float t = top + Math.min(y1, y2) * h / UNIT;
        float r = left + Math.max(x1, x2) * w / UNIT;
        float b = top + Math.max(y1, y2) * h / UNIT;
        if (l >= r || t >= b) return;
        if (type == CIRCLE) path.addOval(l, t, r, b, Path.Direction.CW);
        else if (type == DIAMOND) {
            path.moveTo((l + r) / 2f, t);
            path.lineTo(r, (t + b) / 2f);
            path.lineTo((l + r) / 2f, b);
            path.lineTo(l, (t + b) / 2f);
            path.close();
        } else if (type == SQUARE) path.addRect(l, t, r, b, Path.Direction.CW);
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
