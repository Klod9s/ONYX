package com.onyx.perfmonitor;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads and writes the profile as JSON. Written by hand (a tiny parser for
 * exactly this shape) so it works in plain JVM unit tests and adds nothing to
 * the app. Unknown fields are ignored; anything malformed decodes to null.
 */
final class HardwareProfileCodec {

    private HardwareProfileCodec() {
    }

    // ---- encode ----

    static String encode(HardwarePathProfile p) {
        StringBuilder s = new StringBuilder(2048);
        s.append("{\n");
        s.append("  \"version\": ").append(p.version).append(",\n");
        s.append("  \"mode\": ").append(quote(p.mode)).append(",\n");
        s.append("  \"deviceFingerprint\": ").append(quote(p.deviceFingerprint)).append(",\n");
        s.append("  \"scannedAt\": ").append(p.scannedAt).append(",\n");
        s.append("  \"scanCompleted\": ").append(p.scanCompleted).append(",\n");

        s.append("  \"summary\": {");
        boolean firstGroup = true;
        for (Map.Entry<String, HardwarePathProfile.Counts> e : p.summaryMap().entrySet()) {
            if (!firstGroup) s.append(", ");
            firstGroup = false;
            s.append(quote(e.getKey())).append(": {\"valid\": ").append(e.getValue().valid)
                    .append(", \"pruned\": ").append(e.getValue().pruned)
                    .append(", \"inconclusive\": ").append(e.getValue().inconclusive).append('}');
        }
        s.append("},\n");

        s.append("  \"categories\": {\n");
        List<String> categories = new ArrayList<>();
        for (String metric : HardwarePathProfile.ALL_METRICS) {
            String category = categoryOf(metric);
            if (!categories.contains(category)) categories.add(category);
        }
        for (int c = 0; c < categories.size(); c++) {
            String category = categories.get(c);
            s.append("    ").append(quote(category)).append(": {\n");
            boolean firstName = true;
            for (String metric : HardwarePathProfile.ALL_METRICS) {
                if (!categoryOf(metric).equals(category)) continue;
                if (!firstName) s.append(",\n");
                firstName = false;
                s.append("      ").append(quote(nameOf(metric))).append(": [");
                List<HardwarePathProfile.Entry> entries = p.entries(metric);
                for (int i = 0; i < entries.size(); i++) {
                    HardwarePathProfile.Entry e = entries.get(i);
                    if (i > 0) s.append(", ");
                    s.append("{\"path\": ").append(quote(e.path));
                    if (!e.label.isEmpty()) s.append(", \"label\": ").append(quote(e.label));
                    if (e.slot >= 0) s.append(", \"slot\": ").append(e.slot);
                    s.append(", \"status\": ").append(quote(e.status)).append('}');
                }
                s.append(']');
            }
            s.append("\n    }").append(c + 1 < categories.size() ? ",\n" : "\n");
        }
        s.append("  }\n}\n");
        return s.toString();
    }

    static String categoryOf(String metric) {
        return metric.substring(0, metric.indexOf('.'));
    }

    static String nameOf(String metric) {
        return metric.substring(metric.indexOf('.') + 1);
    }

    private static String quote(String value) {
        StringBuilder q = new StringBuilder("\"");
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            switch (ch) {
                case '"': q.append("\\\""); break;
                case '\\': q.append("\\\\"); break;
                case '\n': q.append("\\n"); break;
                case '\r': q.append("\\r"); break;
                case '\t': q.append("\\t"); break;
                default:
                    if (ch < 0x20) q.append(String.format("\\u%04x", (int) ch));
                    else q.append(ch);
            }
        }
        return q.append('"').toString();
    }

    // ---- decode ----

    /** Returns null for anything that is not a well-formed profile. */
    static HardwarePathProfile decode(String json) {
        if (json == null) return null;
        try {
            Object root = new Parser(json).parseDocument();
            if (!(root instanceof Map)) return null;
            Map<?, ?> top = (Map<?, ?>) root;

            Number version = number(top.get("version"));
            String mode = string(top.get("mode"));
            if (version == null || mode == null) return null;
            Object completed = top.get("scanCompleted");
            boolean scanCompleted = Boolean.TRUE.equals(completed);
            Number scannedAt = number(top.get("scannedAt"));
            String fingerprint = string(top.get("deviceFingerprint"));

            Map<String, List<HardwarePathProfile.Entry>> metrics = new LinkedHashMap<>();
            Object categories = top.get("categories");
            if (!(categories instanceof Map)) return null;
            for (Map.Entry<?, ?> category : ((Map<?, ?>) categories).entrySet()) {
                if (!(category.getValue() instanceof Map)) continue;
                for (Map.Entry<?, ?> name : ((Map<?, ?>) category.getValue()).entrySet()) {
                    String metric = category.getKey() + "." + name.getKey();
                    if (!isKnownMetric(metric) || !(name.getValue() instanceof List)) continue;
                    List<HardwarePathProfile.Entry> entries = new ArrayList<>();
                    for (Object item : (List<?>) name.getValue()) {
                        if (!(item instanceof Map)) return null;
                        Map<?, ?> m = (Map<?, ?>) item;
                        String path = string(m.get("path"));
                        if (path == null) return null;
                        Number slot = number(m.get("slot"));
                        entries.add(new HardwarePathProfile.Entry(path, string(m.get("label")),
                                slot == null ? -1 : slot.intValue(), string(m.get("status"))));
                    }
                    metrics.put(metric, entries);
                }
            }

            Map<String, HardwarePathProfile.Counts> summary = new LinkedHashMap<>();
            Object rawSummary = top.get("summary");
            if (rawSummary instanceof Map) {
                for (Map.Entry<?, ?> e : ((Map<?, ?>) rawSummary).entrySet()) {
                    if (!(e.getValue() instanceof Map)) continue;
                    Map<?, ?> c = (Map<?, ?>) e.getValue();
                    summary.put(String.valueOf(e.getKey()), new HardwarePathProfile.Counts(
                            intOf(c.get("valid")), intOf(c.get("pruned")), intOf(c.get("inconclusive"))));
                }
            }
            return new HardwarePathProfile(version.intValue(), mode, fingerprint,
                    scannedAt == null ? 0 : scannedAt.longValue(), scanCompleted, metrics, summary);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean isKnownMetric(String metric) {
        for (String known : HardwarePathProfile.ALL_METRICS) {
            if (known.equals(metric)) return true;
        }
        return false;
    }

    private static int intOf(Object value) {
        Number n = number(value);
        return n == null ? 0 : n.intValue();
    }

    private static Number number(Object value) {
        return value instanceof Number ? (Number) value : null;
    }

    private static String string(Object value) {
        return value instanceof String ? (String) value : null;
    }

    /** Minimal strict JSON parser: objects, arrays, strings, numbers, booleans, null. */
    private static final class Parser {
        private final String s;
        private int i;

        Parser(String s) {
            this.s = s;
        }

        Object parseDocument() {
            skipWs();
            Object value = parseValue();
            skipWs();
            if (i != s.length()) throw new IllegalArgumentException("trailing data");
            return value;
        }

        private Object parseValue() {
            skipWs();
            if (i >= s.length()) throw new IllegalArgumentException("eof");
            char c = s.charAt(i);
            if (c == '{') return parseObject();
            if (c == '[') return parseArray();
            if (c == '"') return parseString();
            if (s.startsWith("true", i)) { i += 4; return Boolean.TRUE; }
            if (s.startsWith("false", i)) { i += 5; return Boolean.FALSE; }
            if (s.startsWith("null", i)) { i += 4; return null; }
            return parseNumber();
        }

        private Map<String, Object> parseObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            i++;
            skipWs();
            if (peek() == '}') { i++; return map; }
            while (true) {
                skipWs();
                String key = parseString();
                skipWs();
                expect(':');
                map.put(key, parseValue());
                skipWs();
                char c = next();
                if (c == '}') return map;
                if (c != ',') throw new IllegalArgumentException("object");
            }
        }

        private List<Object> parseArray() {
            List<Object> list = new ArrayList<>();
            i++;
            skipWs();
            if (peek() == ']') { i++; return list; }
            while (true) {
                list.add(parseValue());
                skipWs();
                char c = next();
                if (c == ']') return list;
                if (c != ',') throw new IllegalArgumentException("array");
            }
        }

        private String parseString() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (true) {
                if (i >= s.length()) throw new IllegalArgumentException("string");
                char c = s.charAt(i++);
                if (c == '"') return out.toString();
                if (c != '\\') { out.append(c); continue; }
                char e = next();
                switch (e) {
                    case '"': out.append('"'); break;
                    case '\\': out.append('\\'); break;
                    case '/': out.append('/'); break;
                    case 'n': out.append('\n'); break;
                    case 'r': out.append('\r'); break;
                    case 't': out.append('\t'); break;
                    case 'b': out.append('\b'); break;
                    case 'f': out.append('\f'); break;
                    case 'u':
                        if (i + 4 > s.length()) throw new IllegalArgumentException("unicode");
                        out.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                        break;
                    default: throw new IllegalArgumentException("escape");
                }
            }
        }

        private Number parseNumber() {
            int start = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            if (start == i) throw new IllegalArgumentException("value");
            String text = s.substring(start, i);
            if (text.indexOf('.') >= 0 || text.indexOf('e') >= 0 || text.indexOf('E') >= 0) {
                return Double.parseDouble(text);
            }
            return Long.parseLong(text);
        }

        private void skipWs() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }

        private char peek() {
            if (i >= s.length()) throw new IllegalArgumentException("eof");
            return s.charAt(i);
        }

        private char next() {
            if (i >= s.length()) throw new IllegalArgumentException("eof");
            return s.charAt(i++);
        }

        private void expect(char c) {
            if (next() != c) throw new IllegalArgumentException("expected " + c);
        }
    }
}
