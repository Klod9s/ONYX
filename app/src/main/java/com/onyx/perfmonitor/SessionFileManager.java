package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** File-system operations for saved session history. */
final class SessionFileManager {

    private static final java.util.regex.Pattern SESSION_NAME =
            java.util.regex.Pattern.compile("session_(?:imported_)?[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{2}-[0-9]{2}-[0-9]{2}(?:-[0-9]{1,6})?\\.csv");
    private static final java.util.regex.Pattern RECOVERY_NAME =
            java.util.regex.Pattern.compile("overlay_recovery_[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{2}-[0-9]{2}-[0-9]{2}(?:-[0-9]{1,6})?\\.tmp");
    private static final java.util.regex.Pattern TIMESTAMP_PATTERN =
            java.util.regex.Pattern.compile("(\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2})");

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
                && SESSION_NAME.matcher(filename).matches();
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
        return loadHistoryItems(context, folder, hiddenNames, java.util.Collections.emptyMap(), () -> false);
    }

    static List<SessionItem> loadHistoryItems(Context context, File folder, Collection<String> hiddenNames,
            java.util.Map<String, SessionItem> previous, java.util.function.BooleanSupplier stale) {
        if (stale.getAsBoolean()) return java.util.Collections.emptyList();
        File[] files = folder.listFiles((dir, name) ->
                isSafeSessionFilename(name) && !hiddenNames.contains(name));

        List<SessionItem> items = new ArrayList<>();
        if (files != null) {
            SharedPreferences metadata = previous.isEmpty() || context == null ? null
                    : context.getSharedPreferences("session_meta", Context.MODE_PRIVATE);
            for (File file : files) {
                if (stale.getAsBoolean()) return java.util.Collections.emptyList();
                long modified = file.lastModified();
                long length = file.length();
                SessionItem cached = previous.get(file.getName());
                if (cached != null && cached.canReuse(modified, length,
                        SessionData.originalName(metadata, file.getName()))) {
                    items.add(cached);
                    continue;
                }
                SessionData meta = SessionData.readMeta(context, file);
                long when = meta != null
                        ? meta.sessionDate().getTime() : modified;
                items.add(new SessionItem(
                        file.getName(),
                        modified,
                        when,
                        meta != null ? meta.deviceLabel() : "Unknown device",
                        meta != null && meta.imported,
                        meta != null ? meta.originalName : "", length, meta));
            }
        }
        items.sort(java.util.Comparator.comparingLong((SessionItem item) -> item.lastModified)
                .reversed().thenComparing(item -> item.fileName));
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
                        String rawName = cursor.getString(index);
                        if (rawName != null) {
                            rawName = rawName.replace('\r', ' ').replace('\n', ' ').trim();
                            if (!rawName.isEmpty()) {
                                original = rawName.length() > 512 ? rawName.substring(0, 512) : rawName;
                            }
                        }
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
            dest = SessionPublication.stage(filesDir);
            try (java.io.InputStream input = resolver.openInputStream(uri)) {
                copyImportStream(input, dest);
            }

            if (!isValidImportedSession(dest)) {
                return new ImportResult(
                        false, "Not a valid ONYX session CSV, "
                                + "or too large for this device");
            }

            long originalTimestamp = importTimestamp(dest, original);
            if (originalTimestamp >= 0) dest.setLastModified(originalTimestamp);
            File published = SessionPublication.publish(dest, baseName);
            metadata.edit()
                    .putString(published.getName() + ".original", original)
                    .putLong(published.getName() + ".imported_at", System.currentTimeMillis())
                    .apply();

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
        if (file != null && SessionData.isValidSession(file)) {
            return true;
        }
        if (file != null) {
            file.delete();
        }
        return false;
    }

    static long importTimestamp(File file, String originalFilename) {
        SessionData meta = SessionData.readMeta(null, file);
        return meta != null && meta.embeddedTimestamp() >= 0
                ? meta.embeddedTimestamp() : getOriginalSessionTimestamp(originalFilename);
    }

    static long getOriginalSessionTimestamp(String originalFilename) {
        if (originalFilename == null) {
            return -1L;
        }
        java.util.regex.Matcher matcher = TIMESTAMP_PATTERN.matcher(originalFilename);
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


    static void copySessionToUri(Context context, android.net.Uri uri, String filename) throws IOException {
        File source = resolveSessionFile(context.getFilesDir(), filename);
        if (!source.isFile()) throw new IOException("Session file not found.");
        String name = SessionLabels.exportName(context, filename);
        copySessionToOutputStream(context, source, name, context.getContentResolver().openOutputStream(uri));
    }

    static void copySessionToOutputStream(File filesDir, String filename,
                                          java.io.OutputStream output) throws IOException {
        File source = resolveSessionFile(filesDir, filename);
        if (!source.isFile()) throw new IOException("Session file not found.");
        copySessionToOutputStream(null, source, filename, output);
    }

    static void copySessionToOutputStream(Context context, File source, String name,
                                          java.io.OutputStream output) throws IOException {
        if (output == null) throw new IOException("Could not open destination.");
        try (java.io.OutputStream destination = output) {
            writeExport(context, source, name, destination, new byte[8192]);
        }
    }

    // A custom name removes the only date in older recordings. Add it to the exported
    // header once, without rewriting any readings or changing the original file.
    private static void writeExport(Context context, File source, String name,
                                    java.io.OutputStream out, byte[] buffer) throws IOException {
        try (java.io.BufferedInputStream input = new java.io.BufferedInputStream(
                new java.io.FileInputStream(source))) {
            if (!source.getName().equals(name)) {
                SessionData meta = SessionData.readMeta(context, source);
                if (meta != null && meta.embeddedTimestamp() < 0) {
                    writeExportDate(input, out, buffer, meta.recordingDateLine());
                }
            }
            int length;
            while ((length = input.read(buffer)) != -1) out.write(buffer, 0, length);
        }
    }

    private static void writeExportDate(java.io.BufferedInputStream input, java.io.OutputStream out,
                                        byte[] buffer, String dateLine) throws IOException {
        // Keep the format signature first. Legacy files may start directly with metadata.
        int limit = "ONYX SESSION\r\n".length();
        input.mark(limit);
        int length = 0;
        while (length < limit) {
            int next = input.read();
            if (next == -1) {
                input.reset();
                return;
            }
            buffer[length++] = (byte) next;
            if (next == '\n') break;
        }
        String first = new String(buffer, 0, length, StandardCharsets.UTF_8).trim();
        if ("SESSION INFO".equals(first) || "ONYX SESSION".equals(first)) {
            out.write(buffer, 0, length);
        } else {
            input.reset();
        }
        out.write(dateLine.getBytes(StandardCharsets.UTF_8));
    }

    static int writeSessionsZip(Context context, android.net.Uri uri,
                                Collection<String> names) throws IOException {
        return writeSessionsZip(context, context.getContentResolver().openOutputStream(uri),
                context.getFilesDir(), names, id -> SessionLabels.exportName(context, id));
    }

    static int writeSessionsZip(
            java.io.OutputStream output,
            File filesDir,
            Collection<String> names) throws java.io.IOException {
        return writeSessionsZip(output, filesDir, names, name -> name);
    }

    static int writeSessionsZip(java.io.OutputStream output, File filesDir, Collection<String> names,
                                java.util.function.Function<String,String> exportName) throws java.io.IOException {
        return writeSessionsZip(null, output, filesDir, names, exportName);
    }

    private static int writeSessionsZip(Context context, java.io.OutputStream output, File filesDir,
                                        Collection<String> names, java.util.function.Function<String,String> exportName)
            throws IOException {
        SessionExportNames entries = new SessionExportNames();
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

                String entryName = entries.unique(exportName.apply(name));
                zip.putNextEntry(new java.util.zip.ZipEntry(entryName));
                writeExport(context, file, entryName, zip, buffer);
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
                    editor.remove(name + ".original").remove(name + ".restored")
                            .remove(name + ".imported_at").remove(name + ".label")
                            .remove(name + ".local").remove(name + ".group");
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
                && RECOVERY_NAME.matcher(filename).matches();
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

    enum RecoveryResult { COMPLETE, PARTIAL, ALREADY_SAVED, FAILED }

    static RecoveryResult recoverRecording(File filesDir, String filename) {
        return recoverRecording(filesDir, filename, OverlaySessionRecorder.deviceName(),
                android.os.Build.VERSION.RELEASE, true);
    }

    /** Strict callers require a complete session and never publish a partial copy. */
    static boolean recoverSessionFile(File filesDir, String filename, String device, String androidRelease) {
        return recoverRecording(filesDir, filename, device, androidRelease, false) == RecoveryResult.COMPLETE;
    }

    // Serialize recovery retries across activity recreation. Ordinary recording
    // and session publication do not acquire this lock.
    static synchronized RecoveryResult recoverRecording(File filesDir, String filename, String device,
                                                       String androidRelease, boolean allowPartial) {
        try {
            File source = resolveRecoveryFile(filesDir, filename);
            if (!source.isFile()) return RecoveryResult.FAILED;
            String base = "session_" + extractRecoveryStamp(filename);
            String meta = "SESSION INFO\nDevice," + SessionCsvFormatter.quoteSafeText(
                    device == null || device.isEmpty() ? "Unknown device" : device)
                    + "\nAndroid," + (androidRelease == null || androidRelease.isEmpty() ? "Unknown" : androidRelease)
                    + "\nMode,RECOVERED\n";
            OverlaySessionRecorder.RecoveryScan scan = OverlaySessionRecorder.scanRows(source);
            if (scan.completeBytes == source.length()) {
                String summary = scan.lastTimeMs >= 0
                        ? String.format(java.util.Locale.US,
                        "Run time: %.1f minutes (recovered)\nBattery level: unavailable",
                        scan.lastTimeMs / 60000.0)
                        : "Recovered from interrupted overlay recording";
                String info = meta + "Meta Recovery source," + filename + "\nSummary\n"
                        + SessionCsvFormatter.quoteSafeText(summary)
                        + "\n\nPERFORMANCE READINGS\n";
                if (OverlaySessionRecorder.finalizeRowsFile(source, filesDir, base, info, scan)) {
                    return source.exists() ? RecoveryResult.ALREADY_SAVED : RecoveryResult.COMPLETE;
                }
            }
            if (!allowPartial) return RecoveryResult.FAILED;
            return savePartialCopy(source, filesDir, base, meta);
        } catch (IOException | RuntimeException error) {
            return RecoveryResult.FAILED;
        }
    }

    private static RecoveryResult savePartialCopy(File source, File dir, String base, String meta)
            throws IOException {
        File staged = SessionPublication.stage(dir);
        try {
            try (FileOutputStream stream = new FileOutputStream(staged);
                 BufferedWriter out = new BufferedWriter(new OutputStreamWriter(stream, StandardCharsets.UTF_8))) {
                out.write(meta);
                out.write("Meta Recovery,Partial\nMeta Recovery source," + source.getName()
                        + "\nSummary\n\"Partial recovery of interrupted recording\"\n\nPERFORMANCE READINGS\n");
                if (SessionData.copyRecoverableRows(source, out) == 0) return RecoveryResult.FAILED;
                out.flush();
                stream.getFD().sync();
            }
            if (!SessionData.isValidSession(staged)) return RecoveryResult.FAILED;
            // The original stays available in the recovery banner. Retrying
            // should restore a deleted copy but never duplicate an existing one.
            if (new BackupSessionIndex(dir).contains(staged)) return RecoveryResult.ALREADY_SAVED;
            SessionPublication.publish(staged, base);
            staged = null;
            return RecoveryResult.PARTIAL;
        } finally {
            if (staged != null) staged.delete();
        }
    }

    private static String extractRecoveryStamp(String filename) {
        java.util.regex.Matcher matcher = TIMESTAMP_PATTERN.matcher(filename);
        if (matcher.find()) {
            return matcher.group(1);
        }
        return new java.text.SimpleDateFormat(
                "yyyy-MM-dd_HH-mm-ss", java.util.Locale.US)
                .format(new java.util.Date());
    }
}
