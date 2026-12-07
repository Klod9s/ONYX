package com.onyx.perfmonitor;

import java.util.LinkedHashMap;

/** Short-lived, independently audited window-focus evidence, not a cached
 * foreground answer. Access is serialized by the backend ownership lock. */
final class WadbForegroundProofCache {
    static final long TTL_MS = 5_000;
    private static final int LIMIT = 8;
    private int flags = -1;
    private final LinkedHashMap<String, Proof> proofs = new LinkedHashMap<>(LIMIT, .75f, true);
    private static final class Proof {
        final Object owner;
        final long at;
        Proof(Object owner, long at) { this.owner = owner; this.at = at; }
    }

    void configure(int nextFlags) {
        if (flags != nextFlags) {
            proofs.clear();
            flags = nextFlags;
        }
    }

    boolean reuse(Object owner, int expectedFlags, String pkg, long now) {
        if (owner == null || flags != expectedFlags) return false;
        Proof proof = proofs.get(pkg);
        if (proof == null) return false;
        if (now < proof.at || now - proof.at >= TTL_MS) {
            proofs.remove(pkg);
            return false;
        }
        if (proof.owner == owner) return false;
        proofs.remove(pkg); // One handoff only; no sliding lifetime.
        return true;
    }

    void verified(Object owner, int expectedFlags, String pkg, long now) {
        if (owner == null || flags != expectedFlags || !ForegroundLookupPolicy.realApp(pkg)) return;
        proofs.put(pkg, new Proof(owner, now));
        if (proofs.size() > LIMIT) proofs.remove(proofs.keySet().iterator().next());
    }

    void clear(int expectedFlags) {
        if (flags == expectedFlags) proofs.clear();
    }
}
