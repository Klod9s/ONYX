package com.onyx.perfmonitor;

/** Main-thread policy. Only overlays started by this policy may be stopped by it. */
final class OverlayAutomation {
    enum Action { NONE, SHOW, HIDE }
    private String suppressed = "";
    private boolean owned, keep;

    boolean owned() { return owned; }
    boolean keep() { return keep; }
    void restore(boolean persist) { owned = true; keep = persist; }

    void manualHide(String pkg) {
        suppressed = pkg;
        manualShow();
    }

    void manualShow() {
        owned = false;
        keep = false;
    }

    Action update(String pkg, boolean enabled, boolean start, boolean persist) {
        if (pkg == null || pkg.isEmpty() || "com.android.systemui".equals(pkg)
                || "com.android.permissioncontroller".equals(pkg)
                || "com.google.android.permissioncontroller".equals(pkg)) return Action.NONE;
        if (!pkg.equals(suppressed)) suppressed = "";
        if (!enabled) manualShow();
        if (start && suppressed.isEmpty()) {
            if (enabled && !owned) return Action.NONE;
            owned = true;
            keep = persist;
            return enabled ? Action.NONE : Action.SHOW;
        }
        if (owned && !keep) {
            manualShow();
            return Action.HIDE;
        }
        return Action.NONE;
    }

    Action disarm() {
        boolean hide = owned && !keep;
        suppressed = "";
        manualShow();
        return hide ? Action.HIDE : Action.NONE;
    }
}
