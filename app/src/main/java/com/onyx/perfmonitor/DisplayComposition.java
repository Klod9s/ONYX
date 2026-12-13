package com.onyx.perfmonitor;

import java.util.regex.Pattern;
import java.util.regex.Matcher;

/** Only buffer-backed composition layers on the verified logical display's stack. */
final class DisplayComposition {
    private static final Pattern COMPOSITION_HEADER = Pattern.compile("Composition list(?:\\s*\\(top to bottom\\))?\\s*:?");

    private static final Pattern STACK = Pattern.compile("^LayerStack\\s*[:=]\\s*(\\d+)\\s*$");
    private static final Pattern LAYER = Pattern.compile("^Layer\\s*\\[\\d+\\]\\s+(.+)$");
    private static final Pattern FRAME = Pattern.compile("\\bframe\\s*=\\s*(\\d+)\\b");
    private static final Pattern ID = Pattern.compile("\\bdisplayId\\s*[:=]?\\s+(\\d+)\\b|\\bdisplayId[:=](\\d+)\\b");
    private static final Pattern INFO_STACK = Pattern.compile("\\blayerStack\\s*[:=]?\\s+(\\d+)\\b|\\blayerStack[:=](\\d+)\\b");
    private DisplayComposition() {}

    static int layerStack(String dump, int displayId) {
        if (dump == null || displayId < 0) return -1;
        for (String line : dump.split("\n")) {
            if (!line.contains("DisplayInfo{")) continue;
            Matcher id = ID.matcher(line), stack = INFO_STACK.matcher(line);
            if (id.find() && stack.find()) try {
                if (Integer.parseInt(id.group(1) != null ? id.group(1) : id.group(2)) == displayId)
                    return Integer.parseInt(stack.group(1) != null ? stack.group(1) : stack.group(2));
            } catch (NumberFormatException ignored) {}
        }
        return -1;
    }

    // The ordinary phone adapter is deliberately unscoped. For child counters
    // only, accept a raw composition dump if it proves a single layer stack.
    // Never assume stack 0 or combine counters from different displays.
    static String selectSingleStack(String dump) {
        if (failed(dump)) return "";
        boolean composition = false;
        int stack = -1;
        for (String raw : dump.split("\\n")) {
            String line = raw.trim();
            if (!composition) {
                if (COMPOSITION_HEADER.matcher(line).matches()) composition = true;
                continue;
            }
            if (line.startsWith("Input list") || line.startsWith("Layer hierarchy")
                    || line.startsWith("Display identification")) break;
            if (!line.startsWith("LayerStack")) continue;
            Matcher m = STACK.matcher(line);
            if (!m.matches()) return "";
            try {
                int found = Integer.parseInt(m.group(1));
                if (stack >= 0 && stack != found) return "";
                stack = found;
            } catch (NumberFormatException ignored) { return ""; }
        }
        return stack < 0 ? "" : select(dump, stack);
    }

    static String select(String dump, int stack) {
        String result = selectOrError(dump, stack);
        return failed(result) ? "" : result;
    }

    static boolean failed(String result) {
        return result == null || result.startsWith(ExperimentalLatencyTransport.ERROR_PREFIX);
    }

    static String selectOrError(String dump, int stack) {
        if (dump == null || stack < 0) return error("composition unavailable");
        if (failed(dump)) return dump;
        boolean composition = false, target = false, seen = false;
        String layer = "";
        String targetStack = Integer.toString(stack);
        StringBuilder out = new StringBuilder();
        // Walk the source without allocating an array of every SF dump line.
        // Skip unrelated sections and only run matchers on plausible headers.
        for (int start = 0; start < dump.length();) {
            int end = dump.indexOf('\n', start);
            if (end < 0) end = dump.length();
            int first = start, last = end;
            while (first < last && dump.charAt(first) <= ' ') first++;
            while (last > first && dump.charAt(last - 1) <= ' ') last--;
            start = end + 1;
            if (first == last) continue;
            if (!composition) {
                if (dump.startsWith("Composition list", first)
                        && COMPOSITION_HEADER.matcher(dump).region(first, last).matches())
                    composition = true;
                continue;
            }
            if (dump.startsWith("Input list", first) || dump.startsWith("Layer hierarchy", first)
                    || dump.startsWith("Display identification", first)) break;
            if (dump.startsWith("LayerStack", first)) {
                Matcher group = STACK.matcher(dump).region(first, last);
                target = group.matches() && targetStack.equals(group.group(1));
                seen |= target;
                layer = "";
                continue;
            }
            if (!target) continue;
            if (dump.startsWith("Layer", first)) {
                Matcher header = LAYER.matcher(dump).region(first, last);
                layer = header.matches() ? header.group(1).trim() : "";
                continue;
            }
            if (!layer.isEmpty() && dump.startsWith("visible reason", first)) {
                String detail = dump.substring(first, last);
                Matcher frame = FRAME.matcher(detail);
                if (detail.contains("buffer=") && frame.find()
                        && !layer.startsWith("Background") && !layer.contains("InputSink")
                        && !layer.contains("leash") && !layer.startsWith("Bounds")) {
                    if (out.length() + layer.length() + 64 > 64 * 1024)
                        return error("composition reply too large");
                    out.append("Layer [0] ").append(layer).append('\n')
                            .append("frame=").append(frame.group(1)).append('\n');
                }
                layer = "";
            }
        }
        if (!seen) return error("target composition stack missing");
        return out.toString();
    }

    private static String error(String reason) {
        return ExperimentalLatencyTransport.ERROR_PREFIX + reason;
    }

    static String layers(String compact) {
        if (failed(compact)) return "";
        StringBuilder out = new StringBuilder();
        for (String raw : compact.split("\n")) {
            if (!raw.startsWith("Layer")) continue;
            Matcher m = LAYER.matcher(raw);
            if (m.matches()) out.append(m.group(1)).append('\n');
        }
        return out.toString();
    }
}
