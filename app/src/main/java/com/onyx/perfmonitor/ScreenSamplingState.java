package com.onyx.perfmonitor;

import android.content.Context;
import android.os.PowerManager;

/** Immutable epochs reject samples from a previous screen-idle interval. */
final class ScreenSamplingState {
    static final class Snapshot {
        final boolean suspended;
        Snapshot(boolean suspended) { this.suspended = suspended; }
    }
    private volatile Snapshot current = new Snapshot(false);
    static boolean shouldSuspend(boolean interactive, boolean recording) {
        return !interactive && !recording;
    }
    static boolean interactive(Context context) {
        PowerManager power = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
        return power == null || power.isInteractive();
    }
    Snapshot snapshot() { return current; }
    // Engine transitions are serialized under its monitor.
    boolean update(boolean suspended) {
        if (current.suspended == suspended) return false;
        current = new Snapshot(suspended);
        return true;
    }
    boolean accepts(Snapshot started) {
        return !started.suspended && current == started;
    }
}
