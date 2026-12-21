package com.onyx.perfmonitor;

import android.content.SharedPreferences;

/**
 * Process-local initialization state, confined to the main thread. A token
 * belongs to one start request; completion from an old request or service
 * instance cannot clear a newer pending request.
 */
final class OverlayRecordingStartState {
    private Object pending;
    private boolean initialized;

    // Both owners enter here on the main thread before they can start recording.
    // A persisted owner cannot survive process death. Keep recovery files untouched.
    void initialize(SharedPreferences state) {
        if (initialized) return;
        initialized = true;
        if (state.getBoolean("recording", false)) {
            state.edit().putBoolean("recording", false)
                    .putString("owner", FloatingFpsService.SESSION_OWNER_NONE)
                    .remove("start_elapsed_ms").apply();
        }
    }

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
