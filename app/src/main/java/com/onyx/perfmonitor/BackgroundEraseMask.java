package com.onyx.perfmonitor;

import android.graphics.Path;

/** Non-destructive background cutouts in normalized coordinates. Legacy brush
 * segments remain readable; new cutouts are shape + four bounding coordinates. */
final class BackgroundEraseMask {
    static final int UNIT = 10000;
    // Signed coordinates allow a selection to extend outside the background.
    // Bound imported data and keep the polygon area calculation within long range.
    static final int MAX_COORDINATE = 100_000_000;
    static final int MAX_SEGMENTS = 1024;
    static final int SQUARE = 1, CIRCLE = 2, DIAMOND = 3, POLYGON = 4;
    static final int MAX_VERTICES = 128;
    static final int MAX_DATA = 45056;
    private BackgroundEraseMask() {}

    static int quantize(float value) {
        return Math.max(0, Math.min(UNIT, Math.round(value * UNIT)));
    }

    static int quantizeOutside(float value) {
        return Math.max(-MAX_COORDINATE, Math.min(MAX_COORDINATE, Math.round(value * UNIT)));
    }

    private static boolean validCoordinate(int n) {
        return n >= -MAX_COORDINATE && n <= MAX_COORDINATE;
    }

    static String segment(int x, int y, int nextX, int nextY, int rx, int ry) {
        return x + "," + y + "," + nextX + "," + nextY + "," + rx + "," + ry + ";";
    }

    static String shape(int type, int x1, int y1, int x2, int y2) {
        return type + "," + Math.min(x1, x2) + "," + Math.min(y1, y2) + ","
                + Math.max(x1, x2) + "," + Math.max(y1, y2) + ";";
    }

    static String polygon(int[] points, int count) {
        if (count < 3 || count > MAX_VERTICES || points.length < count * 2) return "";
        StringBuilder out = new StringBuilder("P");
        for (int i = 0; i < count * 2; i++) out.append(',').append(points[i]);
        out.append(';');
        String result = out.toString();
        return valid(result) ? result : "";
    }

    private static boolean validPolygon(String[] parts) {
        int count = (parts.length - 1) / 2;
        if (parts.length % 2 != 1 || count < 3 || count > MAX_VERTICES) return false;
        long area = 0;
        int firstX = Integer.parseInt(parts[1]), firstY = Integer.parseInt(parts[2]);
        int lastX = firstX, lastY = firstY;
        for (int i = 1; i <= count; i++) {
            int x = Integer.parseInt(parts[2*i-1]), y = Integer.parseInt(parts[2*i]);
            if (!validCoordinate(x) || !validCoordinate(y)) return false;
            if (i > 1) {
                if (x == lastX && y == lastY) return false;
                area += (long) lastX * y - (long) x * lastY;
            }
            lastX = x; lastY = y;
        }
        if (lastX == firstX && lastY == firstY) return false;
        area += (long) lastX * firstY - (long) firstX * lastY;
        return area != 0;
    }

    static boolean valid(String data) {
        if (data == null || data.length() > MAX_DATA) return false;
        if (data.isEmpty()) return true;
        if (!data.endsWith(";") || count(data) > MAX_SEGMENTS) return false;
        // Retain interior empty tokens and reject redundant trailing separators.
        String[] segments = data.substring(0, data.length() - 1).split(";", -1);
        try {
            for (String segment : segments) {
                String[] parts = segment.split(",", -1);
                if ("P".equals(parts[0])) {
                    if (!validPolygon(parts)) return false;
                    continue;
                }
                if (parts.length == 5) {
                    int type = Integer.parseInt(parts[0]);
                    if (type < SQUARE || type > DIAMOND) return false;
                    int x1 = Integer.parseInt(parts[1]), y1 = Integer.parseInt(parts[2]);
                    int x2 = Integer.parseInt(parts[3]), y2 = Integer.parseInt(parts[4]);
                    if (!validCoordinate(x1) || !validCoordinate(y1) || !validCoordinate(x2)
                            || !validCoordinate(y2) || x2 <= x1 || y2 <= y1) return false;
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
        path.setFillType(Path.FillType.WINDING);
        if (data == null || data.isEmpty() || !valid(data) || w <= 0 || h <= 0) return;
        Path cutout = new Path(), clipped = new Path(), merged = new Path();
        Path bounds = new Path();
        // Clip far-outside vertices before combining, limiting numeric error.
        bounds.addRect(left - 1, top - 1, left + w + 1, top + h + 1, Path.Direction.CW);
        for (String segment : data.split(";")) {
            String[] p = segment.split(",");
            cutout.reset();
            cutout.setFillType(Path.FillType.WINDING);
            if ("P".equals(p[0])) {
                cutout.setFillType(Path.FillType.EVEN_ODD);
                cutout.moveTo(left + Integer.parseInt(p[1]) * w / UNIT,
                        top + Integer.parseInt(p[2]) * h / UNIT);
                for (int i = 3; i < p.length; i += 2)
                    cutout.lineTo(left + Integer.parseInt(p[i]) * w / UNIT,
                            top + Integer.parseInt(p[i+1]) * h / UNIT);
                cutout.close();
            } else if (p.length == 5) {
                addShape(cutout, Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]),
                        Integer.parseInt(p[3]), Integer.parseInt(p[4]), left, top, w, h);
            } else {
                add(cutout, Integer.parseInt(p[0]), Integer.parseInt(p[1]),
                        Integer.parseInt(p[2]), Integer.parseInt(p[3]),
                        Integer.parseInt(p[4]), Integer.parseInt(p[5]), left, top, w, h);
            }
            if (!clipped.op(cutout, bounds, Path.Op.INTERSECT) || clipped.isEmpty()) continue;
            // Each selection is a union, never XOR. Do not overwrite previously
            // erased geometry if Android's path operation fails on a new selection.
            if (path.isEmpty()) path.set(clipped);
            else if (merged.op(path, clipped, Path.Op.UNION)) path.set(merged);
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
