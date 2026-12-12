package com.onyx.perfmonitor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bounded fallback for custom SurfaceControl children of app rendering surfaces. */
final class RenderingChildLayers {
    private static final Pattern NODE = Pattern.compile(
            "^RequestedLayerState\\{(.+)#([0-9]{1,10}) parentId=([0-9]{1,10})(?: [^\\r\\n]*)?\\}$");
    private RenderingChildLayers() {}

    private static final class Node {
        final String name, id, parent;
        Node(String name, String id, String parent) {
            this.name = name; this.id = id; this.parent = parent;
        }
        String layer() { return name + "#" + id; }
    }

    static List<String> candidates(String raw, String pkg) {
        List<String> result = new ArrayList<>();
        if (raw == null || raw.length() > 512 * 1024 || pkg == null || pkg.isEmpty()) return result;
        Pattern owner = Pattern.compile("(?<![A-Za-z0-9_.])" + Pattern.quote(pkg) + "(?![A-Za-z0-9_.])");
        Map<String, Node> byId = new HashMap<>();
        List<Node> nodes = new ArrayList<>();
        for (String line : raw.split("\n")) {
            if (!line.startsWith("RequestedLayerState{")) continue;
            Matcher m = NODE.matcher(line.trim());
            if (!m.matches()) continue;
            Node node = new Node(m.group(1), m.group(2), m.group(3));
            // Some diagnostics concatenate direct and legacy copies of the same list.
            Node prior = byId.putIfAbsent(node.id, node);
            if (prior != null) {
                if (!prior.name.equals(node.name) || !prior.parent.equals(node.parent)) return result;
                continue;
            }
            nodes.add(node);
            if (nodes.size() > 8192) return result;
        }
        for (Node node : nodes) {
            // Package-qualified custom children (e.g. browser content) need
            // the same ancestry proof as anonymous scanout buffers.
            if (excluded(node.name) || node.name.contains("SurfaceView")) continue;
            // A buffer layer may have its own synthetic background child, so
            // leaf-only filtering would discard legitimate scanout surfaces.
            Node ancestor = byId.get(node.parent);
            boolean belongs = false;
            for (int depth = 0; ancestor != null && depth < 24; depth++) {
                if (excluded(ancestor.name)) break;
                if (ancestor.name.contains("SurfaceView") && owner.matcher(ancestor.name).find()) {
                    belongs = true;
                    break;
                }
                ancestor = byId.get(ancestor.parent);
            }
            if (belongs && node.layer().length() <= 512
                    && node.name.indexOf('\t') < 0 && node.name.indexOf('\r') < 0
                    && node.name.indexOf('\0') < 0 && !node.name.startsWith("-")) {
                result.add(node.layer());
                if (result.size() >= 32) break;
            }
        }
        return result;
    }

    private static boolean excluded(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.contains("cursor") || lower.contains("background")
                || lower.contains("inputsink") || lower.contains("inputsurfacecontrol")
                || lower.contains("input consumer")
                || lower.contains("leash") || lower.contains("splash")
                || lower.contains("bounds") || lower.contains("dim layer")
                || lower.contains("shadow") || lower.contains("decoration");
    }
}
