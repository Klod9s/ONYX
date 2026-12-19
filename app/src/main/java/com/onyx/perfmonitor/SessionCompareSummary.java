package com.onyx.perfmonitor;

import java.util.List;

/** Comparison aggregates computed on the loader thread, using Analysis frame statistics. */
final class SessionCompareSummary {
    final double fps, low, worstLow, frameTime, variation, hitches, legacyStutters, hitchesPerMinute;
    final double cpu, gpu, cpuFreq, gpuFreq, ram, cpuTemp, gpuTemp, socTemp, socHotspotEstimate, batteryTemp, power;
    final double batteryDrop, batteryDrainPerHour;
    final SessionEfficiency efficiency;

    private SessionCompareSummary(SessionData d, FramePacingSummaryCalculator.Result frame, double onePercentLow, double worstOnePercentLow, SessionEfficiency efficiency) {
        this.efficiency = efficiency;
        fps = avgNonNegative(d.fps);
        low = onePercentLow;
        worstLow = worstOnePercentLow;
        boolean legacy = d.frameIntervalsMs.isEmpty();
        frameTime = legacy ? avgNonNegative(d.averageFrameTime) : frame.averageFrameTimeMs;
        variation = legacy ? avgNonNegative(d.frameTimeStdDev) : frame.standardDeviationMs;
        hitches = frame.hitchCount;
        legacyStutters = legacy && d.legacyStutterCountColumn ? avgNonNegative(d.stutterCount) : -1;
        double capturedSeconds = frame.validIntervalCount * frame.averageFrameTimeMs / 1000.0;
        hitchesPerMinute = rate(hitches, capturedSeconds, 60);
        cpu = avgCoreSeries(d.cpu);
        gpu = avgNonNegative(d.gpuLoad);
        cpuFreq = avgPositiveCoreSeries(d.cpuFreq);
        gpuFreq = avgPositive(d.gpuFreq);
        ram = avgNonNegative(d.ramUsage);
        cpuTemp = avgPositive(d.cpuTemperature);
        gpuTemp = avgPositive(d.gpuTemperature);
        socTemp = avgPositive(d.socTemperature);
        socHotspotEstimate = avgPositive(d.socHotspotEstimate);
        batteryTemp = avgPositive(d.temperature);
        power = avgAbsPower(d.power);
        double[] battery = batteryStats(d.battery, d.times);
        batteryDrop = battery[0];
        batteryDrainPerHour = battery[1];
    }

    static SessionCompareSummary compute(SessionData d, AnalysisContentBuilder.PrecomputedSummary summary) {
        return new SessionCompareSummary(d, summary.frameSummary, summary.onePercentLow, summary.worstOnePercentLow, summary.efficiency);
    }

    static double rate(double amount, double seconds, double period) {
        return Double.isFinite(amount) && amount >= 0 && Double.isFinite(seconds) && seconds > 0
                ? amount * period / seconds : -1;
    }

    static double[] batteryStats(List<Double> values, List<Double> times) {
        if (values == null || times == null) return new double[]{-1, -1};
        double[] vRaw = values instanceof SessionData.DoubleList ? ((SessionData.DoubleList) values).rawArray() : null;
        double[] tRaw = times instanceof SessionData.DoubleList ? ((SessionData.DoubleList) times).rawArray() : null;
        int n = Math.min(values.size(), times.size());
        int first = -1, last = -1;
        for (int i = 0; i < n; i++) {
            double v = vRaw != null ? vRaw[i] : values.get(i);
            double t = tRaw != null ? tRaw[i] : times.get(i);
            if (Double.isFinite(v) && v >= 0 && v <= 100 && Double.isFinite(t) && t >= 0) {
                if (first < 0) first = i;
                last = i;
            }
        }
        if (first < 0 || first == last) return new double[]{-1, -1};
        double vFirst = vRaw != null ? vRaw[first] : values.get(first);
        double vLast = vRaw != null ? vRaw[last] : values.get(last);
        double tFirst = tRaw != null ? tRaw[first] : times.get(first);
        double tLast = tRaw != null ? tRaw[last] : times.get(last);
        double drop = vFirst - vLast;
        if (drop < 0) return new double[]{-1, -1};
        return new double[]{drop, rate(drop, tLast - tFirst, 3600)};
    }

    // ---- Metric aggregations ----

    private static double avgPositive(List<Double> values) {
        if (values == null) return -1;
        double sum = 0;
        int count = 0;
        if (values instanceof SessionData.DoubleList) {
            SessionData.DoubleList dl = (SessionData.DoubleList) values;
            double[] raw = dl.rawArray();
            for (int i = 0, n = dl.size(); i < n; i++) {
                double v = raw[i];
                if (Double.isFinite(v) && v > 0) {
                    sum += v;
                    count++;
                }
            }
            return count > 0 ? sum / count : -1;
        }
        for (int i = 0, n = values.size(); i < n; i++) {
            double v = values.get(i);
            if (Double.isFinite(v) && v > 0) {
                sum += v;
                count++;
            }
        }
        return count > 0 ? sum / count : -1;
    }

    static double avgNonNegative(List<Double> values) {
        if (values == null) return -1;
        double sum = 0;
        int count = 0;
        if (values instanceof SessionData.DoubleList) {
            SessionData.DoubleList dl = (SessionData.DoubleList) values;
            double[] raw = dl.rawArray();
            for (int i = 0, n = dl.size(); i < n; i++) {
                double v = raw[i];
                if (Double.isFinite(v) && v >= 0) {
                    sum += v;
                    count++;
                }
            }
            return count > 0 ? sum / count : -1;
        }
        for (int i = 0, n = values.size(); i < n; i++) {
            double v = values.get(i);
            if (Double.isFinite(v) && v >= 0) {
                sum += v;
                count++;
            }
        }
        return count > 0 ? sum / count : -1;
    }

    private static double avgAbsPower(List<Double> values) {
        if (values == null) return -1;
        double sum = 0;
        int count = 0;
        if (values instanceof SessionData.DoubleList) {
            SessionData.DoubleList dl = (SessionData.DoubleList) values;
            double[] raw = dl.rawArray();
            for (int i = 0, n = dl.size(); i < n; i++) {
                double v = raw[i];
                if (Double.isFinite(v)) {
                    sum += Math.abs(v);
                    count++;
                }
            }
            return count > 0 ? sum / count : -1;
        }
        for (int i = 0, n = values.size(); i < n; i++) {
            double v = values.get(i);
            if (Double.isFinite(v)) {
                sum += Math.abs(v);
                count++;
            }
        }
        return count > 0 ? sum / count : -1;
    }

    private static double avgCoreSeries(List<List<Double>> cores) {
        if (cores == null) return -1;
        double sum = 0;
        int count = 0;
        for (int c = 0, cn = cores.size(); c < cn; c++) {
            List<Double> core = cores.get(c);
            if (core instanceof SessionData.DoubleList) {
                SessionData.DoubleList dl = (SessionData.DoubleList) core;
                double[] raw = dl.rawArray();
                for (int i = 0, n = dl.size(); i < n; i++) {
                    double v = raw[i];
                    if (Double.isFinite(v) && v >= 0) {
                        sum += v;
                        count++;
                    }
                }
            } else {
                for (int i = 0, n = core.size(); i < n; i++) {
                    double v = core.get(i);
                    if (Double.isFinite(v) && v >= 0) {
                        sum += v;
                        count++;
                    }
                }
            }
        }
        return count > 0 ? sum / count : -1;
    }

    private static double avgPositiveCoreSeries(List<List<Double>> cores) {
        if (cores == null) return -1;
        double sum = 0;
        int count = 0;
        for (int c = 0, cn = cores.size(); c < cn; c++) {
            List<Double> core = cores.get(c);
            if (core instanceof SessionData.DoubleList) {
                SessionData.DoubleList dl = (SessionData.DoubleList) core;
                double[] raw = dl.rawArray();
                for (int i = 0, n = dl.size(); i < n; i++) {
                    double v = raw[i];
                    if (Double.isFinite(v) && v > 0) {
                        sum += v;
                        count++;
                    }
                }
            } else {
                for (int i = 0, n = core.size(); i < n; i++) {
                    double v = core.get(i);
                    if (Double.isFinite(v) && v > 0) {
                        sum += v;
                        count++;
                    }
                }
            }
        }
        return count > 0 ? sum / count : -1;
    }
}