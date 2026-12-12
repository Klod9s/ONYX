package com.onyx.perfmonitor;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Picks the hottest temperature of a set of thermal zones while ignoring a zone
 * that is stuck at a hot constant (a typical "sensor not connected" value such
 * as 105 C) when other zones are clearly cooler and moving.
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
        long value;
        int count;
        int epoch;

        Streak(long value, int count, int epoch) {
            this.value = value;
            this.count = count;
            this.epoch = epoch;
        }
    }

    private final HashMap<String, Streak> streaks = new HashMap<>();
    private int epoch = 0;
    /** Entries are "zoneKey=milliCelsius". */
    private final Set<String> sentinels = new HashSet<>();
    private boolean changed;

    // Reusable per-instance scratch arrays (single-threaded sampler; grown on demand).
    private String[] scratchKeys = new String[16];
    private long[] scratchMillis = new long[16];
    private Streak[] scratchStreaks = new Streak[16];
    private double[] scratchOthers = new double[16];
    private String[] scratchZones = new String[16];
    private double[] scratchValues = new double[16];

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
        if (values == null) return best;
        if (values instanceof SessionData.DoubleList) {
            SessionData.DoubleList dl = (SessionData.DoubleList) values;
            return max(dl.rawArray(), dl.size());
        }
        for (int i = 0, n = values.size(); i < n; i++) {
            double v = values.get(i);
            if (v > best) best = v;
        }
        return best;
    }

    static double max(double[] values, int count) {
        double best = -1;
        if (values == null) return best;
        for (int i = 0; i < count; i++) {
            if (values[i] > best) best = values[i];
        }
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
        epoch = 0;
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
     * @param zones zone path per value (same order and size as values); the
     * list itself or any entry may be null/empty for unknown
     * @param values temperatures in Celsius
     */
    double pick(List<String> zones, List<Double> values) {
        if (values == null || values.isEmpty()) {
            streaks.clear();
            return -1;
        }
        int n = values.size();
        if (scratchValues.length < n) {
            scratchValues = new double[n];
            scratchZones = new String[n];
        }
        if (values instanceof SessionData.DoubleList) {
            System.arraycopy(((SessionData.DoubleList) values).rawArray(), 0, scratchValues, 0, n);
        } else {
            for (int i = 0; i < n; i++) scratchValues[i] = values.get(i);
        }
        if (zones != null) {
            int zn = zones.size();
            for (int i = 0; i < n; i++) scratchZones[i] = i < zn ? zones.get(i) : null;
        } else {
            Arrays.fill(scratchZones, 0, n, null);
        }
        return pick(scratchZones, scratchValues, n);
    }

    /** Zero-boxing primitive overload used by the live telemetry parser. */
    double pick(String[] zones, double[] values, int n) {
        if (values == null || n <= 0) {
            streaks.clear();
            return -1;
        }
        if (scratchKeys.length < n) {
            scratchKeys = new String[n];
            scratchMillis = new long[n];
            scratchStreaks = new Streak[n];
        }

        int prevEpoch = epoch;
        int curEpoch = ++epoch;
        if (curEpoch == Integer.MAX_VALUE) {
            streaks.clear();
            epoch = curEpoch = 1;
            prevEpoch = 0;
        }

        double coolest = Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            double v = values[i];
            long m = valueKey(v);
            String zone = (zones != null && i < zones.length) ? zones[i] : null;
            String key = zoneKey(zone, m);
            scratchKeys[i] = key;
            scratchMillis[i] = m;

            Streak st = streaks.get(key);
            if (st == null) {
                st = new Streak(m, 1, curEpoch);
                streaks.put(key, st);
            } else if (st.epoch != curEpoch) {
                if (st.epoch == prevEpoch && st.value == m) {
                    st.count++;
                } else {
                    st.value = m;
                    st.count = 1;
                }
                st.epoch = curEpoch;
            }
            scratchStreaks[i] = st;
            if (v < coolest) coolest = v;
        }

        // Periodically prune stale keys (e.g. anonymous values) so the map stays tiny.
        if (streaks.size() > 64) {
            final int activeEpoch = curEpoch;
            streaks.values().removeIf(st -> st.epoch != activeEpoch);
        }

        double best = -1;
        for (int i = 0; i < n; i++) {
            double v = values[i];
            if (v >= SUSPECT_MIN_C && coolest <= v - COOLER_GAP_C) {
                String key = scratchKeys[i];
                String entry = sentinelEntry(key, scratchMillis[i]);
                if (!sentinels.contains(entry) && scratchStreaks[i].count >= STUCK_SAMPLES) {
                    sentinels.add(entry);
                    if (!key.startsWith(ANONYMOUS)) changed = true;
                }
                if (sentinels.contains(entry)) continue;
                if (n >= 2) {
                    double otherMedian = medianExcluding(values, n, i);
                    if (v - otherMedian >= OUTLIER_GAP_C) continue;
                }
            }
            if (v > best) best = v;
        }
        return best;
    }

    private double medianExcluding(double[] values, int n, int skipIndex) {
        int m = n - 1;
        if (scratchOthers.length < m) scratchOthers = new double[m];
        int k = 0;
        for (int i = 0; i < n; i++) {
            if (i != skipIndex) scratchOthers[k++] = values[i];
        }
        Arrays.sort(scratchOthers, 0, m);
        return (m & 1) == 1
                ? scratchOthers[m >>> 1]
                : (scratchOthers[(m >>> 1) - 1] + scratchOthers[m >>> 1]) / 2.0;
    }
}