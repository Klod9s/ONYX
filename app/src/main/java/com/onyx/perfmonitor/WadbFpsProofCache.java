package com.onyx.perfmonitor;

import java.util.LinkedHashMap;

/** Positive verification only, scoped to one physical helper session.
 * No FPS, counter values, raw latency data, sparse confidence or cooldowns. */
final class WadbFpsProofCache {
    static final long TTL_MS = 15_000;
    private static final int LIMIT = 32;
    private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>(LIMIT, .75f, true);

    private static final class Entry {
        final String layer;
        final long at;
        Entry(String layer, long at) { this.layer = layer; this.at = at; }
    }

    interface Access {
        boolean matches(String key, String layer, long now);
        void verified(String key, String layer, long now);
        void revoke(String key);
        void clear();
    }

    // The backend serializes access under its ownership lock.
    boolean matches(String key, String layer, long now) {
        Entry e = entries.get(key);
        if (e == null) return false;
        if (now < e.at || now - e.at >= TTL_MS || !layer.equals(e.layer)) {
            entries.remove(key);
            return false;
        }
        return true;
    }

    void verified(String key, String layer, long now) {
        if (layer == null || layer.isEmpty()) return;
        entries.put(key, new Entry(layer, now));
        if (entries.size() > LIMIT) entries.remove(entries.keySet().iterator().next());
    }

    void revoke(String key) { entries.remove(key); }
    void clear() { entries.clear(); }
}
