package com.onyx.perfmonitor;

import java.util.concurrent.atomic.AtomicBoolean;

/** Runs potentially blocking root checks without holding up metric sampling. */
final class RootProbeRunner {
    private RootProbeRunner() {
    }

    static boolean startIfIdle(AtomicBoolean inProgress, Runnable probe) {
        if (!inProgress.compareAndSet(false, true)) return false;

        try {
            Thread thread = new Thread(() -> {
                try {
                    probe.run();
                } finally {
                    inProgress.set(false);
                }
            }, "OnyxRootProbe");
            thread.setDaemon(true);
            thread.start();
            return true;
        } catch (RuntimeException | Error e) {
            inProgress.set(false);
            throw e;
        }
    }
}
