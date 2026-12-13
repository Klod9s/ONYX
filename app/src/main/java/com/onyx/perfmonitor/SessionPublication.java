package com.onyx.perfmonitor;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;

/** All session writers share one process. Only the final same-directory rename
 * is serialized. Incomplete files never have a name visible to history or HYDRA. */
final class SessionPublication {
    private static final String PREFIX = ".onyx-writing-";
    private static boolean cleaned;

    private SessionPublication() {}

    static synchronized File stage(File dir) throws IOException {
        if (dir == null) throw new IOException("Session directory unavailable");
        if (!cleaned) {
            // No staging writer has started in this process yet. Recovery rows
            // use a different name and are never touched here.
            File[] stale = dir.listFiles((parent, name) ->
                    name.startsWith(PREFIX) && name.endsWith(".tmp"));
            if (stale != null) for (File file : stale) if (file.isFile()) file.delete();
            cleaned = true;
        }
        return File.createTempFile(PREFIX, ".tmp", dir);
    }

    static synchronized File publish(File staged, String base) throws IOException {
        if (!SessionFileManager.isSafeSessionFilename(base + ".csv") || staged.length() <= 0)
            throw new IOException("Invalid session");
        for (int suffix = 0; suffix <= 999999; suffix++) {
            String name = base + (suffix == 0 ? "" : "-" + suffix) + ".csv";
            File target = new File(staged.getParentFile(), name);
            if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) continue;
            if (!SessionFileManager.isSafeSessionFilename(name))
                throw new IOException("Session name already in use");
            return Files.move(staged.toPath(), target.toPath()).toFile();
        }
        throw new IOException("No session filename");
    }
}
