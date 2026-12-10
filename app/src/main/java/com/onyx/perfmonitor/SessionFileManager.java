package com.onyx.perfmonitor;

import android.content.SharedPreferences;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** File-system operations for saved session history. */
final class SessionFileManager {

    private SessionFileManager() {
    }

    static final long MAX_IMPORT_BYTES = 20L * 1024L * 1024L;

    static boolean isImportSizeAllowed(long sizeBytes) {
        // Negative values mean the document provider cannot report its size;
        // the streaming byte counter below still enforces the hard limit.
        return sizeBytes < 0 || sizeBytes <= MAX_IMPORT_BYTES;
    }

    /**
     * Accept only ONYX-owned session filenames. Never allow a caller-provided
     * path, separator, hidden filename, or arbitrary extension into filesDir.
     */
    static boolean isSafeSessionFilename(String filename) {
        return filename != null
                && filename.length() <= 96
                && filename.matches("session_(?:imported_)?[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{2}-[0-9]{2}-[0-9]{2}(?:-[0-9]{1,6})?\\.csv");
    }

    private static File resolveSessionFile(File filesDir, String filename)
            throws java.io.IOException {
        if (filesDir == null || !isSafeSessionFilename(filename)) {
            throw new java.io.IOException("Invalid session filename.");
        }
        File root = filesDir.getCanonicalFile();
        File file = new File(root, filename).getCanonicalFile();
        if (!root.equals(file.getParentFile())) {
            throw new java.io.IOException("Invalid session path.");
        }
        return file;
    }

    static List<String> listVisibleSessionNames(
            File filesDir, Collection<String> pendingDeletes) {
        List<String> names = new ArrayList<>();
        File[] files = filesDir.listFiles((dir, name) ->
                isSafeSessionFilename(name) && !pendingDeletes.contains(name));
        if (files != null) {
            for (File file : files) {
                names.add(file.getName());
            }
        }
        return names;
    }


    static List<SessionItem> loadHistoryItems(
            android.content.Context context,
            File folder,
            Collection<String> hiddenNames) {
        File[] files = folder.listFiles((dir, name) ->
                isSafeSessionFilename(name) && !hiddenNames.contains(name));

        List<SessionItem> items = new ArrayList<>();
        if (files != null) {
            java.util.Arrays.sort(files,
                    (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (File file : files) {
                SessionData meta = SessionData.readMeta(context, file);
                long when = meta != null
                        ? meta.sessionDate().getTime() : file.lastModified();
                items.add(new SessionItem(
                        file.getName(),
                        file.lastModified(),
                        when,
                        meta != null ? meta.deviceLabel() : "Unknown device",
                        meta != null && meta.imported,
                        meta != null ? meta.originalName : ""));
            }
        }
        return items;
    }


    static ImportResult importSession(
            android.content.ContentResolver resolver,
            android.net.Uri uri,
            File filesDir,
            SharedPreferences metadata) {
        File dest = null;
        try {
            String original = "unknown.csv";
            try (android.database.Cursor cursor = resolver.query(
                    uri, null, null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int index = cursor.getColumnIndex(
                            android.provider.OpenableColumns.DISPLAY_NAME);
                    if (index >= 0 && !cursor.isNull(index)) {
                        original = cursor.getString(index);
                    }
                }
            }

            // Reject providers that report an oversized file before copying it.
            try (android.database.Cursor cursor = resolver.query(
                    uri, new String[]{android.provider.OpenableColumns.SIZE},
                    null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    int sizeIndex = cursor.getColumnIndex(
                            android.provider.OpenableColumns.SIZE);
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        long reportedSize = cursor.getLong(sizeIndex);
                        if (!isImportSizeAllowed(reportedSize)) {
                            return new ImportResult(false,
                                    "Import rejected: CSV exceeds the 20 MB limit.");
                        }
                    }
                }
            }

            String stamp = new java.text.SimpleDateFormat(
                    "yyyy-MM-dd_HH-mm-ss", java.util.Locale.US)
                    .format(new java.util.Date());
            String baseName = "session_imported_" + stamp;
            dest = resolveSessionFile(filesDir, baseName + ".csv");
            int suffix = 1;
            while (!dest.createNewFile()) {
                if (!dest.exists() || suffix > 999999) {
                    throw new java.io.IOException(
                            "Could not reserve an import filename.");
                }
                dest = resolveSessionFile(
                        filesDir, baseName + "-" + suffix++ + ".csv");
            }

            try (java.io.InputStream input = resolver.openInputStream(uri)) {
                copyImportStream(input, dest);
            }

            if (!isValidImportedSession(dest)) {
                return new ImportResult(
                        false, "Not a valid ONYX session CSV, "
                                + "or too large for this device");
            }

            metadata.edit()
                    .putString(dest.getName() + ".original", original)
                    .putLong(dest.getName() + ".imported_at",
                            System.currentTimeMillis())
                    .apply();

            long originalTimestamp = getOriginalSessionTimestamp(original);
            if (originalTimestamp >= 0) {
                dest.setLastModified(originalTimestamp);
            }

            return new ImportResult(true, "Session imported");
        } catch (ImportTooLargeException e) {
            if (dest != null) {
                dest.delete();
            }
            return new ImportResult(false,
                    "Import rejected: CSV exceeds the 20 MB limit.");
        } catch (Exception e) {
            if (dest != null) {
                dest.delete();
            }
            return new ImportResult(false, "Import failed: " + e.getMessage());
        }
    }

    static boolean isValidImportedSession(File file) {
        if (file != null && SessionData.load(file) != null) {
            return true;
        }
        if (file != null) {
            file.delete();
        }
        return false;
    }

    static long getOriginalSessionTimestamp(String originalFilename) {
        if (originalFilename == null) {
            return -1L;
        }
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2})")
                .matcher(originalFilename);
        if (!matcher.find()) {
            return -1L;
        }
        try {
            java.text.SimpleDateFormat format = new java.text.SimpleDateFormat(
                    "yyyy-MM-dd_HH-mm-ss", java.util.Locale.US);
            format.setLenient(false);
            java.util.Date when = format.parse(matcher.group(1));
            return when == null ? -1L : when.getTime();
        } catch (java.text.ParseException ignored) {
            return -1L;
        }
    }

    static void copyImportStream(
            java.io.InputStream input,
            File destination) throws java.io.IOException {
        if (input == null) {
            throw new java.io.IOException("Could not open file.");
        }
        try (java.io.InputStream source = input;
             java.io.FileOutputStream output =
                     new java.io.FileOutputStream(destination)) {
            byte[] buffer = new byte[8192];
            int count;
            long totalBytes = 0;
            while ((count = source.read(buffer)) != -1) {
                if (count > MAX_IMPORT_BYTES - totalBytes) {
                    throw new ImportTooLargeException();
                }
                totalBytes += count;
                output.write(buffer, 0, count);
            }
        } catch (java.io.IOException e) {
            destination.delete();
            throw e;
        }
    }

    private static final class ImportTooLargeException extends java.io.IOException {
    }

    static final class ImportResult {
        final boolean success;
        final String message;

        ImportResult(boolean success, String message) {
            this.success = success;
            this.message = message;
        }
    }


    static void copySessionToUri(
            android.content.ContentResolver resolver,
            android.net.Uri uri,
            File filesDir,
            String filename) throws java.io.IOException {
        File source = resolveSessionFile(filesDir, filename);
        if (!source.isFile()) {
            throw new java.io.IOException("Session file not found.");
        }
        java.io.OutputStream output = resolver.openOutputStream(uri);
        copySessionToOutputStream(source, output);
    }

    static void copySessionToOutputStream(
            File filesDir,
            String filename,
            java.io.OutputStream output) throws java.io.IOException {
        File source = resolveSessionFile(filesDir, filename);
        if (!source.isFile()) {
            throw new java.io.IOException("Session file not found.");
        }
        copySessionToOutputStream(source, output);
    }

    private static void copySessionToOutputStream(
            File source,
            java.io.OutputStream output) throws java.io.IOException {
        if (output == null) {
            throw new java.io.IOException("Could not open destination.");
        }
        try (java.io.FileInputStream input = new java.io.FileInputStream(source);
             java.io.OutputStream destination = output) {
            byte[] buffer = new byte[8192];
            int length;
            while ((length = input.read(buffer)) != -1) {
                destination.write(buffer, 0, length);
            }
        }
    }

    static int writeSessionsZip(
            android.content.ContentResolver resolver,
            android.net.Uri uri,
            File filesDir,
            Collection<String> names) throws java.io.IOException {
        java.io.OutputStream output = resolver.openOutputStream(uri);
        if (output == null) {
            throw new java.io.IOException("Could not open destination.");
        }
        return writeSessionsZip(output, filesDir, names);
    }

    static int writeSessionsZip(
            java.io.OutputStream output,
            File filesDir,
            Collection<String> names) throws java.io.IOException {
        if (output == null) {
            throw new java.io.IOException("Could not open destination.");
        }
        int count = 0;
        byte[] buffer = new byte[64 * 1024];
        try (java.util.zip.ZipOutputStream zip =
                     new java.util.zip.ZipOutputStream(
                             new java.io.BufferedOutputStream(output, 64 * 1024))) {
            for (String name : names) {
                File file = resolveSessionFile(filesDir, name);
                if (!file.isFile()) {
                    continue;
                }

                zip.putNextEntry(new java.util.zip.ZipEntry(name));
                try (java.io.InputStream input =
                             new java.io.BufferedInputStream(
                                     new java.io.FileInputStream(file), 64 * 1024)) {
                    int length;
                    while ((length = input.read(buffer)) != -1) {
                        zip.write(buffer, 0, length);
                    }
                }
                zip.closeEntry();
                count++;
            }
        }
        return count;
    }


    static void finalizePendingDeletes(
            File filesDir,
            SharedPreferences metadata,
            Collection<String> pendingDeletes,
            boolean deleteHistoryFile) {
        if (!pendingDeletes.isEmpty()) {
            // Preserve import metadata when a session file could not be removed.
            // A missing file is already deleted, so its stale metadata can be cleared.
            Collection<String> deleted =
                    deletePendingSessionFiles(filesDir, pendingDeletes);
            if (!deleted.isEmpty()) {
                SharedPreferences.Editor editor = metadata.edit();
                for (String name : deleted) {
                    editor.remove(name + ".original")
                            .remove(name + ".imported_at").remove(name + ".label");
                }
                editor.apply();
            }
        }

        if (deleteHistoryFile) {
            deleteHistoryFile(filesDir);
        }
    }

    /** Deletes only safe ONYX session files from the supplied directory. */
    static Collection<String> deletePendingSessionFiles(
            File filesDir, Collection<String> pendingDeletes) {
        List<String> deleted = new ArrayList<>();
        if (filesDir == null || pendingDeletes == null) {
            return deleted;
        }
        for (String name : pendingDeletes) {
            if (!isSafeSessionFilename(name)) {
                continue;
            }
            try {
                File file = resolveSessionFile(filesDir, name);
                if (!file.exists() || file.delete()) {
                    deleted.add(name);
                }
            } catch (java.io.IOException ignored) {
                // Ignore invalid or non-canonical paths.
            }
        }
        return deleted;
    }

    /** Removes the persisted history index when the user clears history. */
    static void deleteHistoryFile(File filesDir) {
        if (filesDir == null) {
            return;
        }
        File historyFile = new File(filesDir, "session_history.txt");
        if (historyFile.isFile()) {
            historyFile.delete();
        }
    }

    /**
     * Accept only ONYX-owned overlay recovery filenames inside filesDir.
     */
    static boolean isSafeRecoveryFilename(String filename) {
        return filename != null
                && filename.length() <= 96
                && filename.matches("overlay_recovery_[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{2}-[0-9]{2}-[0-9]{2}(?:-[0-9]{1,6})?\\.tmp");
    }

    private static File resolveRecoveryFile(File filesDir, String filename)
            throws java.io.IOException {
        if (filesDir == null || !isSafeRecoveryFilename(filename)) {
            throw new java.io.IOException("Invalid recovery filename.");
        }
        File root = filesDir.getCanonicalFile();
        File file = new File(root, filename).getCanonicalFile();
        if (!root.equals(file.getParentFile())) {
            throw new java.io.IOException("Invalid recovery path.");
        }
        return file;
    }

    /**
     * Moves an orphaned overlay_session_rows.tmp into overlay_recovery_*.tmp
     * when no overlay recording is actively running in this process.
     */
    static boolean preserveOrphanedOverlayRows(File filesDir, boolean recordingInProcess) {
        if (filesDir == null || recordingInProcess) {
            return false;
        }
        File rows = new File(filesDir, "overlay_session_rows.tmp");
        if (!rows.isFile()) {
            return false;
        }
        return OverlaySessionRecorder.preserveUnfinishedRows(rows, filesDir);
    }

    static List<String> listRecoveryFileNames(File filesDir) {
        List<String> names = new ArrayList<>();
        if (filesDir == null) {
            return names;
        }
        File[] files = filesDir.listFiles((dir, name) -> isSafeRecoveryFilename(name));
        if (files != null) {
            java.util.Arrays.sort(files,
                    (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (File file : files) {
                if (file.isFile()) {
                    names.add(file.getName());
                }
            }
        }
        return names;
    }

    static boolean deleteRecoveryFile(File filesDir, String filename) {
        try {
            File file = resolveRecoveryFile(filesDir, filename);
            return !file.exists() || file.delete();
        } catch (java.io.IOException ignored) {
            return false;
        }
    }

    static boolean recoverSessionFile(File filesDir, String filename) {
        return recoverSessionFile(
                filesDir,
                filename,
                OverlaySessionRecorder.deviceName(),
                android.os.Build.VERSION.RELEASE);
    }

    static boolean recoverSessionFile(
            File filesDir,
            String filename,
            String device,
            String androidRelease) {
        File recoveryFile;
        try {
            recoveryFile = resolveRecoveryFile(filesDir, filename);
        } catch (java.io.IOException ignored) {
            return false;
        }
        if (!recoveryFile.isFile()) {
            return false;
        }

        String stamp = extractRecoveryStamp(filename);
        String baseName = "session_" + stamp;
        long lastTimeMs = readLastRowTimeMs(recoveryFile);

        String summary = lastTimeMs >= 0
                ? String.format(java.util.Locale.US,
                "Run time: %.1f minutes (recovered)\nBattery level: unavailable",
                lastTimeMs / 60000.0)
                : "Recovered from interrupted overlay recording";

        String safeDevice = device != null && !device.isEmpty() ? device : "Unknown device";
        String safeAndroid = androidRelease != null && !androidRelease.isEmpty()
                ? androidRelease : "Unknown";

        String meta = "SESSION INFO\nDevice,\"" +
                safeDevice.replace("\"", "\"\"") + "\"\n" +
                "Android," + safeAndroid + "\n" +
                "Mode,RECOVERED\n" +
                "Summary\n\"" + summary.replace("\"", "\"\"") +
                "\"\n\nPERFORMANCE READINGS\n";

        return OverlaySessionRecorder.finalizeRowsFile(
                recoveryFile, filesDir, baseName, meta, true);
    }

    private static String extractRecoveryStamp(String filename) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("(\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2})")
                .matcher(filename);
        if (matcher.find()) {
            return matcher.group(1);
        }
        return new java.text.SimpleDateFormat(
                "yyyy-MM-dd_HH-mm-ss", java.util.Locale.US)
                .format(new java.util.Date());
    }

    private static long readLastRowTimeMs(File recoveryFile) {
        long lastTimeMs = -1L;
        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(
                        new java.io.FileInputStream(recoveryFile),
                        java.nio.charset.StandardCharsets.UTF_8))) {
            // Skip CSV header line.
            reader.readLine();
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) continue;
                // Column 0 is MM:SS, column 1 is elapsed timeMs (both before quoted app name).
                String[] prefix = line.split(",", 3);
                if (prefix.length >= 2) {
                    try {
                        long parsed = Long.parseLong(prefix[1].trim());
                        if (parsed >= 0) {
                            lastTimeMs = parsed;
                        }
                    } catch (NumberFormatException ignored) {
                        // Ignore truncated trailing lines from an abrupt kill.
                    }
                }
            }
        } catch (java.io.IOException ignored) {
            return -1L;
        }
        return lastTimeMs;
    }
}

