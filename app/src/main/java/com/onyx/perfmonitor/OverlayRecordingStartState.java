package com.onyx.perfmonitor;

/**
 * Process-local initialization state, confined to the main thread. A token
 * belongs to one start request; completion from an old request or service
 * instance cannot clear a newer pending request.
 */
final class OverlayRecordingStartState {
    private Object pending;

    Object begin() {
        pending = new Object();
        return pending;
    }

    void complete(Object token) {
        if (pending == token) pending = null;
    }

    boolean isPending() {
        return pending != null;
    }
}
