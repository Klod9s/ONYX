package com.onyx.perfmonitor;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Picks the hottest temperature of a set of thermal zones while ignoring a zone
 * that is stuck at a hot constant (a typical "sensor not connected" value such
 * as 105 C) when other zones are clearly cooler and moving.
 *
 * It never hides a real reading by value alone: a hot zone is only dropped
 * after it was identical for STUCK_SAMPLES samples in a row. Once a value has
 * been recognised as stuck it is remembered (and can be persisted), so later
 * sessions ignore it from the first sample.
 */
final class SensorGlitchFilter {
    static final double SUSPECT_MIN_C = 90;
    static final double COOLER_GAP_C = 10;
    static final int STUCK_SAMPLES = 20;

    private HashMap<Long, Integer> streaks = new HashMap<>();
    private final Set<Long> sentinels = new HashSet<>();
    private boolean changed;

    SensorGlitchFilter() {
    }

    SensorGlitchFilter(Set<Long> knownSentinels) {
        if (knownSentinels != null) sentinels.addAll(knownSentinels);
    }

    private static long key(double celsius) {
        return Math.round(celsius * 1000.0);
    }

    static double max(List<Double> values) {
        double best = -1;
        for (double v : values) best = Math.max(best, v);
        return best;
    }

    /** Values remembered as stuck sensors. */
    Set<Long> sentinels() {
        return new HashSet<>(sentinels);
    }

    /** True once after a new stuck value was learned, so the caller can persist it. */
    boolean takeChanged() {
        boolean c = changed;
        changed = false;
        return c;
    }

    /** Hottest plausible reading of this sample, or -1 when there is none. */
    double pick(List<Double> values) {
        if (values == null || values.isEmpty()) {
            streaks.clear();
            return -1;
        }
        HashMap<Long, Integer> next = new HashMap<>();
        double coolest = Double.MAX_VALUE;
        for (double v : values) {
            long k = key(v);
            if (!next.containsKey(k)) {
                Integer prev = streaks.get(k);
                next.put(k, prev == null ? 1 : prev + 1);
            }
            coolest = Math.min(coolest, v);
        }
        streaks = next;

        double best = -1;
        for (double v : values) {
            if (v >= SUSPECT_MIN_C && coolest <= v - COOLER_GAP_C) {
                long k = key(v);
                if (!sentinels.contains(k) && next.get(k) >= STUCK_SAMPLES) {
                    sentinels.add(k);
                    changed = true;
                }
                if (sentinels.contains(k)) continue;
            }
            best = Math.max(best, v);
        }
        return best >= 0 ? best : max(values);
    }
}
