package com.onyx.perfmonitor;

/** Editable fixed-coordinate versions of the built-in layouts, using enabled metrics. */
final class CustomOverlayPresets {
    private CustomOverlayPresets() {}

    static CustomOverlayLayout create(int style, int mask) {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        l.name = style == 1 ? "Strip" : "Classic";
        boolean fps = (mask & MetricMask.FPS) != 0;
        boolean temp = (mask & MetricMask.BATTERY_TEMP) != 0;
        boolean graph = (mask & MetricMask.FRAME_PACING) != 0;
        boolean cpu = (mask & MetricMask.CPU_USAGE) != 0, gpu = (mask & MetricMask.GPU_USAGE) != 0;
        boolean cf = (mask & MetricMask.CPU_FREQUENCY) != 0, gf = (mask & MetricMask.GPU_FREQUENCY) != 0;
        boolean ram = (mask & MetricMask.RAM) != 0;
        if (style == 1) {
            int x = 0;
            l.width = 600; l.height = 28;
            if (fps) {
                l.place(CustomOverlayLayout.FPS, x, 1, 35, 26, 17, true, true);
                label(l, 0, "FPS", x + 35, 1, 15, 10, 6);
                x += 53;
            }
            if (temp) { temp(l, x, 5); x += 58; }
            if (graph) { graph(l, x, 0, 80, 28); x += 84; }
            if (cpu || cf) { usage(l, true, cpu, cf, x, 0); x += 55; }
            if (gpu || gf) { usage(l, false, gpu, gf, x, 0); x += 55; }
            if (ram) { ram(l, x, 7); x += 55; }
            l.resize(Math.max(24, x), 28);
        } else {
            int left = fps || temp || ram ? 60 : 0;
            int right = graph || cpu || gpu || cf || gf ? 112 : 0;
            l.width = Math.max(24, left + right); l.height = 70;
            int y = 0;
            if (fps) {
                l.place(CustomOverlayLayout.FPS, 2, y, 46, 28, 22, true, true);
                label(l, 0, "FPS", 45, y, 15, 10, 6);
                y += 28;
            }
            if (ram) { ram(l, 2, y); y += 14; }
            if (temp) { temp(l, 1, y); y += 16; }
            int ry = 0;
            if (graph) { graph(l, left, 0, 110, 36); ry = 36; }
            if (cpu || cf) usage(l, true, cpu, cf, left, ry);
            if (gpu || gf) usage(l, false, gpu, gf, left + (cpu || cf ? 55 : 0), ry);
            if (cpu || cf || gpu || gf) ry += 28;
            l.resize(Math.max(24, left + right), Math.max(24, Math.max(y, ry)));
        }
        if (!l.hasVisibleElement()) l.addElement(CustomOverlayLayout.FPS);
        return l;
    }

    private static void label(CustomOverlayLayout l, int slot, String text, int x, int y, int w, int h, int size) {
        int id = CustomOverlayLayout.LABEL_START + slot;
        l.elements[id].label = text;
        l.place(id, x, y, w, h, size, true, false);
    }

    private static void temp(CustomOverlayLayout l, int x, int y) {
        l.place(CustomOverlayLayout.THERMAL_ICON, x, y + 1, 11, 11, 11, true, false);
        l.place(CustomOverlayLayout.TEMP, x + 12, y, 44, 15, 10, true, false);
    }

    private static void graph(CustomOverlayLayout l, int x, int y, int w, int h) {
        l.place(CustomOverlayLayout.FRAME, x + w - 45, y, 45, 12, 8, true, false);
        l.elements[CustomOverlayLayout.FRAME].align = 2;
        l.place(CustomOverlayLayout.GRAPH, x, y + 12, w, h - 12, 10, true, true);
    }

    private static void usage(CustomOverlayLayout l, boolean isCpu, boolean showUsage, boolean showFreq, int x, int y) {
        int id = isCpu ? CustomOverlayLayout.CPU : CustomOverlayLayout.GPU;
        label(l, id, isCpu ? "CPU" : "GPU", x, y + 2, 20, 12, 8);
        if (showUsage) l.place(id, x + 20, y + 1, 32, 14, 9, true, false);
        if (showFreq) l.place(isCpu ? CustomOverlayLayout.CPU_FREQ : CustomOverlayLayout.GPU_FREQ,
                x, y + 14, 53, 13, 7, true, false);
    }

    private static void ram(CustomOverlayLayout l, int x, int y) {
        label(l, CustomOverlayLayout.RAM, "RAM", x, y, 22, 13, 8);
        l.place(CustomOverlayLayout.RAM, x + 22, y, 33, 13, 9, true, false);
    }
}
