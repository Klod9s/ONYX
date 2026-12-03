package com.onyx.perfmonitor;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

/** Scratch bytes belong to one reader thread, not a shared mutable Binder buffer. */
final class SensorTextReader {
    private final byte[] buffer = new byte[4096];

    String read(InputStream in, boolean firstLine) throws IOException {
        ByteArrayOutputStream overflow = null;
        int used = 0;
        for (;;) {
            int n = in.read(buffer, used, buffer.length - used);
            if (n <= 0) break;
            if (firstLine) {
                for (int i = used; i < used + n; i++) {
                    if (buffer[i] == '\n' || buffer[i] == '\r') {
                        if (overflow == null)
                            return new String(buffer, 0, i, StandardCharsets.UTF_8).trim();
                        overflow.write(buffer, 0, i);
                        return new String(overflow.toByteArray(), StandardCharsets.UTF_8).trim();
                    }
                }
            }
            used += n;
            if (used == buffer.length) {
                if (overflow == null) overflow = new ByteArrayOutputStream(buffer.length * 2);
                overflow.write(buffer, 0, used);
                used = 0;
            }
        }
        String result;
        if (overflow == null) result = new String(buffer, 0, used, StandardCharsets.UTF_8);
        else {
            overflow.write(buffer, 0, used);
            result = new String(overflow.toByteArray(), StandardCharsets.UTF_8);
        }
        return firstLine ? result.trim() : result;
    }
}
