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
    static boolean interactiveForDisplay(Context context, int displayId) {
        if (displayId < 0) return interactive(context);
        android.hardware.display.DisplayManager manager =
                context.getSystemService(android.hardware.display.DisplayManager.class);
        android.view.Display display = manager == null ? null : manager.getDisplay(displayId);
        return displayInteractive(displayId, display != null && display.isValid()
                ? display.getState() : android.view.Display.STATE_UNKNOWN, interactive(context));
    }

    static boolean displayInteractive(int displayId, int state, boolean deviceInteractive) {
        if (displayId < 0) return deviceInteractive;
        if (state == android.view.Display.STATE_UNKNOWN) return displayId == 0 && deviceInteractive;
        return state == android.view.Display.STATE_ON || state == android.view.Display.STATE_VR;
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
