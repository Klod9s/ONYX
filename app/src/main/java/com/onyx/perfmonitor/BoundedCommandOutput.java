package com.onyx.perfmonitor;

import java.io.IOException;
import java.io.Reader;

/** Drains the entire command output even when its reply exceeds the IPC cap. */
final class BoundedCommandOutput {
    private BoundedCommandOutput() {}

    static String read(Reader reader, char[] scratch, int limit) throws IOException {
        StringBuilder output = new StringBuilder(Math.min(4096, limit));
        boolean truncated = false;
        int count;
        while ((count = reader.read(scratch)) != -1) {
            int remaining = limit - output.length();
            if (count > remaining) {
                truncated = true;
                if (remaining > 0) output.append(scratch, 0, remaining);
            } else output.append(scratch, 0, count);
        }
        return truncated ? null : output.toString();
    }
}
