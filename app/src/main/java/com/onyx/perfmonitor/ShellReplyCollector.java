package com.onyx.perfmonitor;

/** Assembles one command reply on the pipe reader, without per-line queue handoffs. */
final class ShellReplyCollector {
    static final class Reply {
        final String output;
        final boolean eof;

        Reply(String output, boolean eof) {
            this.output = output;
            this.eof = eof;
        }
    }

    static final Reply EOF = new Reply(null, true);
    private final int limit;
    private volatile String marker;
    private StringBuilder output = new StringBuilder(4096);
    private boolean truncated;

    ShellReplyCollector(int limit) {
        this.limit = limit;
    }

    // Called by the command owner before writing the command to the pipe.
    void expect(String marker) {
        this.marker = marker;
    }

    // Only the pipe reader touches the builder.
    Reply acceptLine(String line) {
        String expected = marker;
        if (expected != null && expected.equals(line)) {
            Reply reply = new Reply(truncated ? null : output.toString(), false);
            if (output.capacity() > 64 * 1024) output = new StringBuilder(4096);
            else output.setLength(0);
            truncated = false;
            marker = null;
            return reply;
        }
        if (!truncated) {
            if ((long) output.length() + line.length() + 1 > limit) truncated = true;
            else output.append(line).append('\n');
        }
        return null;
    }
}
