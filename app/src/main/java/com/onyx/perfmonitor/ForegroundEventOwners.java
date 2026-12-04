package com.onyx.perfmonitor;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

/** Bounded, worker-confined leases keyed by a unique Binder per ownership period. */
final class ForegroundEventOwners {
    private static final int MAX_OWNERS = 8;
    private final Map<Object, Long> leases = new HashMap<>();

    boolean renew(Object owner, long now) {
        prune(now);
        if (owner == null || (!leases.containsKey(owner) && leases.size() >= MAX_OWNERS))
            return false;
        leases.put(owner, now + TaskChangeSignal.LEASE_MS);
        return true;
    }

    boolean remove(Object owner, long now) {
        prune(now);
        return leases.remove(owner) != null;
    }

    boolean hasActive(long now) {
        prune(now);
        return !leases.isEmpty();
    }

    void clear() { leases.clear(); }

    private void prune(long now) {
        Iterator<Long> it = leases.values().iterator();
        while (it.hasNext()) if (it.next() <= now) it.remove();
    }
}
