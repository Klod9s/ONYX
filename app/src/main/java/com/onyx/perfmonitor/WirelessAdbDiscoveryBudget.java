package com.onyx.perfmonitor;

import java.util.HashMap;
import java.util.Map;

/** One budget per automatic recovery round, including direct and mDNS candidates.
 * Manual setup and hardware scans retain their existing discovery behavior. */
final class WirelessAdbDiscoveryBudget {
    static final int MAX_ATTEMPTS = 6;
    static final int MAX_PER_PORT = 2;
    static final long PORT_RETRY_MS = 5000;
    static final long RESOLVE_INTERVAL_MS = 3000;
    private static final class Attempt {
        int count;
        long last;
    }
    private final Map<Integer, Attempt> ports = new HashMap<>();
    private int total;

    boolean exhausted() { return total >= MAX_ATTEMPTS; }
    int attempts() { return total; }

    boolean acquire(int port, long now) {
        if (port <= 1024 || port > 65535 || exhausted()) return false;
        Attempt a = ports.get(port);
        if (a != null && (a.count >= MAX_PER_PORT
                || now - a.last < PORT_RETRY_MS)) return false;
        if (a == null) {
            a = new Attempt();
            ports.put(port, a);
        }
        a.count++;
        a.last = now;
        total++;
        return true;
    }
}
