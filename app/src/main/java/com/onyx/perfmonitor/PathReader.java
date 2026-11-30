package com.onyx.perfmonitor;

import java.util.List;

/**
 * Read-only access to telemetry nodes for the hardware path scan. There is
 * deliberately no write operation anywhere in this interface.
 */
interface PathReader {
    /** Upper bound for one node read. /proc/stat on a large CPU is a few KB. */
    int MAX_BYTES = 8192;

    enum Status { OK, EMPTY, DENIED, MISSING, ERROR, TIMEOUT }

    final class Result {
        final Status status;
        /** Bounded text of the node; never null. */
        final String text;

        Result(Status status, String text) {
            this.status = status;
            this.text = text == null ? "" : text;
        }

        static Result of(Status status) {
            return new Result(status, "");
        }

        static Result ok(String text) {
            return new Result(Status.OK, text);
        }

        boolean ok() {
            return status == Status.OK;
        }
    }

    /** Reads at most {@link #MAX_BYTES} bytes of one node. */
    Result read(String path);

    /** Names inside a directory, or an empty list when it cannot be listed. */
    List<String> list(String dir);

    /**
     * Optional fast-path to locate devfreq and *.mali directories under
     * /sys/devices in one command instead of thousands of list() calls.
     * Returning null falls back to the standard BFS walk via list().
     */
    default List<String> findDeepGpuDirs() {
        return null;
    }

    /** How many reads the scanner may run at the same time. */
    int maxConcurrency();

    /** True once too many reads hung or the helper process died for good. */
    boolean isBroken();

    void close();
}
