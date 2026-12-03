package com.onyx.perfmonitor;

/** Editable copies follow native Classic/Strip sizing, row pairing and divider rules. */
final class CustomOverlayPresets {
    interface Measure { int width(String text, int size); }
    private CustomOverlayPresets() {}

    static CustomOverlayLayout create(int style, int mask) {
        // Pure Java fallback for model tests. The gallery uses Android's actual bold font.
        return create(style, mask, (text, size) -> (int) Math.ceil(text.length() * size * .58));
    }

    static CustomOverlayLayout create(int style, int mask, Measure measure) {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        l.name = style == 1 ? "Strip" : "Classic";
        boolean strip = style == 1;
        boolean fps = (mask & MetricMask.FPS) != 0;
        boolean temp = (mask & MetricMask.BATTERY_TEMP) != 0;
        boolean graph = (mask & MetricMask.FRAME_PACING) != 0;
        boolean cpu = (mask & MetricMask.CPU_USAGE) != 0, gpu = (mask & MetricMask.GPU_USAGE) != 0;
        boolean cf = (mask & MetricMask.CPU_FREQUENCY) != 0, gf = (mask & MetricMask.GPU_FREQUENCY) != 0;
        boolean ram = (mask & MetricMask.RAM) != 0;
        boolean hc = cpu || cf, hg = gpu || gf, stats = hc || hg;
        int primary = strip ? 8 : 10, freq = strip ? 6 : 7;
        int slot = Math.max(measure.width("CPU 100%", primary), measure.width("GPU 100%", primary)) + 2;
        int ramW = measure.width("RAM 100%", primary) + 2;
        if (strip) slot = Math.max(slot, ramW);
        if (cf || gf) slot = Math.max(slot, Math.max(measure.width("@ 4.80 GHz", freq),
                measure.width("@ 1200 MHz", freq)) + 2);
        int tempW = measure.width("88.8°C", 10) + 14;
        boolean compact = !strip && ram && temp;
        int fpsSize = strip ? 17 : compact ? 16 : 22;
        int fpsW = measure.width("000", fpsSize);
        int fpsLabelW = measure.width("FPS", strip ? 5 : 6) + 1;
        if (strip) {
            int x = 8, y = 3;
            boolean section = false;
            if (fps) {
                value(l, CustomOverlayLayout.FPS, x, y, fpsW, 28, fpsSize, true, "");
                x += fpsW + 2;
                label(l, 0, "FPS", x, y + 1, fpsLabelW, 9, 5);
                x += fpsLabelW;
                section = true;
            }
            if (temp) {
                if (fps) x += 10;
                temp(l, x, y + 6, tempW);
                x += tempW; section = true;
            }
            if (graph) {
                if (section) x = stripDivider(l, x, y);
                graph(l, x, y, 80, 28, true);
                x += 80; section = true;
            }
            if (stats || ram) {
                if (section) x = stripDivider(l, x, y);
                if (hc) { usage(l, measure, true, cpu, cf, x, y, slot, 28, primary, freq); x += slot; }
                if (hc && hg) x = dot(l, x, y, 28, measure.width("·", 10));
                if (hg) { usage(l, measure, false, gpu, gf, x, y, slot, 28, primary, freq); x += slot; }
                if (ram) {
                    if (stats) x = dot(l, x, y, 28, measure.width("·", 10));
                    ram(l, measure, x, y, slot, 28, primary); x += slot;
                }
            }
            l.resize(Math.max(24, x + 8), 34);
        } else {
            int leftW = Math.max(Math.max(fps ? fpsW : 0, temp ? tempW : 0), ram ? ramW : 0);
            // The raised FPS label can extend past the measured number; preserve room for it.
            if (fps && !compact) leftW = Math.max(leftW, fpsW + Math.max(0, fpsLabelW - 9));
            int sepW = measure.width("|", 10) + 10;
            int statsW = (hc ? slot : 0) + (hg ? slot : 0) + (hc && hg ? sepW : 0);
            int rightW = graph ? Math.max(100, stats ? statsW : 0) : stats ? slot : 0;
            int fpsH = compact ? 24 : 38, graphH = 36, tempH = 16, ramH = 16;
            int rowH = cf || gf ? 26 : 16;
            int cpuH = cf ? 26 : 18, gpuH = gf ? 26 : 18, lineMargin = cf || gf ? 3 : 1;
            int stackH = (hc ? cpuH : 0) + (hg ? gpuH : 0) + (hc && hg ? 1 + lineMargin * 2 : 0);
            boolean leftTwo = fps && temp, rightTwo = graph && stats;
            int topH = Math.max(leftTwo ? fpsH : 0, rightTwo ? graphH : 0);
            int botH = Math.max(leftTwo ? tempH : 0, rightTwo ? rowH : 0);
            int leftSingle = fps ? fpsH : temp ? tempH : 0;
            int rightSingle = graph ? graphH : stats ? stackH : 0;
            boolean fpsRamPair = fps && ram && !temp && rightTwo;
            int leftStack = fpsRamPair ? topH + botH :
                    (fps ? fpsH : 0) + (temp ? tempH : 0) + (ram ? ramH : 0);
            int contentH = ram ? Math.max(leftStack, rightTwo ? topH + botH : rightSingle) :
                    Math.max(topH + botH, Math.max(leftTwo ? 0 : leftSingle, rightTwo ? 0 : rightSingle));
            int leftH = ram ? leftStack : contentH;
            int x = 7, y = 6 + Math.max(0, (contentH - leftH) / 2);
            if (fps) {
                int cellH = fpsRamPair || (!ram && leftTwo) ? topH : ram ? fpsH : contentH;
                int fx = x + (leftW - fpsW) / 2;
                value(l, CustomOverlayLayout.FPS, fx, y, fpsW, cellH, fpsSize, true, "");
                if (!compact) label(l, 0, "FPS", Math.max(x, fx + fpsW - 9),
                        y + Math.max(0, cellH / 2 - 19), fpsLabelW, 10, 6);
                y += cellH;
                if (temp || ram) horizontal(l, x, y - 1, leftW);
            }
            if (temp) {
                int cellH = ram ? tempH : leftTwo ? botH : contentH;
                temp(l, x + (leftW - tempW) / 2, y + Math.max(0, (cellH - 16) / 2), tempW);
                y += cellH;
                if (ram) horizontal(l, x, y - 1, leftW);
            }
            if (ram) ram(l, measure, x, y, leftW, fpsRamPair ? botH : ramH, primary);
            int rightX = x + leftW;
            if (leftW > 0 && rightW > 0) {
                l.placeDecoration(CustomOverlayLayout.VERTICAL_LINE, rightX + 6, 6, 1, Math.max(1, contentH), 45);
                rightX += 12;
            }
            int ry = 6;
            if (graph) {
                ry += rightTwo ? Math.max(0, topH - graphH) : Math.max(0, (contentH - graphH) / 2);
                graph(l, rightX, ry, rightW, graphH, false);
                if (stats) { ry = 6 + topH; horizontal(l, rightX, ry - 1, rightW); }
            }
            if (stats && graph) {
                int sx = rightX + Math.max(0, (rightW - statsW) / 2);
                if (hc) { usage(l, measure, true, cpu, cf, sx, ry, slot, botH, primary, freq); sx += slot; }
                if (hc && hg) {
                    l.placeDecoration(CustomOverlayLayout.VERTICAL_LINE, sx + sepW / 2, ry + Math.max(0, (botH - 10) / 2), 1, 10, 255);
                    sx += sepW;
                }
                if (hg) usage(l, measure, false, gpu, gf, sx, ry, slot, botH, primary, freq);
            } else if (stats) {
                ry = 6 + Math.max(0, (contentH - stackH) / 2);
                if (hc) { usage(l, measure, true, cpu, cf, rightX, ry, slot, cpuH, primary, freq); ry += cpuH; }
                if (hc && hg) { horizontal(l, rightX, ry + lineMargin, slot); ry += 1 + lineMargin * 2; }
                if (hg) usage(l, measure, false, gpu, gf, rightX, ry, slot, gpuH, primary, freq);
            }
            l.resize(Math.max(24, rightX + rightW + 7), Math.max(24, contentH + 12));
        }
        if (!l.hasVisibleElement()) l.addElement(CustomOverlayLayout.FPS);
        l.elements[CustomOverlayLayout.BACKGROUND].enabled = true;
        return l;
    }

    private static int stripDivider(CustomOverlayLayout l, int x, int y) {
        l.placeDecoration(CustomOverlayLayout.VERTICAL_LINE, x + 6, y + 5, 1, 18, 45);
        return x + 13;
    }

    private static int dot(CustomOverlayLayout l, int x, int y, int h, int w) {
        l.placeDecoration(CustomOverlayLayout.DOT, x + 4 + Math.max(0, (w - 2) / 2),
                y + (h - 2) / 2, 2, 2, 255);
        return x + w + 8;
    }

    private static void horizontal(CustomOverlayLayout l, int x, int y, int w) {
        l.placeDecoration(CustomOverlayLayout.HORIZONTAL_LINE, x, y, Math.max(1, w), 1, 45);
    }

    private static void value(CustomOverlayLayout l, int id, int x, int y, int w, int h, int size, boolean accent, String prefix) {
        l.place(id, x, y, Math.max(1, w), Math.max(1, h), size, true, accent);
        CustomOverlayLayout.Element e = l.elements[id];
        e.bold = true; e.align = 1; e.prefix = prefix;
    }

    private static void label(CustomOverlayLayout l, int slot, String text, int x, int y, int w, int h, int size) {
        int id = CustomOverlayLayout.LABEL_START + slot;
        l.elements[id].label = text;
        value(l, id, x, y, w, h, size, false, "");
    }

    private static void temp(CustomOverlayLayout l, int x, int y, int w) {
        l.place(CustomOverlayLayout.THERMAL_ICON, x, y + 3, 11, 10, 11, true, false);
        value(l, CustomOverlayLayout.TEMP, x + 12, y, w - 12, 16, 10, false, "");
    }

    private static void graph(CustomOverlayLayout l, int x, int y, int w, int h, boolean strip) {
        l.place(CustomOverlayLayout.GRAPH, x, y + (strip ? 10 : 0), w, strip ? 18 : h, 10, true, true);
        l.elements[CustomOverlayLayout.GRAPH].graphRange = strip ? 20 : 50;
        value(l, CustomOverlayLayout.FRAME, x, y, w, strip ? 12 : 14, strip ? 7 : 10, false, "");
        l.elements[CustomOverlayLayout.FRAME].align = 2;
    }

    private static void usage(CustomOverlayLayout l, Measure measure, boolean isCpu, boolean load, boolean frequency,
                              int x, int y, int w, int h, int primary, int freq) {
        int id = isCpu ? CustomOverlayLayout.CPU : CustomOverlayLayout.GPU;
        String label = isCpu ? "CPU" : "GPU";
        int size = load ? primary : 6;
        int mainH = size + 4, freqH = freq + 4;
        int top = y + Math.max(0, (h - mainH - (frequency ? freqH : 0)) / 2);
        if (load) value(l, id, x, top, w, mainH, size, false, label + " ");
        else label(l, id, label, x, top, measure.width(label, size) + 2, mainH, size);
        if (frequency) {
            int fid = isCpu ? CustomOverlayLayout.CPU_FREQ : CustomOverlayLayout.GPU_FREQ;
            value(l, fid, x, top + mainH, w, freqH, freq, false, "@ ");
            l.elements[fid].opacity = 175;
        }
    }

    private static void ram(CustomOverlayLayout l, Measure measure, int x, int y, int w, int h, int size) {
        value(l, CustomOverlayLayout.RAM, x, y, w, h, size, false, "RAM ");
    }
}
