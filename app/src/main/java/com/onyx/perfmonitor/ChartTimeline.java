package com.onyx.perfmonitor;

import java.util.ArrayList;
import java.util.List;

/** One elapsed-time axis per analysis pane. Windows use millisecond ticks, never sample indices. */
final class ChartTimeline {
    final ChartViewport window;
    private final double origin, duration;
    private final List<Runnable> observers = new ArrayList<>();
    private double pin = Double.NaN;
    private Object pinOwner, owner;
    double cursor = Double.NaN;
    int revision;
    boolean navigating;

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

    void settle() {
        if (!navigating) return;
        navigating = false;
        revision++;
        notifyPlots();
    }

    void moved() {
        navigating = true;
        revision++;
        pinOwner = owner = null;
        pin = cursor = Double.NaN;
        notifyPlots();
    }

    boolean showsLabel(Object plot) {
        return owner == plot && Double.isFinite(cursor);
    }

    void inspect(Object plot, double time) {
        if (owner == plot && Double.compare(cursor, time) == 0) return;
        owner = plot;
        cursor = time;
        notifyPlots();
    }

    void release() { inspect(pinOwner, pin); }

    void clear() {
        pinOwner = null;
        pin = Double.NaN;
        release();
    }

    void tap(Object plot, double time) {
        if (pinOwner == plot && Math.abs(time - pin) <= (end() - start()) * .015) {
            clear();
            return;
        }
        pinOwner = plot;
        pin = time;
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
        return nearest(times, valid, time, lowerBound(times, time));
    }

    static int nearest(List<Double> times, java.util.BitSet valid, double time, int split) {
        int left = valid.previousSetBit(split - 1);
        int right = valid.nextSetBit(split);
        if (left < 0) return right;
        if (right < 0) return left;
        return time - times.get(left) <= times.get(right) - time ? left : right;
    }

    static String label(double time, boolean precise) {
        long ms = Math.max(0, Math.round(time * 1000));
        long seconds = ms / 1000;
        StringBuilder clock = new StringBuilder(12);
        if (seconds >= 3600) clock.append(seconds / 3600).append(':');
        twoDigits(clock, seconds / 60 % 60);
        clock.append(':');
        twoDigits(clock, seconds % 60);
        if (precise) {
            clock.append('.').append(ms / 100 % 10);
            twoDigits(clock, ms % 100);
        }
        return clock.toString();
    }

    private static void twoDigits(StringBuilder out, long n) {
        if (n < 10) out.append('0');
        out.append(n);
    }
}
