package com.onyx.perfmonitor;

import android.widget.TextView;

import java.util.Locale;

/** Renders a monitoring sample into the Monitor page's metric views. */
final class MonitorSampleRenderer {
    private MonitorSampleRenderer() {
    }

    private static void setTextIfChanged(TextView view, String value) {
        if (view != null && !value.contentEquals(view.getText())) {
            view.setText(value);
        }
    }

    /** The tile builder stores a GlassStyle.TileTag in the value view's tag. */
    private static void setLevel(TextView value, float level) {
        if (value == null || !(value.getTag() instanceof GlassStyle.TileTag)) return;
        GlassStyle.DotMatrixView m = ((GlassStyle.TileTag) value.getTag()).matrix;
        if (m != null) m.setLevel(level);
    }

    private static String compactSourceLabel(String source) {
        if (source == null || source.isEmpty() || "none".equalsIgnoreCase(source)) {
            return "";
        }
        if ("BLAST SF latency".equals(source)) return "BLAST";
        if ("SF latency".equals(source)) return "SF LAT";
        if ("SF Counter".equals(source)) return "SF COUNT";
        if ("TimeStats".equals(source)) return "TIMESTATS";
        if ("Display FPS".equals(source)) return "DISPLAY";
        return source.toUpperCase(Locale.US);
    }

    static void renderSoc(Sample s, TextView tile) {
        setTextIfChanged(tile, s.socTemperatureC <= 0 || !Double.isFinite(s.socTemperatureC) ? "—"
                : String.format(Locale.US, "%s%.1f°C", s.socTemperatureEstimated ? "~" : "", s.socTemperatureC));
        setLevel(tile, s.socTemperatureC <= 0 ? 0f : (float) ((s.socTemperatureC - 20.0) / 80.0));
    }

    static void renderFps(Sample s, TextView fps) {
        boolean estimated = s.estimatedFps > 0;
        double value = estimated ? s.estimatedFps : s.fps;
        setTextIfChanged(fps, value < 0 ? "—" : Long.toString(Math.round(value)));

        if (fps != null && fps.getTag() instanceof GlassStyle.TileTag) {
            GlassStyle.TileTag tag = (GlassStyle.TileTag) fps.getTag();
            String sourceLabel = estimated ? "GFXINFO EST." : compactSourceLabel(s.fpsSource);
            GlassStyle.FrameGraphView g = tag.graph;
            // Keep FPS source visible. The graph is a reciprocal-FPS estimate,
            // not a plot of individually captured frame intervals.
            String title = sourceLabel.isEmpty() ? "FPS" : "FPS · " + sourceLabel;
            setTextIfChanged(tag.label, title);
            if (g != null) {
                if (g.getContentDescription() == null)
                    g.setContentDescription("Estimated frame time from FPS; not individual frame intervals");
                if (s.fps > 0 && Double.isFinite(s.fps)) {
                    g.addFrameTime((float) (1000.0 / s.fps));
                } else {
                    g.noData();
                }
            }
        }
    }

    static void render(Sample s, TextView fps, TextView cpuTile,
            TextView gpuTile, TextView power, TextView powerState,
            TextView current, TextView voltage, TextView battery,
            TextView temperature, int appAccentColor) {

        renderFps(s, fps);

        double cpuSum = 0;
        int cpuCount = 0;
        for (double v : s.cpu) {
            if (v >= 0) { cpuSum += v; cpuCount++; }
        }
        setTextIfChanged(cpuTile, cpuCount > 0
                ? String.format(Locale.US, "%.0f%%", cpuSum / cpuCount)
                : "—");
        setLevel(cpuTile, cpuCount > 0 ? (float) (cpuSum / cpuCount / 100.0) : 0f);

        setTextIfChanged(gpuTile, s.gpuLoadPercent < 0
                ? "—"
                : String.format(Locale.US, "%.0f%%", s.gpuLoadPercent));
        setLevel(gpuTile, s.gpuLoadPercent < 0 ? 0f : (float) (s.gpuLoadPercent / 100.0));

        setTextIfChanged(power,
                !s.hasPower()
                        ? "—"
                        : String.format(Locale.US, "%.2f W", s.power));

        setTextIfChanged(powerState,
                s.charging ? "CHARGING" : "DISCHARGING");
        PowerStateBadgeStyle.apply(powerState, s.charging, appAccentColor);

        setTextIfChanged(current,
                s.currentMa == -1
                        ? "—"
                        : String.format(Locale.US, "%.0f mA", s.currentMa));
        setLevel(current, s.currentMa == -1 ? 0f : (float) (Math.abs(s.currentMa) / 2500.0));

        setTextIfChanged(voltage,
                s.voltage < 0
                        ? "—"
                        : String.format(Locale.US, "%.3f V", s.voltage));
        setLevel(voltage, s.voltage < 0 ? 0f : (float) ((s.voltage - 3.3) / 1.1));

        setTextIfChanged(battery, s.battery < 0 ? "—" : s.battery + "%");
        setLevel(battery, s.battery < 0 ? 0f : s.battery / 100f);

        setTextIfChanged(temperature, s.temperatureC < 0
                ? "—"
                : String.format(Locale.US, "%.1f°C", s.temperatureC));
        setLevel(temperature, s.temperatureC < 0
                ? 0f : (float) ((s.temperatureC - 20.0) / 30.0));
    }
}
