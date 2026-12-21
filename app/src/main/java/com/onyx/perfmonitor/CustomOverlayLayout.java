package com.onyx.perfmonitor;

/** Fixed, density-independent layout. Values, their labels, and the graph are independent elements. */
final class CustomOverlayLayout {
    static final int FIRST_STYLE = 2, SLOT_COUNT = 5;
    static final int FPS = 0, TEMP = 1, FRAME = 2, CPU = 3, GPU = 4, RAM = 5,
            CPU_FREQ = 6, GPU_FREQ = 7, GRAPH = 8, LABEL_START = 9, ICON_START = 17, IMPORT_START = 25, IMPORT_END = 30,
            THERMAL_ICON = 30, DECOR_START = 31, BACKGROUND = 43, BATTERY_LEVEL = 44, POWER = 45, CUSTOM_FRAME = 46, RECORDING_STATUS = 47, CPU_TEMP = 48, GPU_TEMP = 49, CHARGING_STATUS = 50, SOC_TEMP = 51, CORE_USAGE_START = 52,
            CORE_FREQ_START = CORE_USAGE_START + CpuTopology.MAX_CORES,
            CORE_LABEL_START = CORE_FREQ_START + CpuTopology.MAX_CORES,
            NETWORK_LATENCY = CORE_LABEL_START + CpuTopology.MAX_CORES, BATTERY_CURRENT = NETWORK_LATENCY + 1,
            SCREEN_REFRESH_RATE = BATTERY_CURRENT + 1, SESSION_DURATION = SCREEN_REFRESH_RATE + 1,
            DISPLAY_RESOLUTION = SESSION_DURATION + 1, SURFACE_RESOLUTION = DISPLAY_RESOLUTION + 1,
            COUNT = SURFACE_RESOLUTION + 1;
    static final int DOT = 1, HORIZONTAL_LINE = 2, VERTICAL_LINE = 3;
    static final int MAX_ICON_DATA = 65536;
    static final int MAX_BACKGROUND_DATA = 393216; // Base64, at most 288 KiB compressed
    static final int IMAGE_FILL = 0, IMAGE_FIT = 1, IMAGE_STRETCH = 2, IMAGE_FREE = 3;
    static final int IMAGE_FREE_MIN = 1, IMAGE_FREE_MAX = 800;
    static final int MIN_SIDE = 24, MAX_SIDE = 600;
    static final int MIN_SCALE = 1, MAX_SCALE = 400;
    static final String[] NAMES = {"FPS value", "Temperature value", "Frame time (ms)", "CPU load",
            "GPU load", "RAM usage", "CPU frequency", "GPU frequency", "Frame-time graph",
            "Custom label 1", "Custom label 2", "Custom label 3", "Custom label 4", "Custom label 5",
            "Custom label 6", "Custom label 7", "Custom label 8",
            "FPS icon", "Temperature icon", "Frame-time icon", "CPU icon", "GPU icon",
            "RAM icon", "CPU frequency icon", "GPU frequency icon",
            "Imported icon 1", "Imported icon 2", "Imported icon 3", "Imported icon 4", "Imported icon 5",
            "Thermal status (automatic)",
            "Separator", "Separator", "Separator", "Separator", "Separator", "Separator",
            "Separator", "Separator", "Separator", "Separator", "Separator", "Separator", "Background", "Battery level", "Power consumption", "Imported frame", "Recording status", "CPU temperature", "GPU temperature", "Charging status", "SoC temperature"};
    static final String[] DEFAULT_LABELS = {"FPS", "BAT", "FT", "CPU", "GPU", "RAM", "CPU", "GPU"};
    static final String[] PREVIEW = {"120", "36.5°C", "8.3 ms", "34%", "78%", "62%",
            "2.40 GHz", "850 MHz"};
    static final int[] READING_INDEX = {0, 1, 2, 3, 4, 5, 12, 13};
    static boolean isCoreUsage(int id) { return id >= CORE_USAGE_START && id < CORE_FREQ_START; }
    static boolean isCoreFrequency(int id) { return id >= CORE_FREQ_START && id < CORE_LABEL_START; }
    static boolean isCoreLabel(int id) { return id >= CORE_LABEL_START && id < NETWORK_LATENCY; }
    static boolean isTextLabel(int id) { return isLabel(id) || isCoreLabel(id); }
    static boolean isCoreMetric(int id) { return isCoreUsage(id) || isCoreFrequency(id); }
    static int coreIndex(int id) { return id - (isCoreUsage(id) ? CORE_USAGE_START : CORE_FREQ_START); }
    static int readingIndex(int id) {
        if (isCoreMetric(id)) return (isCoreUsage(id) ? OverlayMetricsStore.CORE_USAGE_INDEX
                : OverlayMetricsStore.CORE_FREQ_INDEX) + coreIndex(id);
        return id == BATTERY_LEVEL ? OverlayMetricsStore.BATTERY_LEVEL_INDEX
                : id == BATTERY_CURRENT ? OverlayMetricsStore.BATTERY_CURRENT_INDEX
                : id == POWER ? OverlayMetricsStore.POWER_INDEX
                : id == CPU_TEMP ? OverlayMetricsStore.CPU_TEMP_INDEX
                : id == GPU_TEMP ? OverlayMetricsStore.GPU_TEMP_INDEX
                : id == SOC_TEMP ? OverlayMetricsStore.SOC_TEMP_INDEX
                : id == CHARGING_STATUS ? OverlayMetricsStore.CHARGING_STATUS_INDEX : READING_INDEX[id];
    }
    static boolean isResolution(int id) { return id == DISPLAY_RESOLUTION || id == SURFACE_RESOLUTION; }
    static String previewValue(int id) {
        if (id == DISPLAY_RESOLUTION) return "1920 × 1080";
        if (id == SURFACE_RESOLUTION) return "1280 × 720";
        if (id == SESSION_DURATION) return SessionDuration.format(754); if (id == SCREEN_REFRESH_RATE) return "120 Hz"; if (id == BATTERY_CURRENT) return "-850 mA"; if (id == NETWORK_LATENCY) return "24 ms"; if (isCoreUsage(id)) return (12 + coreIndex(id) * 7) + "%"; if (isCoreFrequency(id)) return (1200 + coreIndex(id) * 200) + " MHz"; return id == BATTERY_LEVEL ? "85%" : id == POWER ? "3.82 W" : id == CPU_TEMP ? "62.5°C" : id == GPU_TEMP ? "58.0°C" : id == SOC_TEMP ? "64.0°C" : id == CHARGING_STATUS ? "Discharging" : PREVIEW[id]; }
    static boolean isStatus(int id) { return id == RECORDING_STATUS || id == CHARGING_STATUS; }
    static final int[] MASKS = {MetricMask.FPS, MetricMask.BATTERY_TEMP,
            MetricMask.FRAME_PACING, MetricMask.CPU_USAGE, MetricMask.GPU_USAGE, MetricMask.RAM,
            MetricMask.CPU_FREQUENCY, MetricMask.GPU_FREQUENCY, MetricMask.FRAME_PACING};

    String name;
    boolean showDefaultOutline = true, recordingStatusBorder = true;
    int width = 180, height = 64;
    boolean independentInteraction;
    int touchX, touchY;

    // Workspace coordinates are bounded independently of the interaction rectangle.
    int workspaceWidth() { return independentInteraction ? MAX_SIDE : width; }
    int workspaceHeight() { return independentInteraction ? MAX_SIDE : height; }

    void enableIndependentInteraction() { independentInteraction = true; }

    void moveInteraction(int x, int y) {
        touchX = clamp(x, 0, MAX_SIDE - width);
        touchY = clamp(y, 0, MAX_SIDE - height);
    }

    static final class Bounds {
        final int left, top, right, bottom;
        Bounds(int left, int top, int right, int bottom) {
            this.left = left; this.top = top; this.right = right; this.bottom = bottom;
        }
        int width() { return right - left; }
        int height() { return bottom - top; }
    }

    Bounds visualBounds() {
        if (!independentInteraction) return new Bounds(0, 0, width, height);
        int left = touchX, top = touchY, right = touchX + width, bottom = touchY + height;
        for (Element e : elements) {
            if (!e.enabled) continue;
            left = Math.min(left, e.x); top = Math.min(top, e.y);
            right = Math.max(right, e.x + (int) Math.ceil(e.scaledWidth() - .0001f));
            bottom = Math.max(bottom, e.y + (int) Math.ceil(e.scaledHeight() - .0001f));
        }
        return new Bounds(left, top, right, bottom);
    }

    boolean needsSeparateTouch(Bounds bounds) {
        return independentInteraction && (touchX != bounds.left || touchY != bounds.top
                || width != bounds.width() || height != bounds.height());
    }
    int accentColor = 0xff45a8f5, textColor = 0xffffffff;

    void initAppearance(int accent, int text, int background, int opacity) {
        accentColor = accent; textColor = text;
        Element e = elements[BACKGROUND];
        e.enabled = true;
        e.customColor = background | 0xff000000;
        e.opacity = Math.round(clamp(opacity, 0, 100) * 255f / 100f);
        e.size = 6;
        fitBackground();
    }

    int backgroundColor() {
        Element e = elements[BACKGROUND];
        return e.enabled ? e.color(accentColor, textColor) : 0;
    }

    /** Render-time override only; never mutate the shared saved layout. */
    int backgroundColor(int overridePercent) {
        if (overridePercent < 0) return backgroundColor();
        Element e = elements[BACKGROUND];
        if (!e.enabled) return 0;
        int color = e.customColor != null ? e.customColor : e.accent ? accentColor : textColor;
        return (color & 0xffffff) | (((color >>> 24) * backgroundAlpha(overridePercent) / 255) << 24);
    }

    int backgroundAlpha(int overridePercent) {
        Element e = elements[BACKGROUND];
        if (!e.enabled) return 0;
        return overridePercent < 0 ? e.opacity : Math.round(clamp(overridePercent, 0, 100) * 255f / 100f);
    }

    int backgroundRadius() { return elements[BACKGROUND].size; }

    boolean hasBackgroundImage() {
        Element e = elements[BACKGROUND];
        return e.enabled && !e.imageData.isEmpty();
    }

    boolean importBackground(String data) {
        if (data == null || data.isEmpty() || data.length() > MAX_BACKGROUND_DATA) return false;
        Element e = elements[BACKGROUND];
        boolean wasEnabled = e.enabled;
        e.enabled = true;
        e.imageData = data;
        e.eraseMask = "";
        resetBackgroundCrop();
        if (!independentInteraction || !wasEnabled) fitBackground();
        syncBackgroundToFrame();
        return true;
    }

    boolean importFrame(String data) {
        if (data == null || data.isEmpty() || data.length() > MAX_BACKGROUND_DATA) return false;
        Element e = elements[CUSTOM_FRAME];
        if (!e.enabled) {
            e = elements[CUSTOM_FRAME] = new Element();
            e.x = touchX; e.y = touchY;
            e.width = width; e.height = height;
            e.imageFit = IMAGE_FREE;
        }
        e.imageData = data;
        e.enabled = true;
        constrain(e);
        return true;
    }

    int outlineColor(boolean recording) {
        if (!showDefaultOutline) return 0;
        if (!recordingStatusBorder) return 0x64ffffff;
        if (recording) return 0xff800020;
        // Preserve the existing idle appearance of background-free layouts.
        return elements[BACKGROUND].enabled ? 0x64ffffff : 0;
    }

    void resetBackgroundCrop() {
        Element e = elements[BACKGROUND];
        e.imageFit = IMAGE_FILL;
        e.imageScale = 100;
        e.imageWidthScale = e.imageHeightScale = 100;
        e.imageX = e.imageY = 500;
    }

    boolean hasImportedFrame() {
        Element frame = elements[CUSTOM_FRAME];
        return frame.enabled && !frame.imageData.isEmpty();
    }

    boolean backgroundFollowsFrame() {
        return elements[BACKGROUND].fitToFrame && hasImportedFrame();
    }

    void syncBackgroundToFrame() {
        if (!backgroundFollowsFrame()) return;
        Element frame = elements[CUSTOM_FRAME], back = elements[BACKGROUND];
        back.x = frame.x; back.y = frame.y;
        back.width = frame.width; back.height = frame.height;
        back.scalePercent = frame.scalePercent;
    }

    private void fitBackground() {
        Element e = elements[BACKGROUND];
        e.x = touchX; e.y = touchY;
        e.width = width; e.height = height; e.scalePercent = 100;
    }
    static final int DEFAULT_RECORDING_COLOR = 0xffef4444, DEFAULT_IDLE_COLOR = 0xff9ca3af;
    final Element[] elements = new Element[COUNT];

    static final class Element {
        boolean enabled, bold, italic, accent, icon;
        int x, y, width = 50, height = 16, size = 10, align;
        int scalePercent = 100;
        int decoration, graphRange = 50, opacity = 255;
        int recordingColor = DEFAULT_RECORDING_COLOR, idleColor = DEFAULT_IDLE_COLOR;
        boolean hideWhenIdle;
        // Hue is a non-destructive rotation; imported status images default to original colors.
        int imageHue, recordingHue, idleHue;
        boolean colorizeRecording, colorizeIdle;

        boolean statusVisible(boolean recording) { return enabled && (recording || !hideWhenIdle); }
        int statusColor(boolean recording) { return recording ? recordingColor : idleColor; }
        String prefix = "";
        float scale() { return scalePercent / 100f; }
        float scaledWidth() { return width * scale(); }
        float scaledHeight() { return height * scale(); }
        String label = "";
        Integer customColor;
        String imageData = "";
        String eraseMask = "";
        boolean fitToFrame;
        int imageFit = IMAGE_FILL, imageScale = 100, imageX = 500, imageY = 500;
        int imageWidthScale = 100, imageHeightScale = 100;

        int color(int accentColor, int textColor) {
            int color = customColor != null ? customColor : accent ? accentColor : textColor;
            return (color & 0x00ffffff) | (((color >>> 24) * opacity / 255) << 24);
        }
        Element copy() {
            Element e = new Element();
            e.enabled = enabled; e.bold = bold; e.italic = italic; e.accent = accent; e.icon = icon;
            e.x = x; e.y = y; e.width = width; e.height = height; e.size = size;
            e.align = align; e.label = label; e.scalePercent = scalePercent;
            e.customColor = customColor; e.imageData = imageData; e.eraseMask = eraseMask; e.fitToFrame = fitToFrame;
            e.recordingColor = recordingColor; e.idleColor = idleColor; e.hideWhenIdle = hideWhenIdle;
            e.imageHue = imageHue; e.recordingHue = recordingHue; e.idleHue = idleHue;
            e.colorizeRecording = colorizeRecording; e.colorizeIdle = colorizeIdle;
            e.imageFit = imageFit; e.imageScale = imageScale; e.imageX = imageX; e.imageY = imageY;
            e.imageWidthScale = imageWidthScale; e.imageHeightScale = imageHeightScale;
            e.decoration = decoration; e.graphRange = graphRange; e.opacity = opacity; e.prefix = prefix;
            return e;
        }
    }

    static boolean isLabel(int id) { return id >= LABEL_START && id < ICON_START; }
    static boolean isIcon(int id) { return id >= ICON_START && id < DECOR_START; }
    static boolean isDecoration(int id) { return id >= DECOR_START && id < BACKGROUND; }
    static boolean isRedundantIcon(int id) {
        return id == ICON_START + CPU_FREQ || id == ICON_START + GPU_FREQ;
    }

    int freeDecorationSlot() {
        for (int i = DECOR_START; i < BACKGROUND; i++) if (!elements[i].enabled) return i;
        return -1;
    }

    int addDecoration(int kind) {
        int id = freeDecorationSlot();
        if (id < 0 || kind < DOT || kind > VERTICAL_LINE) return -1;
        Element e = elements[id] = new Element();
        e.decoration = kind;
        e.width = kind == DOT ? 5 : kind == HORIZONTAL_LINE ? 32 : 3;
        e.height = kind == DOT ? 5 : kind == HORIZONTAL_LINE ? 3 : 18;
        if (kind != DOT) e.opacity = 100;
        addElement(id);
        return id;
    }

    int placeDecoration(int kind, int x, int y, int w, int h, int alpha) {
        int id = freeDecorationSlot();
        if (id < 0) return -1;
        Element e = elements[id] = new Element();
        e.decoration = kind; e.opacity = alpha;
        place(id, x, y, w, h, 10, true, false);
        return id;
    }
    static boolean isImportedIcon(int id) { return id >= IMPORT_START && id < IMPORT_END; }

    int freeLabelSlot() {
        for (int i = LABEL_START; i < ICON_START; i++) if (!elements[i].enabled) return i;
        return -1;
    }

    int addCustomLabel() {
        int id = freeLabelSlot();
        if (id < 0) return -1;
        Element label = new Element();
        label.label = "Label";
        label.width = 32;
        label.height = 14;
        elements[id] = label;
        addElement(id);
        return id;
    }

    String elementName(int id) {
        Element e = elements[id];
        if (isDecoration(id)) {
            return e.decoration == DOT ? "Dot" : e.decoration == VERTICAL_LINE ? "Vertical line" : "Horizontal line";
        }
        if (id == NETWORK_LATENCY) return "Internet latency";
        if (id == BATTERY_CURRENT) return "Battery current";
        if (id == SCREEN_REFRESH_RATE) return "Screen refresh rate";
        if (id == SESSION_DURATION) return "Session duration";
        if (id == DISPLAY_RESOLUTION) return "Display Resolution";
        if (id == SURFACE_RESOLUTION) return "Surface Resolution";
        if (isCoreLabel(id)) return "Core " + (id - CORE_LABEL_START) + " label";
        if (isCoreMetric(id)) return "Core " + coreIndex(id) + (isCoreUsage(id) ? " usage" : " frequency");
        if (!isLabel(id)) return NAMES[id];
        if (e.icon) return "Legacy icon · " + DEFAULT_LABELS[id - LABEL_START];
        return e.label.trim().isEmpty() ? NAMES[id] : "Label · " + e.label;
    }

    int freeImportSlot() {
        for (int i = IMPORT_START; i < IMPORT_END; i++) if (!elements[i].enabled) return i;
        return -1;
    }

    int importIcon(String data) {
        int id = freeImportSlot();
        if (id < 0 || data == null || data.isEmpty() || data.length() > MAX_ICON_DATA) return -1;
        Element element = new Element();
        element.width = element.height = element.size = 16;
        element.imageData = data;
        elements[id] = element;
        addElement(id);
        return id;
    }

    void removeElement(int id) {
        elements[id].enabled = false;
        if (isImportedIcon(id) || id == BACKGROUND || id == CUSTOM_FRAME || isStatus(id)) elements[id].imageData = "";
        if (id == BACKGROUND) { elements[id].eraseMask = ""; elements[id].fitToFrame = false; resetBackgroundCrop(); }
        if (id == CUSTOM_FRAME) elements[BACKGROUND].fitToFrame = false;
    }

    boolean usesIcon(int id) {
        return isIcon(id) || (isLabel(id) && elements[id].icon);
    }

    void resizeIcon(int id, int delta) {
        Element e = elements[id];
        int max = Math.min(72, Math.min(workspaceWidth(), workspaceHeight()));
        int visible = Math.min(e.size, Math.min(e.width, e.height));
        e.size = clamp(visible + delta, Math.min(5, max), max);
        e.width = Math.max(e.width, e.size);
        e.height = Math.max(e.height, e.size);
        constrain(e);
    }

    int maxScale(Element e) {
        // Integer arithmetic avoids rounding a fit limit up by one percent.
        return Math.max(MIN_SCALE, Math.min(MAX_SCALE,
                Math.min(workspaceWidth() * 100 / Math.max(1, e.width),
                        workspaceHeight() * 100 / Math.max(1, e.height))));
    }

    void scaleElement(int id, int percent) {
        Element e = elements[id];
        e.scalePercent = percent;
        constrain(e);
    }

    /** Apply a common bounded translation to a group, preserving relative positions. */
    void moveGroup(boolean[] members, int[] xs, int[] ys, int dx, int dy) {
        for (int i = 0; i < COUNT; i++) {
            Element e = elements[i];
            if (!groupMember(members, i)) continue;
            dx = Math.max(-xs[i], Math.min(dx, workspaceWidth() - xs[i] - (int) Math.ceil(e.scaledWidth() - .0001f)));
            dy = Math.max(-ys[i], Math.min(dy, workspaceHeight() - ys[i] - (int) Math.ceil(e.scaledHeight() - .0001f)));
        }
        for (int i = 0; i < COUNT; i++) {
            if (!groupMember(members, i)) continue;
            elements[i].x = xs[i] + dx;
            elements[i].y = ys[i] + dy;
        }
        syncBackgroundToFrame();
    }

    boolean groupMember(boolean[] members, int i) {
        return members != null && members[i] && elements[i].enabled
                && !(i == BACKGROUND && backgroundFollowsFrame());
    }

    int[] groupPositions(boolean horizontal) {
        int[] result = new int[COUNT];
        for (int i = 0; i < COUNT; i++) result[i] = horizontal ? elements[i].x : elements[i].y;
        return result;
    }

    int[] groupScales() {
        int[] result = new int[COUNT];
        for (int i = 0; i < COUNT; i++) result[i] = elements[i].scalePercent;
        return result;
    }

    /**
     * Editor-only baseline for a group transform. Keep the unrounded original
     * geometry across slider gestures and repeated +/- steps so small steps
     * cannot accumulate position or proportional scale rounding errors.
     */
    static final class GroupScale {
        final int anchor, left, top;
        final boolean[] included = new boolean[COUNT];
        final int[] xs = new int[COUNT], ys = new int[COUNT], scales = new int[COUNT];
        final int[] widths = new int[COUNT], heights = new int[COUNT];
        final int[] lastX = new int[COUNT], lastY = new int[COUNT], lastScale = new int[COUNT];

        GroupScale(CustomOverlayLayout layout, boolean[] members, int anchor) {
            this.anchor = anchor;
            int x = Integer.MAX_VALUE, y = Integer.MAX_VALUE;
            for (int i = 0; i < COUNT; i++) {
                if (!layout.groupMember(members, i)) continue;
                included[i] = true;
                Element e = layout.elements[i];
                xs[i] = lastX[i] = e.x;
                ys[i] = lastY[i] = e.y;
                scales[i] = lastScale[i] = e.scalePercent;
                widths[i] = e.width;
                heights[i] = e.height;
                x = Math.min(x, e.x);
                y = Math.min(y, e.y);
            }
            left = x == Integer.MAX_VALUE ? 0 : x;
            top = y == Integer.MAX_VALUE ? 0 : y;
        }

        boolean matches(CustomOverlayLayout layout, boolean[] members, int selected) {
            if (selected != anchor) return false;
            for (int i = 0; i < COUNT; i++) {
                if (included[i] != layout.groupMember(members, i)) return false;
                if (!included[i]) continue;
                Element e = layout.elements[i];
                if (e.x != lastX[i] || e.y != lastY[i] || e.scalePercent != lastScale[i]
                        || e.width != widths[i] || e.height != heights[i]) return false;
            }
            return true;
        }

        private double factor(int percent) { return percent / (double) scales[anchor]; }
        private int x(int i, double factor) { return left + (int) Math.round((xs[i] - left) * factor); }
        private int y(int i, double factor) { return top + (int) Math.round((ys[i] - top) * factor); }
        private int scale(int i, double factor) { return (int) Math.round(scales[i] * factor); }

        private boolean fits(CustomOverlayLayout layout, int percent) {
            double factor = factor(percent);
            for (int i = 0; i < COUNT; i++) {
                if (!included[i]) continue;
                int scale = scale(i, factor);
                if (scale < MIN_SCALE || scale > MAX_SCALE) return false;
                // Check the actual rounded geometry, not just ideal floating-point bounds.
                if (x(i, factor) + (widths[i] * scale + 99) / 100 > layout.workspaceWidth()
                        || y(i, factor) + (heights[i] * scale + 99) / 100 > layout.workspaceHeight()) return false;
            }
            return true;
        }
    }

    /** Scale sizes and offsets together around the group's top-left corner. */
    void scaleGroup(GroupScale group, int percent) {
        if (group == null || !group.included[group.anchor]) return;
        int minimum = MIN_SCALE;
        for (int i = 0; i < COUNT; i++) {
            if (group.included[i]) minimum = Math.max(minimum,
                    (group.scales[group.anchor] * MIN_SCALE + group.scales[i] - 1) / group.scales[i]);
        }
        int target = clamp(percent, minimum, MAX_SCALE);
        // At most 400 integer steps, editor-only. Clamp all members together.
        while (target > minimum && !group.fits(this, target)) target--;
        if (!group.fits(this, target)) return;
        double factor = group.factor(target);
        for (int i = 0; i < COUNT; i++) {
            if (!group.included[i]) continue;
            Element e = elements[i];
            e.x = group.lastX[i] = group.x(i, factor);
            e.y = group.lastY[i] = group.y(i, factor);
            e.scalePercent = group.lastScale[i] = group.scale(i, factor);
        }
        syncBackgroundToFrame();
    }

    int maxGraphDimension(boolean horizontal) {
        Element graph = elements[GRAPH];
        return Math.max(1, Math.min(MAX_SIDE,
                (horizontal ? workspaceWidth() : workspaceHeight()) * 100 / Math.max(1, graph.scalePercent)));
    }

    /** Resize one axis without changing the other axis or proportional scale. */
    void resizeGraph(boolean horizontal, int dp) {
        Element graph = elements[GRAPH];
        int size = clamp(dp, 1, maxGraphDimension(horizontal));
        if (horizontal) graph.width = size;
        else graph.height = size;
        constrain(graph);
    }

    /** Add selected metrics as individual, aligned elements. Never relocate existing ones. */
    int addCoreMetrics(boolean[] usage, boolean[] frequency) {
        int n = CpuTopology.MAX_CORES, rows = 0;
        boolean hasUsage = false, hasFrequency = false;
        boolean[] u = new boolean[n], f = new boolean[n];
        for (int i = 0; i < n; i++) {
            u[i] = i < usage.length && usage[i] && !elements[CORE_USAGE_START + i].enabled;
            f[i] = i < frequency.length && frequency[i] && !elements[CORE_FREQ_START + i].enabled;
            hasUsage |= u[i]; hasFrequency |= f[i];
            if (u[i] || f[i]) rows++;
        }
        if (rows == 0) return -1;
        int w = 28 + (hasUsage ? 48 : 0) + (hasFrequency ? 76 : 0), h = rows * 16;
        // Find room for the entire batch in the editor workspace. Existing elements
        // and imported frames remain untouched; the interaction area is independent.
        int left = -1, top = -1;
        for (int y = 0; y <= workspaceHeight() - h && top < 0; y += 2) {
            for (int x = 0; x <= workspaceWidth() - w; x += 2) {
                boolean free = true;
                for (int j = 0; j < COUNT; j++) {
                    Element e = elements[j];
                    if (!e.enabled || j == BACKGROUND || j == CUSTOM_FRAME) continue;
                    if (x < e.x + e.scaledWidth() && e.x < x + w
                            && y < e.y + e.scaledHeight() && e.y < y + h) { free = false; break; }
                }
                if (free) { left = x; top = y; break; }
            }
        }
        if (top < 0) return -1;
        int first = -1, y = top;
        for (int i = 0; i < n; i++) {
            if (!u[i] && !f[i]) continue;
            int labelId = CORE_LABEL_START + i;
            // Labels are independent objects, and an existing label is never moved.
            if (!elements[labelId].enabled) {
                boolean hasExisting = elements[CORE_USAGE_START + i].enabled || elements[CORE_FREQ_START + i].enabled;
                if (!hasExisting) {
                    elements[labelId] = new Element();
                    elements[labelId].label = "C" + i;
                    place(labelId, left, y, 28, 16, 11, true, false);
                    constrain(elements[labelId]);
                }
            }
            if (u[i]) {
                int id = CORE_USAGE_START + i;
                initCoreMetric(id, left + 28, y, 48);
                if (first < 0) first = id;
            }
            if (f[i]) {
                int id = CORE_FREQ_START + i;
                initCoreMetric(id, left + 28 + (hasUsage ? 48 : 0), y, 76);
                if (first < 0) first = id;
            }
            y += 16;
        }
        return first;
    }

    private void initCoreMetric(int id, int x, int y, int width) {
        Element e = elements[id] = new Element();
        e.prefix = "";
        place(id, x, y, width, 16, 11, true, false);
        constrain(e);
    }

    /** Enable one of the fixed element slots, preferring a vacant position. */
    void addElement(int id) {
        Element e = elements[id];
        if (e.enabled) return;
        if (id == BACKGROUND) { e.enabled = true; fitBackground(); return; }
        constrain(e);
        if (overlapsEnabled(e, id)) {
            int oldX = e.x, oldY = e.y;
            boolean found = false;
            for (int y = 0; y <= height - e.scaledHeight() && !found; y += 2) {
                for (int x = 0; x <= width - e.scaledWidth(); x += 2) {
                    e.x = x; e.y = y;
                    if (!overlapsEnabled(e, id)) { found = true; break; }
                }
            }
            if (!found) { e.x = oldX; e.y = oldY; }
        }
        e.enabled = true;
    }

    private boolean overlapsEnabled(Element e, int id) {
        for (int i = 0; i < COUNT; i++) {
            Element other = elements[i];
            if (i != BACKGROUND && i != CUSTOM_FRAME && i != id && other.enabled && e.x < other.x + other.scaledWidth()
                    && other.x < e.x + e.scaledWidth() && e.y < other.y + other.scaledHeight()
                    && other.y < e.y + e.scaledHeight()) return true;
        }
        return false;
    }

    static boolean isCustom(int style) {
        return style >= FIRST_STYLE && style < FIRST_STYLE + SLOT_COUNT;
    }

    CustomOverlayLayout(int slot) {
        name = "Layout " + (slot + 1);
        for (int i = 0; i < COUNT; i++) {
            Element e = elements[i] = new Element();
            if (isResolution(i)) {
                e.width = 112; e.height = 16; e.size = 11;
                e.prefix = i == DISPLAY_RESOLUTION ? "DISP " : "RES ";
            }
            e.x = 0; e.y = 0;
            if (isLabel(i)) e.label = DEFAULT_LABELS[i - LABEL_START];
            if (isCoreLabel(i)) e.label = "C" + (i - CORE_LABEL_START);
            if (i == NETWORK_LATENCY || i == BATTERY_CURRENT || i == SCREEN_REFRESH_RATE) { e.width = 60; e.height = 16; e.prefix = ""; }
            if (isIcon(i)) { e.width = 12; e.height = 12; e.size = 12; }
            if (i == SESSION_DURATION) { e.width = 64; e.height = 16; e.size = 11; }
            if (i == CUSTOM_FRAME) e.imageFit = IMAGE_FREE;
            if (i == RECORDING_STATUS) { e.width = e.height = 10; e.size = 10; }
            if (i == CHARGING_STATUS) { e.width = 66; e.height = 14; e.size = 10; e.recordingColor = 0xff65d6a5; }
        }
        place(FPS, 0, 0, 50, 29, 24, true, true);
        place(LABEL_START, 0, 29, 50, 12, 9, true, false);
        place(TEMP, 54, 0, 62, 18, 12, true, false);
        place(CPU, 78, 19, 38, 18, 12, true, false);
        place(GPU, 140, 19, 40, 18, 12, true, false);
        place(FRAME, 116, 0, 64, 18, 12, true, false);
        place(GRAPH, 0, 42, 180, 22, 10, true, true);
        place(LABEL_START + CPU, 54, 19, 24, 18, 9, true, false);
        place(LABEL_START + GPU, 116, 19, 24, 18, 9, true, false);
        for (int i = 0; i < COUNT; i++) constrain(elements[i]);
        initAppearance(accentColor, textColor, 0xff141920, 85);
    }

    void place(int id, int x, int y, int w, int h, int size,
                       boolean enabled, boolean accent) {
        Element e = elements[id];
        e.x = x; e.y = y; e.width = w; e.height = h; e.size = size;
        e.enabled = enabled; e.accent = accent; e.bold = id == FPS;
    }

    // Copy construction fills every slot directly, without allocating a discarded default layout.
    private CustomOverlayLayout() {}

    CustomOverlayLayout copy() {
        CustomOverlayLayout copy = new CustomOverlayLayout();
        copy.name = name; copy.width = width; copy.height = height;
        copy.independentInteraction = independentInteraction; copy.touchX = touchX; copy.touchY = touchY;
        copy.accentColor = accentColor; copy.textColor = textColor;
        copy.showDefaultOutline = showDefaultOutline; copy.recordingStatusBorder = recordingStatusBorder;
        for (int i = 0; i < COUNT; i++) copy.elements[i] = elements[i].copy();
        return copy;
    }

    boolean sameContent(CustomOverlayLayout other) {
        if (other == null || width != other.width || height != other.height
                || independentInteraction != other.independentInteraction || touchX != other.touchX || touchY != other.touchY
                || accentColor != other.accentColor || textColor != other.textColor
                || showDefaultOutline != other.showDefaultOutline || recordingStatusBorder != other.recordingStatusBorder
                || !java.util.Objects.equals(name, other.name)) return false;
        for (int i = 0; i < COUNT; i++) {
            Element a = elements[i], b = other.elements[i];
            if (a.enabled != b.enabled || a.bold != b.bold || a.italic != b.italic
                    || a.accent != b.accent || a.icon != b.icon || a.x != b.x || a.y != b.y
                    || a.width != b.width || a.height != b.height || a.size != b.size
                    || a.align != b.align || a.scalePercent != b.scalePercent
                    || a.decoration != b.decoration || a.graphRange != b.graphRange || a.opacity != b.opacity
                    || a.recordingColor != b.recordingColor || a.idleColor != b.idleColor || a.hideWhenIdle != b.hideWhenIdle
                    || a.imageHue != b.imageHue || a.recordingHue != b.recordingHue || a.idleHue != b.idleHue
                    || a.colorizeRecording != b.colorizeRecording || a.colorizeIdle != b.colorizeIdle
                    || a.imageFit != b.imageFit || a.imageScale != b.imageScale
                    || a.imageX != b.imageX || a.imageY != b.imageY
                    || a.imageWidthScale != b.imageWidthScale || a.imageHeightScale != b.imageHeightScale
                    || !java.util.Objects.equals(a.label, b.label)
                    || !java.util.Objects.equals(a.prefix, b.prefix)
                    || !java.util.Objects.equals(a.customColor, b.customColor)
                    || !java.util.Objects.equals(a.imageData, b.imageData)
                    || a.fitToFrame != b.fitToFrame || !java.util.Objects.equals(a.eraseMask, b.eraseMask)) return false;
        }
        return true;
    }

    void resize(int w, int h) {
        width = clamp(w, MIN_SIDE, MAX_SIDE);
        height = clamp(h, MIN_SIDE, MAX_SIDE);
        if (independentInteraction) {
            moveInteraction(touchX, touchY);
        } else {
            for (Element e : elements) constrain(e);
            fitBackground();
        }
    }

    void constrain(Element e) {
        // Keep the unscaled design intact even when the canvas shrinks.
        e.width = clamp(e.width, 1, MAX_SIDE);
        e.height = clamp(e.height, 1, MAX_SIDE);
        e.scalePercent = clamp(e.scalePercent, MIN_SCALE, maxScale(e));
        e.x = clamp(e.x, 0, Math.max(0, workspaceWidth() - (int) Math.ceil(e.scaledWidth() - 0.0001f)));
        e.y = clamp(e.y, 0, Math.max(0, workspaceHeight() - (int) Math.ceil(e.scaledHeight() - 0.0001f)));
        e.size = clamp(e.size, e == elements[BACKGROUND] ? 0 : 5, 72);
        e.align = clamp(e.align, 0, 2);
        e.label = clean(e.label, 40);
        e.prefix = clean(e.prefix, 12);
        e.graphRange = e.graphRange == 20 ? 20 : 50;
        e.opacity = clamp(e.opacity, 0, 255);
        e.imageHue = clamp(e.imageHue, -180, 180);
        e.recordingHue = clamp(e.recordingHue, -180, 180);
        e.idleHue = clamp(e.idleHue, -180, 180);
        if (e == elements[RECORDING_STATUS] || e == elements[CHARGING_STATUS]) {
            if (e.imageData == null || e.imageData.length() > MAX_ICON_DATA) e.imageData = "";
            e.recordingColor |= 0xff000000;
            e.idleColor |= 0xff000000;
        }
        if (e == elements[CUSTOM_FRAME]) {
            e.imageFit = clamp(e.imageFit, IMAGE_FILL, IMAGE_FREE);
            if (e.imageData == null || e.imageData.length() > MAX_BACKGROUND_DATA) e.imageData = "";
            if (e.imageData.isEmpty()) e.enabled = false;
            syncBackgroundToFrame();
        }
        if (e == elements[BACKGROUND]) {
            e.imageFit = clamp(e.imageFit, IMAGE_FILL, IMAGE_FREE);
            e.imageScale = clamp(e.imageScale, 100, 400);
            e.imageWidthScale = clamp(e.imageWidthScale, IMAGE_FREE_MIN, IMAGE_FREE_MAX);
            e.imageHeightScale = clamp(e.imageHeightScale, IMAGE_FREE_MIN, IMAGE_FREE_MAX);
            e.imageX = clamp(e.imageX, 0, 1000);
            e.imageY = clamp(e.imageY, 0, 1000);
            if (e.imageData == null || e.imageData.length() > MAX_BACKGROUND_DATA) e.imageData = "";
            syncBackgroundToFrame();
        }
    }

    static String clean(String s, int max) {
        if (s == null) return "";
        s = s.replaceAll("[\\p{Cntrl}]", "");
        return s.length() > max ? s.substring(0, max) : s;
    }

    int maskBits() {
        int bits = 0;
        for (int i = 0; i <= GRAPH; i++) if (elements[i].enabled) bits |= MASKS[i];
        if (elements[THERMAL_ICON].enabled) bits |= MetricMask.THERMAL;
        if (elements[BATTERY_LEVEL].enabled) bits |= MetricMask.BATTERY_LEVEL;
        if (elements[POWER].enabled) bits |= MetricMask.BATTERY_POWER;
        if (elements[BATTERY_CURRENT].enabled) bits |= MetricMask.BATTERY_CURRENT;
        if (elements[CPU_TEMP].enabled) bits |= MetricMask.CPU_TEMP;
        if (elements[GPU_TEMP].enabled) bits |= MetricMask.GPU_TEMP;
        if (elements[SOC_TEMP].enabled) bits |= MetricMask.SOC_TEMP;
        if (elements[CHARGING_STATUS].enabled) bits |= MetricMask.BATTERY_LEVEL;
        for (int i = 0; i < CpuTopology.MAX_CORES; i++) {
            if (elements[CORE_USAGE_START + i].enabled) bits |= MetricMask.CPU_USAGE;
            if (elements[CORE_FREQ_START + i].enabled) bits |= MetricMask.CPU_FREQUENCY;
        }
        return bits;
    }

    boolean hasVisibleElement() {
        for (int i = 0; i < COUNT; i++) if (i != BACKGROUND && elements[i].enabled) return true;
        return false;
    }

    static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, v)); }
}
