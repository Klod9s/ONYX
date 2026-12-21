package com.onyx.perfmonitor;

import java.util.List;
import java.util.Locale;

/** Offline estimates from adjacent, timestamp-aligned battery/FPS observations. */
final class SessionEfficiency {
    // Nominal app/overlay sampling is around 0.5–1 s. Never bridge long stalls.
    static final double MAX_INTERVAL_SECONDS = 2.0;
    final double duration, powerSeconds, pairedSeconds, energyWh, averageWatts, fpsPerWatt, milliJoulesPerFrame;
    final String source;
    final String pairedApp;
    private static final double MIN_COMPARABLE_COVERAGE = 0.80;
    private static final double MAX_COVERAGE_DIFFERENCE = 0.10;

    private SessionEfficiency(double duration, double powerSeconds, double pairedSeconds,
                              double joules, double pairedJoules, double frames, String source, boolean mixed,
                              String pairedApp) {
        this.duration = duration;
        this.powerSeconds = powerSeconds;
        this.pairedSeconds = pairedSeconds;
        energyWh = powerSeconds > 0 ? joules / 3600 : -1;
        averageWatts = powerSeconds > 0 ? joules / powerSeconds : -1;
        fpsPerWatt = !mixed && pairedJoules > 0 && frames > 0 ? frames / pairedJoules : -1;
        milliJoulesPerFrame = fpsPerWatt > 0 ? 1000 / fpsPerWatt : -1;
        this.source = mixed ? "Mixed FPS sources" : source;
        this.pairedApp = pairedApp;
    }

    static SessionEfficiency compute(SessionData d) {
        return calculate(d.times, d.preciseTime, d.power, d.fps, d.fpsSource, d.apps, d.sampleCaptureGap);
    }

    static SessionEfficiency calculate(List<Double> times, List<Boolean> precise,
                                       List<Double> power, List<Double> fps, List<String> sources,
                                       List<String> apps, List<Boolean> gaps) {
        double[] tRaw = times instanceof SessionData.DoubleList ? ((SessionData.DoubleList) times).rawArray() : null;
        double[] pRaw = power instanceof SessionData.DoubleList ? ((SessionData.DoubleList) power).rawArray() : null;
        double[] fRaw = fps instanceof SessionData.DoubleList ? ((SessionData.DoubleList) fps).rawArray() : null;
        SessionData.BooleanList precPrim = precise instanceof SessionData.BooleanList ? (SessionData.BooleanList) precise : null;
        SessionData.BooleanList gapsPrim = gaps instanceof SessionData.BooleanList ? (SessionData.BooleanList) gaps : null;

        int n = times.size();
        int pSize = power.size();
        int fSize = fps.size();
        int precSize = precise.size();
        int gapSize = gaps.size();

        double first = Double.NaN, last = Double.NaN;
        double powerSeconds = 0, pairedSeconds = 0, joules = 0, pairedJoules = 0, frames = 0;
        String source = "";
        boolean mixed = false, mixedApps = false;
        String pairedApp = "";

        for (int i = 0; i < n; i++) {
            double t = tRaw != null ? tRaw[i] : times.get(i);
            boolean precCur = i < precSize && (precPrim != null ? precPrim.getBoolean(i) : Boolean.TRUE.equals(precise.get(i)));
            if (precCur && Double.isFinite(t) && t >= 0) {
                if (!Double.isFinite(first)) first = t;
                last = t;
            }
            if (i == 0 || !precCur) continue;
            boolean precPrev = (i - 1) < precSize && (precPrim != null ? precPrim.getBoolean(i - 1) : Boolean.TRUE.equals(precise.get(i - 1)));
            if (!precPrev) continue;

            double tPrev = tRaw != null ? tRaw[i - 1] : times.get(i - 1);
            double dt = t - tPrev;
            if (!Double.isFinite(dt) || dt <= 0 || dt > MAX_INTERVAL_SECONDS) continue;

            double p0 = (i - 1) < pSize ? (pRaw != null ? pRaw[i - 1] : power.get(i - 1)) : Double.NaN;
            double p1 = i < pSize ? (pRaw != null ? pRaw[i] : power.get(i)) : Double.NaN;
            // ONYX convention: negative = discharge, positive = charge; NaN is missing.
            if (!discharge(p0) || !discharge(p1)) continue;
            double energy = -(p0 + p1) * .5 * dt;
            joules += energy;
            powerSeconds += dt;

            double f0 = (i - 1) < fSize ? (fRaw != null ? fRaw[i - 1] : fps.get(i - 1)) : Double.NaN;
            double f1 = i < fSize ? (fRaw != null ? fRaw[i] : fps.get(i)) : Double.NaN;
            String s = text(sources, i), prev = text(sources, i - 1);
            String app = text(apps, i), prevApp = text(apps, i - 1);
            boolean gapCur = i < gapSize && (gapsPrim != null ? gapsPrim.getBoolean(i) : Boolean.TRUE.equals(gaps.get(i)));
            boolean gapPrev = (i - 1) < gapSize && (gapsPrim != null ? gapsPrim.getBoolean(i - 1) : Boolean.TRUE.equals(gaps.get(i - 1)));
            if (!Double.isFinite(f0) || !Double.isFinite(f1) || f0 < 0 || f1 < 0
                    || !isAppSource(s) || !s.equals(prev) || app.isEmpty()
                    || "unknown".equalsIgnoreCase(app) || !app.equals(prevApp)
                    || gapCur || gapPrev) continue;
            if (source.isEmpty()) source = s;
            else if (!source.equals(s)) mixed = true;
            if (pairedApp.isEmpty()) pairedApp = app;
            else if (!pairedApp.equals(app)) mixedApps = true;
            pairedSeconds += dt;
            pairedJoules += energy;
            frames += (f0 + f1) * .5 * dt;
        }
        double duration = Double.isFinite(first) && Double.isFinite(last) ? Math.max(0, last - first) : 0;
        return new SessionEfficiency(duration, powerSeconds, pairedSeconds, joules, pairedJoules, frames, source, mixed, mixedApps ? "" : pairedApp);
    }

    private static boolean discharge(double value) {
        return Double.isFinite(value) && value < 0;
    }

    private static boolean isAppSource(String value) {
        return "BLAST SF latency".equalsIgnoreCase(value) || "SF latency".equalsIgnoreCase(value)
                || "SF Counter".equalsIgnoreCase(value) || "TimeStats".equalsIgnoreCase(value);
    }

    private static String text(List<String> list, int i) {
        return i < list.size() && list.get(i) != null ? list.get(i).trim() : "";
    }

    boolean comparableTo(SessionEfficiency other) {
        if (other == null || fpsPerWatt <= 0 || other.fpsPerWatt <= 0
                || !isAppSource(source) || !source.equals(other.source)
                || pairedApp.isEmpty() || !pairedApp.equals(other.pairedApp)
                || duration <= 0 || other.duration <= 0) return false;
        double a = pairedSeconds / duration, b = other.pairedSeconds / other.duration;
        return a >= MIN_COMPARABLE_COVERAGE && b >= MIN_COMPARABLE_COVERAGE
                && Math.abs(a - b) <= MAX_COVERAGE_DIFFERENCE;
    }

    static final String POWER_LABEL = "Battery discharge data";
    static final String PAIRED_LABEL = "Matched FPS + power data";

    String powerCoverage() { return coveragePercent(powerSeconds); }
    String pairedCoverage() { return coveragePercent(pairedSeconds); }

    String coverage() {
        return POWER_LABEL + ": " + powerCoverage() + "\n" + PAIRED_LABEL + ": " + pairedCoverage();
    }

    private String coveragePercent(double seconds) {
        if (duration <= 0 || !Double.isFinite(duration)) return "N/A";
        double percent = Math.max(0, Math.min(100, seconds / duration * 100));
        if (percent > 0 && percent < 1) return "<1% of recorded time";
        if (percent < 100 && percent > 99) return ">99% of recorded time";
        return String.format(Locale.US, "%.0f%% of recorded time", percent);
    }
}