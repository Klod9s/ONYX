package com.onyx.perfmonitor;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

/** Explicit, read-only probe. Separate from live FPS state and transport caches. */
public final class FpsDiagnostics {
    private static final int REPORT_LIMIT = 100 * 1024;
    private static final int DUMP_LIMIT = 2 * 1024 * 1024;
    private FpsDiagnostics() {}

    // Standalone root app_process entry point; no live helper is reused.
    public static void main(String[] args) {
        try {
            if (args.length != 1) return;
            System.out.print(collect(Integer.parseInt(args[0])));
        } catch (Exception | LinkageError error) {
            System.out.println("Root diagnostic failed: " + error.getClass().getSimpleName());
        }
    }

    private static String shell(String... command) {
        return ShizukuShellService.run(command, 3, DUMP_LIMIT);
    }

    private static void section(StringBuilder out, String title, String value, int max) {
        out.append("\n--- ").append(title).append(" ---\n");
        if (value == null || value.isEmpty()) out.append("(empty, unavailable or timed out)\n");
        else {
            out.append(value, 0, Math.min(value.length(), max)).append('\n');
            if (value.length() > max) out.append("[excerpt truncated]\n");
        }
    }

    private static String counter(String raw, String pkg) {
        SfCounterReading c = SfCounterReading.parse(raw, pkg);
        return c == null ? "No matching frame counter" : c.encode();
    }

    /** Prefer actual scoped layers, then label global candidates as unverified. */
    static List<String> candidates(String scoped, String global, String pkg) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        if (pkg == null || !pkg.matches("[A-Za-z0-9_.]+")) return new ArrayList<>();
        for (String list : new String[]{scoped, global}) {
            if (list == null) continue;
            for (String type : new String[]{"SurfaceView", "VRI-", "/"}) {
                for (String raw : list.split("\n")) {
                    String layer = raw.trim();
                    if (!layer.contains(pkg) || !layer.contains(type)
                            || layer.contains("InputSink") || layer.contains("leash")
                            || layer.contains("Bounds") || !SurfaceFlingerBinderDump.safeLayer(layer)) continue;
                    result.add(layer);
                    if (result.size() >= 3) return new ArrayList<>(result);
                }
            }
        }
        return new ArrayList<>(result);
    }

    static String matchingLines(String raw, String pkg, int limit) {
        if (raw == null || pkg == null || pkg.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (String line : raw.split("\n")) {
            if (!line.contains(pkg)) continue;
            if (out.length() + line.length() + 1 > limit) break;
            out.append(line).append('\n');
        }
        return out.toString();
    }

    private static String compositionExcerpt(String raw, int stack) {
        if (raw == null || raw.isEmpty()) return "";
        int start = raw.indexOf("Composition list");
        if (start < 0) return "Composition list header missing.\n" + raw.substring(0, Math.min(5000, raw.length()));
        int end = raw.indexOf("Input list", start);
        if (end < 0) end = Math.min(raw.length(), start + 16000);
        String part = raw.substring(start, Math.min(end, raw.length()));
        // If the expected stack header exists, include it and the surrounding format.
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "(?m)^\\s*LayerStack\\s*[:=]\\s*" + stack + "\\s*$").matcher(part);
        if (stack >= 0 && m.find()) return part.substring(Math.max(0, m.start() - 400),
                Math.min(part.length(), m.start() + 12000));
        return part.substring(0, Math.min(part.length(), 12000));
    }

    private static String latencySummary(String raw) {
        if (raw == null || raw.trim().isEmpty()) return "unavailable";
        if (raw.startsWith(ExperimentalLatencyTransport.ERROR_PREFIX)) return raw;
        String[] lines = raw.trim().split("\n");
        long first = Long.MAX_VALUE, last = 0;
        int valid = 0;
        for (int i = 1; i < lines.length; i++) {
            String[] fields = lines[i].trim().split("\\s+");
            if (fields.length != 3) continue;
            try {
                long present = Long.parseLong(fields[1]);
                if (present > 0 && present != Long.MAX_VALUE) {
                    valid++; first = Math.min(first, present); last = Math.max(last, present);
                }
            } catch (NumberFormatException ignored) {}
        }
        return "refresh period/header=" + lines[0] + ", valid presentation rows=" + valid
                + ", newest present ns=" + last
                + (last > first && valid > 1 ? ", history estimate FPS="
                    + String.format(Locale.US, "%.2f", (valid - 1) * 1e9 / (last - first)) : "");
    }

    static String collect(int displayId) {
        if (displayId < 0) return "Invalid logical display ID";
        StringBuilder out = new StringBuilder("ONYX FPS DIAGNOSTICS\nLogical display ID: ").append(displayId)
                .append("\nPrivileged uid: ").append(android.os.Process.myUid())
                .append("\nRead-only snapshots; no TimeStats enable/clear and no global FPS attributed to DeX.\n");
        try {
            SurfaceFlingerBinderDump direct = new SurfaceFlingerBinderDump();
            String display = shell("dumpsys", "display");
            int stack = DisplayComposition.layerStack(display, displayId);
            out.append("Parsed layer stack: ").append(stack).append('\n');
            section(out, "DisplayInfo lines", matchingLines(display, "DisplayInfo{", 12000), 12000);
            String window = shell("sh", "-c", ForegroundDumpParser.DISPLAY_DUMP_COMMAND);
            String task = new StructuredForegroundQuery().readDisplayPackage(displayId, null, false, false, true);
            String binder = new ForegroundBinderDump(true).readPackage(displayId);
            String legacy = ForegroundDumpParser.parseDisplay(window, displayId);
            out.append("\nStructured foreground: ").append(task)
                    .append("\nBinder window foreground: ").append(binder)
                    .append("\nLegacy display foreground: ").append(legacy).append('\n');
            section(out, "Window focus evidence", window, 8000);
            String pkg = ForegroundLookupPolicy.realApp(task) ? task : ForegroundLookupPolicy.realApp(binder) ? binder : legacy;
            out.append("\nSelected package: ").append(pkg).append('\n');
            String raw = shell("dumpsys", "SurfaceFlinger");
            String scoped = DisplayComposition.selectOrError(raw, stack);
            String directScoped = direct.displayComposition(stack);
            section(out, "Legacy composition parser", scoped, 9000);
            section(out, "Direct composition parser", directScoped, 9000);
            section(out, "Raw composition format excerpt", compositionExcerpt(raw, stack), 12000);
            String global = shell("dumpsys", "SurfaceFlinger", "--list");
            String directList = direct.layers();
            String scopedLayers = DisplayComposition.layers(scoped) + "\n" + DisplayComposition.layers(directScoped);
            section(out, "Global legacy app layer names (not display proof)", matchingLines(global, pkg, 6000), 6000);
            section(out, "Global direct app layer names (not display proof)", matchingLines(directList, pkg, 6000), 6000);
            section(out, "Scoped counter sample A", counter(scoped, pkg), 5000);
            section(out, "Global counter sample A (not display proof)", counter(raw, pkg), 5000);
            List<String> layers = candidates(scopedLayers, global + "\n" + directList, pkg);
            for (String layer : layers) {
                boolean verified = java.util.Arrays.asList(scopedLayers.split("\n")).contains(layer);
                out.append("\nLayer: ").append(layer).append("\nScoped membership: ").append(verified).append('\n');
                String d = direct.latency(layer);
                String l = shell("dumpsys", "SurfaceFlinger", "--latency", layer);
                section(out, "Direct Binder latency A", latencySummary(d), 1000);
                section(out, "Legacy latency A", latencySummary(l), 1000);
                section(out, "Legacy latency raw excerpt", l, 1200);
            }
            String stats = shell("dumpsys", "SurfaceFlinger", "--timestats", "-maxlayers", "64", "-dump");
            section(out, "TimeStats package evidence A", statsExcerpt(stats, pkg), 5000);
            Thread.sleep(1000);
            String raw2 = shell("dumpsys", "SurfaceFlinger");
            section(out, "Scoped counter sample B", counter(DisplayComposition.selectOrError(raw2, stack), pkg), 5000);
            for (String layer : layers) {
                out.append("\nLayer B: ").append(layer).append('\n');
                section(out, "Direct Binder latency B", latencySummary(direct.latency(layer)), 1000);
                section(out, "Legacy latency B", latencySummary(shell("dumpsys", "SurfaceFlinger", "--latency", layer)), 1000);
            }
            section(out, "TimeStats package evidence B", statsExcerpt(shell("dumpsys", "SurfaceFlinger", "--timestats", "-maxlayers", "64", "-dump"), pkg), 5000);
            out.append("\nForeground at end: ").append(ForegroundDumpParser.parseDisplay(
                    shell("sh", "-c", ForegroundDumpParser.DISPLAY_DUMP_COMMAND), displayId))
                    .append("\nIf foreground changed during the probe, repeat with the game focused.\n");
        } catch (Exception | LinkageError failure) {
            out.append("\nProbe ended: ").append(failure.getClass().getSimpleName()).append('\n');
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
        }
        if (out.length() > REPORT_LIMIT) return out.substring(0, REPORT_LIMIT) + "\n[report truncated]";
        return out.toString();
    }

    private static String statsExcerpt(String raw, String pkg) {
        if (raw == null || raw.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        int follow = 0;
        for (String line : raw.split("\n")) {
            if (pkg != null && !pkg.isEmpty() && line.contains(pkg)) follow = 7;
            if (follow > 0) {
                if (out.length() + line.length() + 1 > 5000) break;
                out.append(line).append('\n');
                follow--;
            }
        }
        return out.length() == 0 ? "No package match; dump chars=" + raw.length() + "\n"
                + raw.substring(0, Math.min(500, raw.length())) : out.toString();
    }
}
