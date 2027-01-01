package com.onyx.perfmonitor;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** One elapsed-time axis per analysis pane. Windows use millisecond ticks, never sample indices. */
final class ChartTimeline {
    final ChartViewport window;
    private final double origin, duration;
    private final List<Runnable> observers = new ArrayList<>();
    private double pin = Double.NaN;
    double cursor = Double.NaN;
    int revision;

    ChartTimeline(double first, double last) {
        origin = first;
        duration = Math.max(.001, last - first);
        int ticks = (int) Math.min(Integer.MAX_VALUE - 1, Math.max(1, Math.round(duration * 1000)));
        window = new ChartViewport(ticks + 1);
    }

    static ChartTimeline session(List<Double> times, FrameChartData frames) {
        double first = Double.POSITIVE_INFINITY, last = 0;
        for (double time : times) {
            if (!Double.isFinite(time)) continue;
            first = Math.min(first, time);
            last = Math.max(last, time);
        }
        if (frames != null && frames.count > 0) {
            first = Math.min(first, frames.time(0));
            last = Math.max(last, frames.time(frames.count - 1));
        }
        return new ChartTimeline(Double.isFinite(first) ? first : 0, last);
    }

    double start() { return origin + duration * window.first / (window.total - 1); }
    double end() {
        if (window.first + window.count == window.total) return origin + duration;
        return origin + duration * (window.first + window.count - 1) / (window.total - 1);
    }
    double at(double fraction) { return start() + Math.max(0, Math.min(1, fraction)) * (end() - start()); }
    double fraction(double time) { return (time - start()) / (end() - start()); }

    void observe(Runnable redraw) { observers.add(redraw); }

    private void notifyPlots() {
        for (int i = 0; i < observers.size(); i++) observers.get(i).run();
    }

    void moved() {
        revision++;
        pin = cursor = Double.NaN;
        notifyPlots();
    }

    void inspect(double time) {
        if (Double.compare(cursor, time) == 0) return;
        cursor = time;
        notifyPlots();
    }

    void release() { inspect(pin); }
    void clear() { pin = Double.NaN; release(); }

    void tap(double time) {
        pin = Math.abs(time - pin) <= (end() - start()) * .015 ? Double.NaN : time;
        release();
    }

    static int lowerBound(List<Double> times, double target) {
        int lo = 0, hi = times.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (times.get(mid) < target) lo = mid + 1;
            else hi = mid;
        }
        return lo;
    }

    static int nearest(List<Double> times, java.util.BitSet valid, double time) {
        int split = lowerBound(times, time);
        int left = valid.previousSetBit(split - 1);
        int right = valid.nextSetBit(split);
        if (left < 0) return right;
        if (right < 0) return left;
        return time - times.get(left) <= times.get(right) - time ? left : right;
    }

    static String label(double time, boolean precise) {
        long ms = Math.max(0, Math.round(time * 1000));
        long seconds = ms / 1000;
        String clock = seconds >= 3600
                ? String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
                : String.format(Locale.US, "%02d:%02d", seconds / 60, seconds % 60);
        return precise ? clock + String.format(Locale.US, ".%03d", ms % 1000) : clock;
    }
}
