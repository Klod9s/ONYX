package com.onyx.perfmonitor;

import java.util.regex.Pattern;
import java.util.regex.Matcher;

/** Only buffer-backed, visible composition layers on the verified layer stack. */
final class DisplayComposition {
    private static final Pattern STACK = Pattern.compile("^LayerStack=(\\d+)\\s*$");
    private static final Pattern LAYER = Pattern.compile("^Layer \\[\\d+\\] (.+)$");
    private static final Pattern FRAME = Pattern.compile("\\bframe=(\\d+)\\b");
    private static final Pattern ID = Pattern.compile("\\bdisplayId (\\d+)\\b");
    private static final Pattern INFO_STACK = Pattern.compile("\\blayerStack (\\d+)\\b");
    private DisplayComposition() {}

    static int layerStack(String dump, int displayId) {
        if (dump == null || displayId < 0) return -1;
        for (String line : dump.split("\n")) {
            if (!line.contains("DisplayInfo{")) continue;
            Matcher id = ID.matcher(line), stack = INFO_STACK.matcher(line);
            if (id.find() && stack.find()) try {
                if (Integer.parseInt(id.group(1)) == displayId)
                    return Integer.parseInt(stack.group(1));
            } catch (NumberFormatException ignored) {}
        }
        return -1;
    }

    static String select(String dump, int stack) {
        if (dump == null || stack < 0) return "";
        boolean composition = false, target = false;
        String layer = "";
        StringBuilder out = new StringBuilder();
        for (String raw : dump.split("\n")) {
            String line = raw.trim();
            if (!composition) {
                if (line.equals("Composition list")) composition = true;
                continue;
            }
            if (line.equals("Input list") || line.startsWith("Layer hierarchy")
                    || line.startsWith("Display identification")) break;
            Matcher group = STACK.matcher(line);
            if (group.matches()) {
                target = Integer.toString(stack).equals(group.group(1));
                layer = "";
                continue;
            }
            if (!target) continue;
            Matcher header = LAYER.matcher(line);
            if (header.matches()) {
                layer = header.group(1).trim();
                continue;
            }
            if (!layer.isEmpty() && line.startsWith("visible reason=")) {
                Matcher frame = FRAME.matcher(line);
                if (line.contains("buffer=") && frame.find()
                        && !layer.startsWith("Background") && !layer.contains("InputSink")
                        && !layer.contains("leash") && !layer.startsWith("Bounds")) {
                    if (out.length() + layer.length() + 64 > 64 * 1024) return "";
                    out.append("Layer [0] ").append(layer).append('\n')
                            .append("frame=").append(frame.group(1)).append('\n');
                }
                layer = "";
            }
        }
        return out.toString();
    }

    static String layers(String compact) {
        if (compact == null) return "";
        StringBuilder out = new StringBuilder();
        for (String raw : compact.split("\n")) {
            Matcher m = LAYER.matcher(raw);
            if (m.matches()) out.append(m.group(1)).append('\n');
        }
        return out.toString();
    }
}
