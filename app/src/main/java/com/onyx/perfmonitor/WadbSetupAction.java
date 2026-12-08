package com.onyx.perfmonitor;

/** The setup dialog exposes only the next safe normal action. */
enum WadbSetupAction {
    PAIR("Pair"), START("Start"), STOP("Stop");

    final String label;
    WadbSetupAction(String label) { this.label = label; }

    static WadbSetupAction resolve(boolean enabled, boolean pendingHelper, boolean paired) {
        // Pending cleanup is reconciled by the backend on the next Start.
        // It must not turn a disabled helper into an endless Stop button.
        if (enabled) return STOP;
        return paired ? START : PAIR;
    }
}
