package com.onyx.perfmonitor;

import android.app.TaskStackListener;

/** Uses the device's real framework Stub; the compile-only declarations are never shipped. */
final class OnyxTaskStackListener extends TaskStackListener {
    private final Runnable changed;

    OnyxTaskStackListener(Runnable changed) {
        this.changed = changed;
    }

    @Override public void onTaskStackChanged() { changed.run(); }
    @Override public void onTaskFocusChanged(int taskId, boolean focused) { changed.run(); }
    @Override public void onTaskMovedToFront(int taskId) { changed.run(); }
    @Override public void onTaskRemoved(int taskId) { changed.run(); }
    @Override public void onTaskDisplayChanged(int taskId, int displayId) { changed.run(); }
}
