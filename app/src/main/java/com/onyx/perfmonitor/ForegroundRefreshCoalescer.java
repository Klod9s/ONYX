package com.onyx.perfmonitor;

import java.util.function.Consumer;
import java.util.function.Predicate;

/** At most one queued main-thread invalidation; never queues an old profile payload. */
final class ForegroundRefreshCoalescer {
    private final Predicate<Runnable> post;
    private final Consumer<Runnable> remove;
    private final Runnable refresh;
    private final Runnable dispatch = this::dispatch;
    private boolean pending;
    private boolean closed;

    ForegroundRefreshCoalescer(Predicate<Runnable> post, Consumer<Runnable> remove, Runnable refresh) {
        this.post = post;
        this.remove = remove;
        this.refresh = refresh;
    }

    synchronized void request() {
        if (closed || pending) return;
        pending = true;
        try {
            if (!post.test(dispatch)) pending = false;
        } catch (RuntimeException ignored) {
            pending = false;
        }
    }

    private void dispatch() {
        synchronized (this) {
            if (closed || !pending) return;
            pending = false;
        }
        // Release the scheduling lock before doing any UI or store work.
        // An event arriving during refresh can enqueue exactly one follow-up.
        refresh.run();
    }

    synchronized void close() {
        closed = true;
        pending = false;
        remove.accept(dispatch);
    }
}
