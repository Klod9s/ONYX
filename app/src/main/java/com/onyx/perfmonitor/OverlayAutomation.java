package com.onyx.perfmonitor;

/** Main-thread policy. Only overlays started by this policy may be stopped by it. */
final class OverlayAutomation {
    enum Action { NONE, SHOW, HIDE }
    private String suppressed = "";
    private String failedPackage = "";
    private int failures;
    private long retryAt;
    private boolean owned, keep;

    String suppressedPackage() { return suppressed; }
    boolean owned() { return owned; }
    boolean keep() { return keep; }
    void restore(boolean persist) { owned = true; keep = persist; }

    void manualHide(String pkg) {
        manualShow();
        suppressed = pkg == null ? "" : pkg;
    }

    void manualShow() {
        suppressed = "";
        resetFailures();
        releaseOwnership();
    }

    private void releaseOwnership() {
        owned = false;
        keep = false;
    }

    Action update(String pkg, boolean enabled, boolean start, boolean persist) {
        return update(pkg, enabled, start, persist, 0);
    }

    private void resetFailures() {
        failedPackage = "";
        failures = 0;
        retryAt = 0;
    }

    void attachmentFailed(String pkg, long now) {
        releaseOwnership();
        if (!failedPackage.equals(pkg)) resetFailures();
        failedPackage = pkg;
        failures++;
        // Three retries, driven by existing foreground observations only.
        retryAt = now + (6000L << Math.min(2, failures - 1));
    }

    boolean observe(String pkg) {
        if (pkg == null || pkg.isEmpty() || "com.android.systemui".equals(pkg)
                || "com.android.permissioncontroller".equals(pkg)
                || "com.google.android.permissioncontroller".equals(pkg)) return false;
        if (!pkg.equals(suppressed)) suppressed = "";
        if (!pkg.equals(failedPackage) && failures != 0) resetFailures();
        return true;
    }

    Action update(String pkg, boolean enabled, boolean start, boolean persist, long now) {
        if (!observe(pkg)) return Action.NONE;
        if (enabled) {
            // A profile switch changes presentation, never the launch policy.
            resetFailures();
            if (!owned || keep || start) return Action.NONE;
            releaseOwnership();
            return Action.HIDE;
        }
        releaseOwnership();
        if (!start) resetFailures();
        if (start && suppressed.isEmpty()) {
            if (failures > 3 || now < retryAt) return Action.NONE;
            owned = true;
            keep = persist;
            return Action.SHOW;
        }
        return Action.NONE;
    }

    Action disarm() {
        boolean hide = owned && !keep;
        manualShow();
        return hide ? Action.HIDE : Action.NONE;
    }
}
