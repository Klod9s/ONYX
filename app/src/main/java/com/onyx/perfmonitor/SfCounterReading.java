package com.onyx.perfmonitor;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Shared legacy/direct parser. Only a selected header and counter cross Binder. */
final class SfCounterReading {
    static final String NO_MATCHING_COUNTER = "no matching layer frame counter in SurfaceFlinger dump";
    private static final Pattern FRAME_RE = Pattern.compile("frame=([0-9]+)");
    final String layer;
    final long frames;

    SfCounterReading(String layer, long frames) {
        this.layer = layer;
        this.frames = frames;
    }

    static SfCounterReading parse(String out, String pkg) {
        if (out == null || out.isEmpty() || pkg == null || pkg.isEmpty()
                || out.startsWith(ExperimentalLatencyTransport.ERROR_PREFIX)) return null;
        String[] lines = out.split("\n");


        // Prefer SurfaceView, then VRI- (ViewRootImpl), then any app layer.
        for (String type : new String[]{"SurfaceView", "VRI-", "Layer"}) {

            for (int i = 0;
                 i < lines.length - 1;
                 i++) {

                if (!lines[i].contains(type)
                        || !lines[i].contains(pkg)
                        || lines[i].contains("InputSink")
                        || lines[i].contains("leash")
                        || lines[i].contains("Bounds")) {
                    continue;
                }

                int limit = Math.min(lines.length, i + 12);
                for (int j = i + 1; j < limit; j++) {
                    if (lines[j].startsWith("Layer [")
                            || lines[j].startsWith("RequestedLayerState{")) {
                        break;
                    }
                    if (lines[j].contains("frame=")) {
                        Matcher frameMatcher = FRAME_RE.matcher(lines[j]);
                        if (frameMatcher.find()) {
                            try {
                                return new SfCounterReading(layerIdentity(lines[i]), Long.parseLong(frameMatcher.group(1)));
                            } catch (NumberFormatException ignored) {
                            }
                        }
                    }
                }
            }

        }

        return null;
    }

    private static String layerIdentity(String header) {
        String line = header.trim();
        // RequestedLayerState has mutable fields after its stable name.
        int start = line.indexOf('{');
        int end = line.indexOf(" parentId=");
        if (start >= 0 && end > start) return line.substring(start + 1, end).trim();
        return line;
    }

    String encode() {
        if (layer.isEmpty() || layer.length() > 4096 || layer.indexOf('\n') >= 0
                || layer.indexOf('\r') >= 0 || frames < 0) return "";
        return frames + "\n" + layer;
    }

    // Preserve a diagnostic reason across the compact reply boundary. The
    // ordinary decoder remains unchanged for existing callers and tests.
    static SfCounterReading decodeDirect(String raw, String pkg) throws DirectFailure {
        if (raw == null) throw new DirectFailure("null reply");
        if (raw.startsWith(ExperimentalLatencyTransport.ERROR_PREFIX)) {
            String reason = raw.substring(ExperimentalLatencyTransport.ERROR_PREFIX.length());
            // Only log short single-line helper errors, never a raw SF dump.
            if (reason.isEmpty() || reason.length() > 160
                    || reason.indexOf('\n') >= 0 || reason.indexOf('\r') >= 0)
                reason = "invalid error reply";
            throw new DirectFailure(reason);
        }
        if (raw.isEmpty()) throw new DirectFailure("empty compact reply (counter unavailable or older helper)");
        SfCounterReading reading = decode(raw, pkg);
        if (reading == null) throw new DirectFailure("malformed compact counter reply");
        return reading;
    }

    static final class DirectFailure extends Exception {
        DirectFailure(String reason) { super(reason); }
    }

    static SfCounterReading decode(String raw, String pkg) {
        if (raw == null || raw.length() > 4120) return null;
        int split = raw.indexOf('\n');
        if (split <= 0) return null;
        String layer = raw.substring(split + 1);
        if (layer.isEmpty() || !layer.contains(pkg) || layer.indexOf('\n') >= 0
                || layer.indexOf('\r') >= 0) return null;
        try {
            long frames = Long.parseLong(raw.substring(0, split));
            return frames >= 0 ? new SfCounterReading(layer, frames) : null;
        } catch (NumberFormatException ignored) { return null; }
    }
}
