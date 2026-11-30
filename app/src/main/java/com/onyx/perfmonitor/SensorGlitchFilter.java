package com.onyx.perfmonitor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Picks the hottest temperature of a set of thermal zones while ignoring a zone
 * that is stuck at a hot constant (a typical "sensor not connected" value such
 * as 105 C) when other zones are clearly cooler and moving.
 *
 * Zones are identified by their sysfs path, so a stuck sensor is remembered as
 * "this zone at this value", never as a bare temperature. Another zone that
 * legitimately reads the same value is not affected, and the stuck zone is
 * trusted again as soon as it reports a different value.
 *
 * A reading without a path (older output formats) is identified by its value
 * alone. That is only good enough to filter inside one session, so such
 * entries are never exposed through {@link #sentinels()} for persistence.
 *
 * A zone is only dropped after it reported the same value for STUCK_SAMPLES
 * samples in a row. Once recognised it is remembered (and can be persisted),
 * so later sessions ignore it from the first sample.
 */
final class SensorGlitchFilter {
    static final double SUSPECT_MIN_C = 90;
    static final double COOLER_GAP_C = 10;
    static final int STUCK_SAMPLES = 20;

    /**
     * A reading >= SUSPECT_MIN_C sitting at least this far above the median of
     * the other zones in the same sample is physically implausible on one SoC
     * die (transient wake-up spike or disconnected sensor) and is ignored on
     * tick 1 rather than waiting for STUCK_SAMPLES.
     */
    static final double OUTLIER_GAP_C = 35;

    /** Prefix for readings without a zone path; these are never persisted. */
    private static final String ANONYMOUS = "#";

    private static final class Streak {
        final long value;
        final int count;

        Streak(long value, int count) {
            this.value = value;
            this.count = count;
        }
    }

    private HashMap<String, Streak> streaks = new HashMap<>();
    /** Entries are "zoneKey=milliCelsius". */
    private final Set<String> sentinels = new HashSet<>();
    private boolean changed;

    SensorGlitchFilter() {
    }

    /** @param knownSentinels entries previously returned by {@link #sentinels()} */
    SensorGlitchFilter(Set<String> knownSentinels) {
        if (knownSentinels == null) return;
        for (String s : knownSentinels) {
            if (isPersistable(s)) sentinels.add(s);
        }
    }

    private static long valueKey(double celsius) {
        return Math.round(celsius * 1000.0);
    }

    private static String zoneKey(String zone, long value) {
        return zone == null || zone.isEmpty() ? ANONYMOUS + value : zone;
    }

    private static String sentinelEntry(String zoneKey, long value) {
        return zoneKey + "=" + value;
    }

    /** A well-formed "path=value" entry; anonymous or malformed ones are rejected. */
    private static boolean isPersistable(String entry) {
        if (entry == null || entry.startsWith(ANONYMOUS)) return false;
        int eq = entry.lastIndexOf('=');
        if (eq <= 0 || eq == entry.length() - 1) return false;
        try {
            Long.parseLong(entry.substring(eq + 1));
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    static double max(List<Double> values) {
        double best = -1;
        for (double v : values) best = Math.max(best, v);
        return best;
    }

    /** Stuck zones remembered by path and value; safe to persist across sessions. */
    Set<String> sentinels() {
        Set<String> out = new HashSet<>();
        for (String s : sentinels) {
            if (isPersistable(s)) out.add(s);
        }
        return out;
    }

    /** Forgets everything learned, e.g. after a hardware re-scan or profile reset. */
    void reset() {
        streaks.clear();
        boolean hadPersisted = !sentinels().isEmpty();
        sentinels.clear();
        if (hadPersisted) changed = true;
    }

    /** True once after a new stuck zone was learned, so the caller can persist it. */
    boolean takeChanged() {
        boolean c = changed;
        changed = false;
        return c;
    }

    /** Value-only convenience: readings are treated as having no zone identity. */
    double pick(List<Double> values) {
        return pick(null, values);
    }

    /**
     * Hottest plausible reading of this sample, or -1 when there is none.
     *
     * @param zones  zone path per value (same order and size as values); the
     *               list itself or any entry may be null/empty for unknown
     * @param values temperatures in Celsius
     */
    double pick(List<String> zones, List<Double> values) {
        if (values == null || values.isEmpty()) {
            streaks.clear();
            return -1;
        }
        int n = values.size();
        List<String> keys = new ArrayList<>(n);
        List<Long> millis = new ArrayList<>(n);
        HashMap<String, Streak> next = new HashMap<>();
        double coolest = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double v = values.get(i);
            long m = valueKey(v);
            String zone = zones != null && i < zones.size() ? zones.get(i) : null;
            String key = zoneKey(zone, m);
            keys.add(key);
            millis.add(m);
            if (!next.containsKey(key)) {
                Streak prev = streaks.get(key);
                int count = prev != null && prev.value == m ? prev.count + 1 : 1;
                next.put(key, new Streak(m, count));
            }
            coolest = Math.min(coolest, v);
        }
        streaks = next;

        double best = -1;
        for (int i = 0; i < n; i++) {
            double v = values.get(i);
            if (v >= SUSPECT_MIN_C && coolest <= v - COOLER_GAP_C) {
                String key = keys.get(i);
                String entry = sentinelEntry(key, millis.get(i));
                if (!sentinels.contains(entry) && next.get(key).count >= STUCK_SAMPLES) {
                    sentinels.add(entry);
                    if (!key.startsWith(ANONYMOUS)) changed = true;
                }
                if (sentinels.contains(entry)) continue;
                if (n >= 2) {
                    double otherMedian = medianExcluding(values, i);
                    if (v - otherMedian >= OUTLIER_GAP_C) continue;
                }
            }
            best = Math.max(best, v);
        }
        return best;
    }

    private static double medianExcluding(List<Double> values, int skipIndex) {
        int m = values.size() - 1;
        double[] others = new double[m];
        int k = 0;
        for (int i = 0; i < values.size(); i++) {
            if (i != skipIndex) others[k++] = values.get(i);
        }
        java.util.Arrays.sort(others);
        return (m % 2 == 1)
                ? others[m / 2]
                : (others[m / 2 - 1] + others[m / 2]) / 2.0;
    }
}
