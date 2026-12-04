package com.onyx.perfmonitor;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** One foreground reply per helper session, isolated from the normal shell collector. */
final class RootForegroundReplies {
    private Pending current;
    private boolean closed;
    private final String prefix;

    RootForegroundReplies() { this(RootMetricsHelper.FOREGROUND_REPLY); }

    RootForegroundReplies(String prefix) { this.prefix = prefix; }

    static final class Pending {
        final long id;
        private final CompletableFuture<String> reply = new CompletableFuture<>();
        Pending(long id) { this.id = id; }
        String await(long timeoutMs) throws Exception {
            return reply.get(timeoutMs, TimeUnit.MILLISECONDS);
        }
    }

    synchronized Pending begin(long id) {
        if (closed || current != null) throw new IllegalStateException("foreground lane unavailable");
        return current = new Pending(id);
    }

    synchronized boolean accept(String line) {
        if (!line.startsWith(prefix)) return false;
        int start = prefix.length();
        int end = line.indexOf('\t', start);
        if (end >= 0 && current != null
                && Long.toString(current.id).equals(line.substring(start, end))) {
            current.reply.complete(line.substring(end + 1));
        }
        // Consume even late or malformed foreground replies; never leak into telemetry.
        return true;
    }

    synchronized void end(Pending pending) {
        if (current == pending) current = null;
    }

    synchronized void close() {
        closed = true;
        if (current != null) current.reply.complete(null);
        current = null;
    }
}
