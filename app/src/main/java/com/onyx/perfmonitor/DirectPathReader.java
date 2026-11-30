package com.onyx.perfmonitor;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Reads nodes straight from this process (NONE mode, and the unit-test base). */
final class DirectPathReader extends GuardedPathReader {

    DirectPathReader() {
        super(DEFAULT_TIMEOUT_MS, DEFAULT_MAX_ABANDONED, 2);
    }

    @Override
    protected Result readNow(String path) {
        File file = new File(path);
        try (FileInputStream in = new FileInputStream(file)) {
            byte[] buffer = new byte[MAX_BYTES];
            int length = 0;
            int read;
            while (length < buffer.length
                    && (read = in.read(buffer, length, buffer.length - length)) > 0) {
                length += read;
            }
            String text = new String(buffer, 0, length, StandardCharsets.UTF_8);
            return text.trim().isEmpty() ? Result.of(Status.EMPTY) : Result.ok(text);
        } catch (FileNotFoundException e) {
            return Result.of(classify(e.getMessage()));
        } catch (IOException e) {
            // EIO, EINVAL, ENODEV...: the node exists but cannot be read.
            return Result.of(Status.ERROR);
        }
    }

    @Override
    protected List<String> listNow(String dir) {
        String[] names = new File(dir).list();
        if (names == null) return Collections.emptyList();
        Arrays.sort(names);
        return new ArrayList<>(Arrays.asList(names));
    }

    static Status classify(String message) {
        String m = message == null ? "" : message;
        if (m.contains("EACCES") || m.contains("EPERM")
                || m.contains("Permission denied") || m.contains("Operation not permitted")) {
            return Status.DENIED;
        }
        if (m.contains("ENOENT") || m.contains("No such file")) return Status.MISSING;
        return Status.ERROR;
    }
}
