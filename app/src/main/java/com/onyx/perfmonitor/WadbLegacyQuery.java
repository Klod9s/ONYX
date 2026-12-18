package com.onyx.perfmonitor;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** A framed unavailable result is safer than a disconnected stream.
 * One helper-local worker, no queued commands, no late reply publication.
 * Cancelling the FutureTask interrupts the existing shell reader's cleanup.
 * Even if a system service ignores interruption, that worker remains occupied.
 */
final class WadbLegacyQuery {
    private final Executor lane;
    private final long deadlineMs;

    WadbLegacyQuery() {
        this(new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS,
                new SynchronousQueue<>(), task -> {
                    Thread t = new Thread(task, "OnyxWadbLegacy");
                    t.setDaemon(true);
                    return t;
                }), WadbRequestPolicy.LEGACY_MS);
    }

    WadbLegacyQuery(Executor lane, long deadlineMs) {
        this.lane = lane;
        this.deadlineMs = deadlineMs;
    }

    static boolean handles(String command) {
        return "WF".equals(command) || "WL".equals(command) || "WHL".equals(command) || "WTS".equals(command)
                || command.startsWith("WT\t") || command.startsWith("WC\t") || command.startsWith("WG\t");
    }

    String read(Callable<String> work) {
        FutureTask<String> task = new FutureTask<>(work);
        try {
            lane.execute(task);
        } catch (RejectedExecutionException busy) {
            return "";
        }
        try {
            String reply = task.get(deadlineMs, TimeUnit.MILLISECONDS);
            return reply == null ? "" : reply;
        } catch (TimeoutException timeout) {
            task.cancel(true);
            return "";
        } catch (InterruptedException interrupted) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            return "";
        } catch (ExecutionException failure) {
            return "";
        }
    }
}
