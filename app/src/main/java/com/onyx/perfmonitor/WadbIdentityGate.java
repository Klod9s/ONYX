package com.onyx.perfmonitor;

/** Process-wide identity lifetime gate. Reset is exclusive with all setup,
 * pairing and authenticated connection lifetimes. Never wait on the UI thread. */
final class WadbIdentityGate {
    static final WadbIdentityGate INSTANCE = new WadbIdentityGate();
    private int users;
    private boolean resetting;
    private long epoch;

    synchronized Lease acquire(boolean reset) {
        if (resetting || (reset && users != 0)) return null;
        if (reset) {
            resetting = true;
            epoch++;
        } else {
            users++;
        }
        return new Lease(this, reset);
    }

    synchronized long epoch() { return epoch; }
    synchronized boolean current(long value) { return !resetting && epoch == value; }

    static final class Lease implements AutoCloseable {
        private final WadbIdentityGate gate;
        private final boolean reset;
        private boolean closed;

        Lease(WadbIdentityGate gate, boolean reset) {
            this.gate = gate;
            this.reset = reset;
        }

        @Override public void close() {
            synchronized (gate) {
                if (closed) return;
                closed = true;
                if (reset) gate.resetting = false;
                else gate.users--;
            }
        }
    }
}
