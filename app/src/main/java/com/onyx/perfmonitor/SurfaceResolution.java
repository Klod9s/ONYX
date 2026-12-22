package com.onyx.perfmonitor;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/** Read only the Winscope fields we need. Unknown schemas and ambiguous layers fail closed. */
final class SurfaceResolution {
    static final String NA = "N/A";
    static final int LIMIT = 1024 * 1024;
    // Some Android versions prepend the view's hexadecimal identity hash.
    private static final Pattern HASHED_SURFACE = Pattern.compile("[0-9a-fA-F]{1,8} SurfaceView");
    private SurfaceResolution() {}

    static String size(int width, int height) {
        return width > 1 && height > 1 && width <= 32768 && height <= 32768
                ? width + " × " + height : NA;
    }

    // Layer names from --list usually end in the same sequence ID as LayerProto.id.
    static int layerId(String layer) {
        if (layer == null || !layer.contains("SurfaceView")) return -1;
        int separator = layer.lastIndexOf('#');
        if (separator < 0) return -1;
        try { return Math.max(-1, Integer.parseInt(layer.substring(separator + 1))); }
        catch (NumberFormatException ignored) { return -1; }
    }

    private static boolean gameSurface(String name, String pkg) {
        if (!name.startsWith("SurfaceView") && !HASHED_SURFACE.matcher(name).lookingAt()) return false;
        int start = name.indexOf(pkg, "SurfaceView".length());
        if (start <= "SurfaceView".length() || " [(:".indexOf(name.charAt(start - 1)) < 0) return false;
        int end = start + pkg.length();
        if (end >= name.length() || "/])".indexOf(name.charAt(end)) < 0) return false;
        String lower = name.toLowerCase(Locale.ROOT);
        return !lower.contains("background") && !lower.contains("leash")
                && !lower.contains("splash") && !lower.contains("overlay")
                && !lower.contains("inputsink") && !lower.contains("bounds")
                && !lower.contains("cursor") && !lower.contains("dim layer");
    }

    // LayersTraceFileProto.entry -> LayersSnapshotProto.layers -> LayersProto.layers.
    // Do not use crop, destination frame, window bounds, stride or display size.
    static String read(byte[] bytes, int stack, String pkg, int preferredId) {
        if (bytes == null || bytes.length > LIMIT || stack < 0 || pkg == null || pkg.isEmpty()
                || "com.android.systemui".equals(pkg) || "com.onyx.perfmonitor".equals(pkg)) return NA;
        try {
            Wire file = new Wire(bytes, 0, bytes.length);
            Wire snapshot = file.single(2);
            if (snapshot == null) return NA;
            Wire layers = snapshot.single(3);
            if (layers == null) return NA;
            String found = null;
            int count = 0;
            while (layers.next()) {
                if (layers.field != 1) continue;
                if (++count > 4096) return NA;
                Wire layer = layers.message();
                int id = -1, layerStack = -1, flags = 0;
                Wire buffer = null, region = null, name = null;
                while (layer.next()) {
                    switch (layer.field) {
                        case 1: id = layer.number(); break;
                        case 2: name = layer.message(); break;
                        case 7: region = layer.message(); break;
                        case 9: layerStack = layer.number(); break;
                        case 22: flags = layer.number(); break;
                        case 27: buffer = layer.message(); break;
                    }
                }
                if (layerStack != stack || (flags & 1) != 0 || id < 0
                        || (preferredId >= 0 && preferredId != id)
                        || name == null || buffer == null || region == null
                        || !gameSurface(name.text(), pkg) || !visible(region)) continue;
                if (found != null) return NA;
                int width = 0, height = 0;
                while (buffer.next()) {
                    if (buffer.field == 1) width = buffer.number();
                    if (buffer.field == 2) height = buffer.number();
                }
                found = size(width, height);
            }
            return found == null ? NA : found;
        } catch (IllegalArgumentException malformed) {
            return NA;
        }
    }

    private static boolean visible(Wire region) {
        while (region.next()) {
            if (region.field != 2) continue;
            Wire rect = region.message();
            int left = 0, top = 0, right = 0, bottom = 0;
            while (rect.next()) {
                switch (rect.field) {
                    case 1: left = rect.number(); break;
                    case 2: top = rect.number(); break;
                    case 3: right = rect.number(); break;
                    case 4: bottom = rect.number(); break;
                }
            }
            if (right > left && bottom > top) return true;
        }
        return false;
    }

    /** Fixed-depth protobuf cursor over bounded slices. No reflection or recursive decoding. */
    private static final class Wire {
        final byte[] bytes;
        final int end;
        int pos, field, kind, start;
        long value;

        Wire(byte[] bytes, int pos, int end) { this.bytes = bytes; this.pos = pos; this.end = end; }
        long varint() {
            long result = 0;
            for (int shift = 0; shift <= 63; shift += 7) {
                if (pos >= end) throw new IllegalArgumentException();
                int b = bytes[pos++] & 255;
                if (shift == 63 && b > 1) throw new IllegalArgumentException();
                result |= (long)(b & 127) << shift;
                if (b < 128) return result;
            }
            throw new IllegalArgumentException();
        }
        boolean next() {
            if (pos == end) return false;
            long tag = varint();
            if (tag < 8 || tag > 0xffffffffL) throw new IllegalArgumentException();
            field = (int)(tag >>> 3);
            kind = (int)tag & 7;
            long length;
            switch (kind) {
                case 0: value = varint(); return true;
                case 1: length = 8; break;
                case 2: length = varint(); break;
                case 5: length = 4; break;
                default: throw new IllegalArgumentException();
            }
            if (length < 0 || length > end - pos) throw new IllegalArgumentException();
            start = pos;
            pos += (int)length;
            return true;
        }
        int number() {
            if (kind != 0 || value < Integer.MIN_VALUE || value > 0xffffffffL)
                throw new IllegalArgumentException();
            return (int)value;
        }
        Wire message() {
            if (kind != 2) throw new IllegalArgumentException();
            return new Wire(bytes, start, pos);
        }
        Wire single(int key) {
            Wire result = null;
            while (next()) if (field == key) {
                if (result != null) throw new IllegalArgumentException();
                result = message();
            }
            return result;
        }
        String text() {
            if (end - pos > 4096) return "";
            return new String(bytes, pos, end - pos, StandardCharsets.UTF_8);
        }
    }
}
