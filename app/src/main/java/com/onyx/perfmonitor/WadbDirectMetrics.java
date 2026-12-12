package com.onyx.perfmonitor;

import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** Direct offline metrics only: one in-flight consumer per physical transport. */
final class WadbDirectMetrics {
    private final AtomicBoolean busy = new AtomicBoolean();

    interface Check { void run() throws Exception; }

    <T> T run(Check check, Callable<T> read, Consumer<Throwable> failureHandler) throws Exception {
        check.run();
        if (!busy.compareAndSet(false, true))
            throw new WadbRequestPolicy.LocalRejection("Offline metrics already in flight");
        try {
            // Ownership can change while acquiring the admission gate.
            check.run();
            T value;
            try {
                value = read.call();
            } catch (ObsoleteFpsProbeException | WadbRequestPolicy.LocalRejection expected) {
                throw expected;
            } catch (Exception | LinkageError failure) {
                // Only a failure of the actual request can retire the transport.
                failureHandler.accept(failure);
                if (failure instanceof Exception) throw (Exception) failure;
                throw new IOException("WADB request failed", failure);
            }
            // The Binder reply is drained. An obsolete owner or interrupted
            // consumer must drop it, not tear down a successor's live helper.
            check.run();
            return value;
        } finally {
            busy.set(false);
        }
    }
}
