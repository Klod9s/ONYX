package com.onyx.perfmonitor;

/** A conservative troubleshooting hint, not a unit detector. Never changes scaling. */
final class BatteryReadingWarning {
    private static final long DURATION_MS = 15000, MAX_GAP_MS = 3000;
    private long since = -1, last = -1;
    private int kind;
    private boolean active;

    boolean observe(Sample sample, long now) {
        int next = classify(sample);
        if (next == 0) {
            reset();
            return false;
        }
        if (next != kind || last < 0 || now < last || now - last > MAX_GAP_MS) {
            since = now;
            active = false;
        }
        kind = next;
        last = now;
        active = now - since >= DURATION_MS;
        return active;
    }

    private static int classify(Sample s) {
        if (s == null || !s.currentValid || !s.powerValid || !s.batteryUnplugged
                || !Double.isFinite(s.currentMa) || !Double.isFinite(s.power)
                || !Double.isFinite(s.voltage) || s.voltage <= 0 || s.power >= 0)
            return 0;
        double watts = Math.abs(s.power);
        if (watts > 80) return 1;
        if (watts < 0.01 && watts > 0 && Math.abs(s.currentMa) < 3) return 2;
        return 0;
    }

    boolean active() { return active; }

    void reset() {
        since = last = -1;
        kind = 0;
        active = false;
    }
}
