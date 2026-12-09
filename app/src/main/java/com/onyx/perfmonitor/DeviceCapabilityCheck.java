package com.onyx.perfmonitor;

import java.util.ArrayList;
import java.util.List;

/**
 * Determines which metrics this device actually exposes, using the same
 * sampling path the Monitor page uses.
 *
 * A metric counts as available when at least one of the supplied readings
 * produced a value, so a single transient miss does not mark it unsupported.
 */
final class DeviceCapabilityCheck {

    static final int AVAILABLE = 0;
    static final int UNTESTED = 1;
    static final int UNAVAILABLE = 2;

    static final class Row {
        final String label;
        final int state;

        Row(String label, int state) {
            this.label = label;
            this.state = state;
        }
    }

    /** Returns a short detail string, or null when the metric is unavailable. */
    private interface Probe {
        boolean available(Sample sample);
    }

    private DeviceCapabilityCheck() {
    }

    // A bounded, read-only demand on the normal sampling owner. Do not
    // acquire an owner-zero WADB lease or stop a running recording.
    static final long LIVE_TIMEOUT_MS = 10_000;
    static final int LIVE_READINGS = 4;
    private static volatile LiveCheck live;

    static final class LiveCheck {
        final long deadline;
        private final List<Sample> samples = new ArrayList<>();
        private java.util.function.Consumer<LiveCheck> completion;
        private boolean closed;
        LiveCheck(long now) { this(now, null); }
        LiveCheck(long now, java.util.function.Consumer<LiveCheck> completion) {
            deadline = now + LIVE_TIMEOUT_MS;
            this.completion = completion;
        }
        void accept(Sample sample, String mode) {
            java.util.function.Consumer<LiveCheck> notify = null;
            synchronized (this) {
                if (closed || sample == null || !"WADB".equals(mode) || complete()) return;
                samples.add(sample);
                if (complete()) {
                    notify = completion;
                    completion = null;
                }
            }
            // No UI work or callback invocation while holding the sample lock.
            notifyCompletion(notify);
        }
        synchronized boolean complete() { return samples.size() >= LIVE_READINGS; }
        synchronized boolean pending(long now) { return !closed && !complete() && now < deadline; }
        synchronized void close() {
            closed = true;
            completion = null;
        }
        void cancel() {
            java.util.function.Consumer<LiveCheck> notify;
            synchronized (this) {
                if (closed) return;
                closed = true;
                notify = completion;
                completion = null;
            }
            notifyCompletion(notify);
        }
        private void notifyCompletion(java.util.function.Consumer<LiveCheck> notify) {
            if (notify != null) {
                try { notify.accept(this); } catch (RuntimeException ignored) { }
            }
        }
        synchronized List<Row> results() {
            List<Row> rows = evaluate(samples);
            if (!complete()) {
                // No connection or too few privileged samples: a negative
                // result is inconclusive, not evidence of unsupported hardware.
                for (int i = 0; i < rows.size(); i++) {
                    Row row = rows.get(i);
                    if (row.state == UNAVAILABLE) rows.set(i, new Row(row.label, UNTESTED));
                }
            }
            return rows;
        }
    }

    static LiveCheck beginLive(long now) { return beginLive(now, null); }

    static synchronized LiveCheck beginLive(long now, java.util.function.Consumer<LiveCheck> completion) {
        if (live != null) live.close();
        live = new LiveCheck(now, completion);
        return live;
    }

    static LiveCheck activeLive(long now) {
        LiveCheck check = live;
        return check != null && check.pending(now) ? check : null;
    }

    static void onDisplayScopeChanged(int id) {
        // WADB is single-display only. Stop demand immediately, then enqueue
        // partial-result delivery through the same completion path.
        LiveCheck check = live;
        if (id >= 0 && check != null) check.cancel();
    }

    static synchronized void finishLive(LiveCheck check) {
        if (check == null) return;
        check.close();
        if (live == check) live = null;
    }

    static List<Row> evaluate(List<Sample> samples) {
        List<Row> rows = new ArrayList<>();

        // FPS is only readable when a SurfaceFlinger latency layer or frame
        // counter exists for the app in front. Outside a game there may be
        // nothing to read, which is not the same as the phone being unable to.
        boolean sawFps = false;
        if (samples != null) {
            for (Sample sample : samples) {
                if (sample != null && sample.fps >= 0) sawFps = true;
            }
        }
        rows.add(new Row("FPS", sawFps ? AVAILABLE : UNTESTED));
        rows.add(row(samples, "CPU usage", sample -> anyCore(sample.cpu)));
        rows.add(row(samples, "CPU frequency", sample -> anyCore(sample.cpuFreqMHz)));
        rows.add(row(samples, "CPU temperature", sample -> sample.cpuTemperatureC >= 0));
        rows.add(row(samples, "GPU load", sample -> sample.gpuLoadPercent >= 0));
        rows.add(row(samples, "GPU frequency", sample -> sample.gpuFreqMHz >= 0));
        rows.add(row(samples, "GPU temperature", sample -> sample.gpuTemperatureC >= 0));
        rows.add(row(samples, "SoC temperature (sensor)", sample -> sample.socTemperatureC > 0 && !sample.socTemperatureEstimated));
        rows.add(row(samples, "SoC hotspot (estimated)", sample -> sample.socTemperatureC > 0 && sample.socTemperatureEstimated));
        rows.add(row(samples, "RAM usage", sample -> sample.ramUsagePercent >= 0));
        rows.add(row(samples, "Battery level", sample -> sample.battery >= 0));
        rows.add(row(samples, "Battery current", sample -> sample.currentMa != -1));
        rows.add(row(samples, "Battery voltage", sample -> sample.voltage > 0));
        rows.add(row(samples, "Battery power", sample -> sample.power != -1));
        rows.add(row(samples, "Battery temperature", sample -> sample.temperatureC >= 0));
        rows.add(row(samples, "Thermal status", sample ->
                sample.thermalStatus != ThermalStatusReader.UNAVAILABLE));
        rows.add(row(samples, "Cooling devices", sample ->
                sample.coolingDeviceActive != ThermalCoolingReader.UNAVAILABLE));

        // Frame pacing needs a live game surface, so it cannot be judged from
        // inside the app. Reporting "unsupported" here would be wrong.
        rows.add(new Row("Frame pacing", UNTESTED));

        return rows;
    }

    private static Row row(List<Sample> samples, String label, Probe probe) {
        if (samples != null) {
            for (Sample sample : samples) {
                if (sample != null && probe.available(sample)) {
                    return new Row(label, AVAILABLE);
                }
            }
        }
        return new Row(label, UNAVAILABLE);
    }


    private static boolean anyCore(double[] values) {
        if (values == null) return false;
        for (double value : values) {
            if (value >= 0) return true;
        }
        return false;
    }

}