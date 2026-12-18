package com.onyx.perfmonitor;

import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/** Live UI estimate only. HWUI can miss frames from independently rendered surfaces. */
final class GfxInfoFallback {
    static final String SOURCE = "gfxinfo (estimated)";
    static final int MAX_CHARS = 128 * 1024;
    private static final Pattern PACKAGE = Pattern.compile("[a-zA-Z0-9_.]{1,256}");
    private static final String MARKER = "---PROFILEDATA---";
    private long retryAt, lastFrame;
    private int misses;

    static boolean validPackage(String pkg) {
        return pkg != null && PACKAGE.matcher(pkg).matches();
    }

    static String command(String pkg) {
        if (!validPackage(pkg)) return null;
        return "dumpsys -t 1 gfxinfo " + pkg + " framestats 2>/dev/null";
    }

    void reset() {
        retryAt = lastFrame = 0;
        misses = 0;
    }

    FpsDetector.Result read(FpsDetector.Shell shell, String pkg, long now,
                            LongSupplier clockNs, double maxHz) {
        if (now < retryAt || shell.displayScoped() || !shell.probeCurrent()) return null;
        try {
            String dump = shell.gfxInfo(pkg);
            if (!shell.probeCurrent()) return null;
            double fps = estimate(dump, clockNs.getAsLong(), maxHz);
            if (fps > 0) {
                misses = 0;
                retryAt = now + 400;
                return new FpsDetector.Result(fps, SOURCE, false);
            }
            // An idle UI can start scrolling at any time. Back off longer only
            // for devices that cannot supply frame data.
            if (dump != null && dump.length() <= MAX_CHARS && dump.contains(MARKER)) {
                misses = 0;
                retryAt = now + 800;
                return null;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } catch (Exception ignored) {
            // A denied or unavailable dump should leave the normal probe schedule intact.
        }
        retryAt = now + (500L << misses);
        misses = Math.min(3, misses + 1);
        return null;
    }

    // Count completed, unflagged UI frames in the latest second. Column positions
    // vary across Android versions. Never combine windows or replay an old buffer.
    double estimate(String dump, long nowNs, double maxHz) {
        if (dump == null || dump.length() > MAX_CHARS) return -1;
        long newest = lastFrame;
        double best = -1;
        int offset = 0;
        while (true) {
            int start = dump.indexOf(MARKER, offset);
            if (start < 0) break;
            start += MARKER.length();
            int end = dump.indexOf(MARKER, start);
            if (end < 0) break;
            offset = end + MARKER.length();
            String[] lines = dump.substring(start, end).trim().split("\n");
            if (lines.length < 5) continue;
            String[] header = lines[0].split(",");
            int flags = -1, intended = -1, completed = -1;
            for (int i = 0; i < header.length; i++) {
                switch (header[i].trim()) {
                    case "Flags": flags = i; break;
                    case "IntendedVsync": intended = i; break;
                    case "FrameCompleted": completed = i; break;
                }
            }
            if (flags < 0 || intended < 0 || completed < 0) continue;
            int limit = Math.max(flags, Math.max(intended, completed));
            long first = 0, last = 0;
            int count = 0;
            for (int i = 1; i < lines.length; i++) {
                String[] row = lines[i].split(",", limit + 2);
                if (row.length <= limit || !"0".equals(row[flags].trim())) continue;
                try {
                    long time = Long.parseLong(row[intended].trim());
                    if (time <= last || time > nowNs || nowNs - time > 1_000_000_000L) continue;
                    long done = Long.parseLong(row[completed].trim());
                    if (done < time || done > nowNs) continue;
                    if (count++ == 0) first = time;
                    last = time;
                } catch (NumberFormatException ignored) {
                    // Skip incomplete vendor rows.
                }
            }
            if (count < 4 || last <= newest || nowNs - last > 350_000_000L
                    || last - first < 100_000_000L) continue;
            double rate = (count - 1) * 1_000_000_000.0 / (last - first);
            if (rate > (maxHz > 0 ? maxHz * 1.05 : 360)) continue;
            best = maxHz > 0 ? Math.min(rate, maxHz) : rate;
            newest = last;
        }
        lastFrame = newest;
        return best;
    }
}
