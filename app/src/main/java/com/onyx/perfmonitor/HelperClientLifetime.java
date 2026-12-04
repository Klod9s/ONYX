package com.onyx.perfmonitor;

import java.util.HashSet;
import java.util.Set;

/** A process token, not an Activity/engine token. Terminal state cannot be revived. */
final class HelperClientLifetime<T> {
    interface Link<T> { void link(T owner) throws Exception; }
    private static final int MAX_OWNERS = 8;
    private final Set<T> owners = new HashSet<>();
    private boolean terminated;

    synchronized boolean register(T owner, Link<T> link) throws Exception {
        if (terminated || owner == null) return false;
        if (owners.contains(owner)) return true;
        if (owners.size() >= MAX_OWNERS) return false;
        // Death callbacks acquire the same monitor, so cannot see a half-registration.
        link.link(owner);
        owners.add(owner);
        return true;
    }

    synchronized boolean ownerDied(T owner) {
        if (terminated || !owners.remove(owner) || !owners.isEmpty()) return false;
        terminated = true;
        return true;
    }

    synchronized boolean expireUnregistered() {
        if (terminated || !owners.isEmpty()) return false;
        terminated = true;
        return true;
    }
}
