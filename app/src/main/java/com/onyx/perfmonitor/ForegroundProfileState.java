package com.onyx.perfmonitor;

/** Latest confirmed profile target, plus a single attached overlay's invalidation listener. */
final class ForegroundProfileState {
    static final class Snapshot {
        final String pkg;
        final long timestamp;
        final long changedAt;
        Snapshot(String pkg, long timestamp, long changedAt) {
            this.pkg = pkg;
            this.timestamp = timestamp;
            this.changedAt = changedAt;
        }
    }

    private volatile Snapshot current = new Snapshot("", 0, 0);
    private Runnable listener;

    Snapshot snapshot() { return current; }

    synchronized void setListener(Runnable next) { listener = next; }

    synchronized void removeListener(Runnable expected) {
        if (listener == expected) listener = null;
    }

    // Called within the sample ownership publication lock. The listener must
    // only enqueue an invalidation, never resolve profiles or touch UI here.
    synchronized void publish(String pkg, boolean confirmed, long now) {
        Snapshot previous = current;
        if (!confirmed) {
            if (previous.timestamp != 0)
                current = new Snapshot(previous.pkg, 0, previous.changedAt);
            return;
        }
        boolean changed = !previous.pkg.equals(pkg);
        current = new Snapshot(pkg, now, changed ? now : previous.changedAt);
        if (changed) notifyListener();
    }

    synchronized void clear(long now) {
        boolean changed = !current.pkg.isEmpty();
        current = new Snapshot("", 0, now);
        if (changed) notifyListener();
    }

    private void notifyListener() {
        if (listener != null) {
            try { listener.run(); }
            catch (RuntimeException ignored) { /* periodic overlay refresh recovers */ }
        }
    }
}
