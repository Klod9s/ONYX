package com.onyx.perfmonitor;

import java.io.File;
import java.io.FileWriter;
import java.io.ByteArrayOutputStream;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.Collections;
import java.util.Collection;
import java.util.List;

import android.content.Context;
import android.content.SharedPreferences;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class SessionFileManagerTest {

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();


    @Test public void renamedSingleExportPrefersOriginalDateEvenWithTimestampInLabel() throws Exception {
        File source = temporaryFolder.newFile("session_imported_2026-12-21_01-02-03.csv");
        String original = "session_2026-11-27_01-02-03.csv";
        String label = "Game_2026-12-01_10-00-00.csv";
        String csv = "ONYX SESSION\nDevice,Test\nPERFORMANCE READINGS\n"
                + "Time,Unused,FPS,Current,Voltage,Power,Battery,Temperature\n00:00:01,Game,60,100,4,0.4,80,35\n";
        java.nio.file.Files.write(source.toPath(), csv.getBytes("UTF-8"));
        Context context = mock(Context.class);
        SharedPreferences prefs = mock(SharedPreferences.class);
        when(context.getSharedPreferences("session_meta", Context.MODE_PRIVATE)).thenReturn(prefs);
        when(prefs.getString(source.getName() + ".original", null)).thenReturn(original);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        SessionFileManager.copySessionToOutputStream(context, source, label, bytes);
        File imported = temporaryFolder.newFile(label);
        java.nio.file.Files.write(imported.toPath(), bytes.toByteArray());
        long expected = SessionFileManager.getOriginalSessionTimestamp(original);
        assertEquals(expected, SessionFileManager.importTimestamp(imported, label));
        assertEquals(expected, SessionData.load(imported).sessionDate().getTime());
        assertEquals(SessionData.readMeta(context, source).dateLabel(), SessionData.load(imported).dateLabel());
        assertTrue(SessionFileManager.isValidImportedSession(imported));
    }

    @Test public void invalidEmbeddedDateFallsBackToLegacyFilename() throws Exception {
        File file = temporaryFolder.newFile("session_2026-11-27_01-02-03.csv");
        long expected = SessionFileManager.getOriginalSessionTimestamp(file.getName());
        for (String bad : new String[]{"2026-02-31_10-00-00", "bad 2026-02-20_10-00-00", ""}) {
            String csv = "SESSION INFO\nRecorded at," + bad + "\nPERFORMANCE READINGS\n";
            java.nio.file.Files.write(file.toPath(), csv.getBytes("UTF-8"));
            assertEquals(expected, SessionFileManager.importTimestamp(file, file.getName()));
            assertEquals(expected, SessionData.readMeta(null, file).sessionDate().getTime());
        }
    }

    @Test public void renamedZipKeepsRecordingDateAndReadingsAcrossRepeatedExports() throws Exception {
        File source = temporaryFolder.newFile("session_2026-11-27_01-02-03.csv");
        String readings = "PERFORMANCE READINGS\r\nTime,Unused,FPS,Current,Voltage,Power,Battery,Temperature"
                + "\r\n00:00:01,Game,60,100,4,0.4,80,35\r\n";
        byte[] original = ("SESSION INFO\r\nDevice,Test\r\n" + readings).getBytes("UTF-8");
        java.nio.file.Files.write(source.toPath(), original);
        byte[] exported = renamedZipEntry(source, "Game.csv");
        File imported = temporaryFolder.newFile("session_imported_2026-12-21_01-02-03.csv");
        java.nio.file.Files.write(imported.toPath(), exported);
        assertTrue(SessionFileManager.isValidImportedSession(imported));
        long expected = SessionFileManager.getOriginalSessionTimestamp(source.getName());
        assertEquals(expected, SessionData.readMeta(null, imported).sessionDate().getTime());
        assertEquals(expected, SessionData.load(imported).sessionDate().getTime());
        assertTrue(new String(exported, "UTF-8").endsWith(readings));
        org.junit.Assert.assertArrayEquals(original, java.nio.file.Files.readAllBytes(source.toPath()));
        org.junit.Assert.assertArrayEquals(exported, renamedZipEntry(imported, "Next.csv"));
    }

    private byte[] renamedZipEntry(File file, String name) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertEquals(1, SessionFileManager.writeSessionsZip(bytes, file.getParentFile(),
                Collections.singletonList(file.getName()), id -> name));
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertEquals(name, zip.getNextEntry().getName());
            return zip.readAllBytes();
        }
    }

    @Test
    public void listsOnlySafeSessionFilesAndExcludesPendingDeletes() throws Exception {
        File folder = temporaryFolder.getRoot();
        File visible = new File(folder, "session_2026-11-27_01-02-03.csv");
        File pending = new File(folder, "session_2026-11-27_01-02-04.csv");
        File imported = new File(folder, "session_imported_2026-11-27_01-02-05.csv");
        File unrelated = new File(folder, "notes.csv");
        assertTrue(visible.createNewFile());
        assertTrue(pending.createNewFile());
        assertTrue(imported.createNewFile());
        assertTrue(unrelated.createNewFile());

        List<String> names = SessionFileManager.listVisibleSessionNames(
                folder, Collections.singleton(pending.getName()));

        assertEquals(2, names.size());
        assertTrue(names.contains(visible.getName()));
        assertTrue(names.contains(imported.getName()));
        assertFalse(names.contains(pending.getName()));
        assertFalse(names.contains(unrelated.getName()));
    }

    @Test
    public void historyItemsExcludeHiddenFilesAndSortNewestFirst() throws Exception {
        File folder = temporaryFolder.getRoot();
        File older = writeSessionFile(folder,
                "session_2026-11-26_01-02-03.csv", "Older device");
        File newer = writeSessionFile(folder,
                "session_2026-11-27_01-02-03.csv", "Newer device");
        File hidden = writeSessionFile(folder,
                "session_2026-11-28_01-02-03.csv", "Hidden device");
        older.setLastModified(1000L);
        newer.setLastModified(3000L);
        hidden.setLastModified(5000L);

        List<SessionItem> items = SessionFileManager.loadHistoryItems(
                null, folder, Collections.singleton(hidden.getName()));

        assertEquals(2, items.size());
        assertEquals(newer.getName(), items.get(0).fileName);
        assertEquals("Newer device", items.get(0).deviceLabel);
        assertEquals(3000L, items.get(0).lastModified);
        assertEquals(older.getName(), items.get(1).fileName);
        assertEquals("Older device", items.get(1).deviceLabel);
    }

    @Test
    public void historyItemsPreferSessionFilenameDateOverFileModifiedTime()
            throws Exception {
        File folder = temporaryFolder.getRoot();
        String filename = "session_2026-11-27_01-02-03.csv";
        File session = writeSessionFile(folder, filename, "Test device");
        long modifiedTime = 1_000L;
        assertTrue(session.setLastModified(modifiedTime));

        List<SessionItem> items = SessionFileManager.loadHistoryItems(
                null, folder, Collections.<String>emptySet());

        assertEquals(1, items.size());
        assertEquals(modifiedTime, items.get(0).lastModified);
        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat(
                "yyyy-MM-dd_HH-mm-ss", java.util.Locale.US);
        long filenameTime = format.parse("2026-11-27_01-02-03").getTime();
        assertEquals(filenameTime, items.get(0).sessionTimeMs);
        org.junit.Assert.assertNotEquals(
                items.get(0).lastModified, items.get(0).sessionTimeMs);
    }

    private File writeSessionFile(File folder, String name, String device)
            throws Exception {
        File file = new File(folder, name);
        try (FileWriter writer = new FileWriter(file)) {
            writer.write("SESSION INFO\n");
            writer.write("Device," + device + "\n");
            writer.write("Android,16\n");
            writer.write("Mode,ROOT\n");
        }
        return file;
    }

    @Test
    public void zipExportIncludesRequestedSessionsAndSkipsMissingFiles() throws Exception {
        File folder = temporaryFolder.getRoot();
        String firstName = "session_2026-11-27_01-02-03.csv";
        String secondName = "session_imported_2026-11-27_01-02-04.csv";
        String missingName = "session_2026-11-27_01-02-05.csv";
        File first = new File(folder, firstName);
        File second = new File(folder, secondName);
        try (FileWriter writer = new FileWriter(first)) {
            writer.write("ONYX SESSION\nPERFORMANCE READINGS\nTime,FPS\n00:00:01,60\n");
        }
        try (FileWriter writer = new FileWriter(second)) {
            writer.write("ONYX SESSION\nPERFORMANCE READINGS\nTime,FPS\n00:00:02,90\n");
        }

        ByteArrayOutputStream archive = new ByteArrayOutputStream();
        int exported = SessionFileManager.writeSessionsZip(
                archive, folder,
                java.util.Arrays.asList(firstName, missingName, secondName));

        assertEquals(2, exported);
        try (ZipInputStream zip = new ZipInputStream(
                new java.io.ByteArrayInputStream(archive.toByteArray()))) {
            ZipEntry entry = zip.getNextEntry();
            assertEquals(firstName, entry.getName());
            assertEquals("ONYX SESSION\nPERFORMANCE READINGS\nTime,FPS\n00:00:01,60\n",
                    readZipEntry(zip));
            zip.closeEntry();

            entry = zip.getNextEntry();
            assertEquals(secondName, entry.getName());
            assertEquals("ONYX SESSION\nPERFORMANCE READINGS\nTime,FPS\n00:00:02,90\n",
                    readZipEntry(zip));
            zip.closeEntry();
            assertEquals(null, zip.getNextEntry());
        }
    }

    @Test
    public void zipExportPropagatesDestinationWriteFailure() throws Exception {
        File folder = temporaryFolder.getRoot();
        String filename = "session_2026-11-27_01-02-03.csv";
        try (FileWriter writer = new FileWriter(new File(folder, filename))) {
            writer.write("ONYX SESSION\\nPERFORMANCE READINGS\\nTime,FPS\\n00:00:01,60\\n");
        }

        java.io.OutputStream failingOutput = new java.io.OutputStream() {
            @Override
            public void write(int value) throws java.io.IOException {
                throw new java.io.IOException("Simulated ZIP destination failure");
            }
        };

        try {
            SessionFileManager.writeSessionsZip(
                    failingOutput, folder, Collections.singleton(filename));
            org.junit.Assert.fail("ZIP destination write failures must be propagated.");
        } catch (java.io.IOException expected) {
            assertEquals("Simulated ZIP destination failure", expected.getMessage());
        }
    }

    private String readZipEntry(ZipInputStream zip) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[256];
        int length;
        while ((length = zip.read(buffer)) != -1) {
            output.write(buffer, 0, length);
        }
        return output.toString("UTF-8");
    }

    @Test
    public void zipExportRejectsUnsafeSessionFilename() throws Exception {
        ByteArrayOutputStream archive = new ByteArrayOutputStream();

        try {
            SessionFileManager.writeSessionsZip(
                    archive, temporaryFolder.getRoot(),
                    Collections.singleton("../outside.csv"));
            org.junit.Assert.fail("ZIP export must reject unsafe filenames.");
        } catch (java.io.IOException expected) {
            assertTrue(expected.getMessage().contains("Invalid session filename"));
        }
    }

    @Test
    public void zipExportWithNoSessionsProducesValidEmptyArchive() throws Exception {
        ByteArrayOutputStream archive = new ByteArrayOutputStream();

        int exported = SessionFileManager.writeSessionsZip(
                archive, temporaryFolder.getRoot(),
                Collections.<String>emptyList());

        assertEquals(0, exported);
        try (ZipInputStream zip = new ZipInputStream(
                new ByteArrayInputStream(archive.toByteArray()))) {
            assertEquals(null, zip.getNextEntry());
        }
    }

    @Test
    public void individualCsvExportPreservesExactFileContents() throws Exception {
        File folder = temporaryFolder.getRoot();
        String filename = "session_2026-11-27_01-02-03.csv";
        String csv = "ONYX SESSION\\nDevice,Test phone\\nPERFORMANCE READINGS\\n"
                + "Time,FPS,Power\\n00:00:01,60,4.2\\n";
        try (FileWriter writer = new FileWriter(new File(folder, filename))) {
            writer.write(csv);
        }

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        SessionFileManager.copySessionToOutputStream(folder, filename, output);

        assertEquals(csv, output.toString("UTF-8"));
    }

    @Test
    public void individualCsvExportPropagatesDestinationWriteFailure() throws Exception {
        File folder = temporaryFolder.getRoot();
        String filename = "session_2026-11-27_01-02-03.csv";
        try (FileWriter writer = new FileWriter(new File(folder, filename))) {
            writer.write("ONYX SESSION\\nPERFORMANCE READINGS\\nTime,FPS\\n00:00:01,60\\n");
        }

        java.io.OutputStream failingOutput = new java.io.OutputStream() {
            @Override
            public void write(int value) throws java.io.IOException {
                throw new java.io.IOException("Simulated destination failure");
            }
        };

        try {
            SessionFileManager.copySessionToOutputStream(
                    folder, filename, failingOutput);
            org.junit.Assert.fail("Destination write failures must be propagated.");
        } catch (java.io.IOException expected) {
            assertEquals("Simulated destination failure", expected.getMessage());
        }
    }

    @Test
    public void individualCsvExportRejectsNullDestination() throws Exception {
        File folder = temporaryFolder.getRoot();
        String filename = "session_2026-11-27_01-02-03.csv";
        try (FileWriter writer = new FileWriter(new File(folder, filename))) {
            writer.write("ONYX SESSION\\nPERFORMANCE READINGS\\nTime,FPS\\n00:00:01,60\\n");
        }

        try {
            SessionFileManager.copySessionToOutputStream(folder, filename, null);
            org.junit.Assert.fail("CSV export must reject a null destination.");
        } catch (java.io.IOException expected) {
            assertEquals("Could not open destination.", expected.getMessage());
        }
    }

    @Test
    public void zipExportRejectsNullDestination() throws Exception {
        try {
            SessionFileManager.writeSessionsZip(
                    (java.io.OutputStream) null,
                    temporaryFolder.getRoot(), Collections.<String>emptyList());
            org.junit.Assert.fail("ZIP export must reject a null destination.");
        } catch (java.io.IOException expected) {
            assertEquals("Could not open destination.", expected.getMessage());
        }
    }

    @Test
    public void individualCsvExportRejectsUnsafeAndMissingFiles() throws Exception {
        File folder = temporaryFolder.getRoot();
        try {
            SessionFileManager.copySessionToOutputStream(
                    folder, "../outside.csv", new ByteArrayOutputStream());
            org.junit.Assert.fail("Unsafe filename should be rejected.");
        } catch (java.io.IOException expected) {
            // Expected: export must stay inside the ONYX session directory.
        }

        try {
            SessionFileManager.copySessionToOutputStream(
                    folder, "session_2026-11-27_01-02-03.csv",
                    new ByteArrayOutputStream());
            org.junit.Assert.fail("Missing session should be rejected.");
        } catch (java.io.IOException expected) {
            // Expected: missing sessions must not produce an empty export.
        }
    }

    @Test
    public void importStreamCopiesContentsWithoutModification() throws Exception {
        File destination = new File(temporaryFolder.getRoot(), "import.csv");
        byte[] csv = "ONYX SESSION\\nDevice,Test phone\\n".getBytes("UTF-8");

        SessionFileManager.copyImportStream(
                new ByteArrayInputStream(csv), destination);

        assertTrue(destination.isFile());
        assertEquals(new String(csv, "UTF-8"),
                new String(java.nio.file.Files.readAllBytes(destination.toPath()),
                        "UTF-8"));
    }

    @Test
    public void importStreamDeletesPartialFileWhenSizeLimitIsExceeded()
            throws Exception {
        File destination = new File(temporaryFolder.getRoot(), "oversized.csv");
        InputStream oversized = new InputStream() {
            private long remaining = SessionFileManager.MAX_IMPORT_BYTES + 1;

            @Override
            public int read() {
                if (remaining == 0) {
                    return -1;
                }
                remaining--;
                return 'x';
            }

            @Override
            public int read(byte[] buffer, int offset, int length) {
                if (remaining == 0) {
                    return -1;
                }
                int count = (int) Math.min(remaining, length);
                java.util.Arrays.fill(buffer, offset, offset + count, (byte) 'x');
                remaining -= count;
                return count;
            }
        };

        try {
            SessionFileManager.copyImportStream(oversized, destination);
            org.junit.Assert.fail("Oversized imports must be rejected.");
        } catch (java.io.IOException expected) {
            assertFalse(destination.exists());
        }
    }

    @Test
    public void importStreamDeletesPartialFileWhenSourceReadFails() throws Exception {
        File destination = new File(temporaryFolder.getRoot(), "failed-read.csv");
        InputStream failing = new InputStream() {
            private boolean firstRead = true;

            @Override
            public int read() throws java.io.IOException {
                if (firstRead) {
                    firstRead = false;
                    return 'x';
                }
                throw new java.io.IOException("Simulated source failure");
            }

            @Override
            public int read(byte[] buffer, int offset, int length)
                    throws java.io.IOException {
                if (firstRead) {
                    firstRead = false;
                    buffer[offset] = 'x';
                    return 1;
                }
                throw new java.io.IOException("Simulated source failure");
            }
        };

        try {
            SessionFileManager.copyImportStream(failing, destination);
            org.junit.Assert.fail("A source read failure must be propagated.");
        } catch (java.io.IOException expected) {
            assertFalse(destination.exists());
        }
    }

    @Test
    public void invalidImportedSessionIsRejectedAndDeleted() throws Exception {
        File invalid = new File(temporaryFolder.getRoot(), "invalid-import.csv");
        try (FileWriter writer = new FileWriter(invalid)) {
            writer.write("not an ONYX session");
        }

        assertFalse(SessionFileManager.isValidImportedSession(invalid));
        assertFalse(invalid.exists());
    }

    @Test
    public void validImportedSessionIsRetained() throws Exception {
        File valid = new File(temporaryFolder.getRoot(), "valid-import.csv");
        try (FileWriter writer = new FileWriter(valid)) {
            writer.write("ONYX SESSION" + (char) 10);
            writer.write("Device,Test device" + (char) 10);
            writer.write("PERFORMANCE READINGS" + (char) 10);
            writer.write("Time,Unused,FPS,Current,Voltage,Power,Battery,Temperature"
                    + (char) 10);
            writer.write("00:00:01,,60,,,,," + (char) 10);
        }

        assertTrue(SessionFileManager.isValidImportedSession(valid));
        assertTrue(valid.isFile());
    }

    @Test
    public void originalImportTimestampIsExtractedStrictlyFromFilename() throws Exception {
        java.text.SimpleDateFormat format = new java.text.SimpleDateFormat(
                "yyyy-MM-dd_HH-mm-ss", java.util.Locale.US);
        long expected = format.parse("2026-11-27_01-02-03").getTime();

        assertEquals(expected, SessionFileManager.getOriginalSessionTimestamp(
                "backup_session_2026-11-27_01-02-03.csv"));
        assertEquals(-1L,
                SessionFileManager.getOriginalSessionTimestamp("backup.csv"));
        assertEquals(-1L,
                SessionFileManager.getOriginalSessionTimestamp(null));
        assertEquals(-1L,
                SessionFileManager.getOriginalSessionTimestamp(
                        "backup_2026-99-99_25-61-61.csv"));
    }

    @Test
    public void acceptsImportSizesAtAndBelowLimit() {
        assertTrue(SessionFileManager.isImportSizeAllowed(0));
        assertTrue(SessionFileManager.isImportSizeAllowed(1));
        assertTrue(SessionFileManager.isImportSizeAllowed(
                SessionFileManager.MAX_IMPORT_BYTES));
        assertTrue(SessionFileManager.isImportSizeAllowed(
                SessionFileManager.MAX_IMPORT_BYTES - 1));
    }

    @Test
    public void rejectsOversizedImportAndAllowsUnknownProviderSize() {
        assertFalse(SessionFileManager.isImportSizeAllowed(
                SessionFileManager.MAX_IMPORT_BYTES + 1));
        assertTrue(SessionFileManager.isImportSizeAllowed(-1));
    }

    @Test
    public void deletesOnlySafePendingSessionFiles() throws Exception {
        File folder = temporaryFolder.getRoot();
        String pendingName = "session_2026-11-27_01-02-03.csv";
        File pending = new File(folder, pendingName);
        File unrelated = new File(folder, "notes.csv");
        File outside = new File(temporaryFolder.getRoot().getParentFile(),
                "outside-session-delete-test.csv");
        assertTrue(pending.createNewFile());
        assertTrue(unrelated.createNewFile());
        assertTrue(outside.createNewFile());
        try {
            SessionFileManager.deletePendingSessionFiles(folder,
                    java.util.Arrays.asList(
                            pendingName, "../outside-session-delete-test.csv",
                            "notes.csv"));

            assertFalse(pending.exists());
            assertTrue(unrelated.exists());
            assertTrue(outside.exists());
        } finally {
            outside.delete();
        }
    }

    @Test
    public void pendingDeleteReportsOnlyFilesSuccessfullyRemoved() throws Exception {
        File folder = temporaryFolder.getRoot();
        String removableName = "session_2026-11-27_01-02-03.csv";
        String blockedName = "session_2026-11-27_01-02-04.csv";
        File removable = new File(folder, removableName);
        File blockedDirectory = new File(folder, blockedName);
        assertTrue(removable.createNewFile());
        assertTrue(blockedDirectory.mkdir());
        assertTrue(new File(blockedDirectory, "keep.txt").createNewFile());

        Collection<String> deleted = SessionFileManager.deletePendingSessionFiles(
                folder, java.util.Arrays.asList(
                        removableName, blockedName,
                        "session_2026-11-27_01-02-05.csv",
                        "../outside.csv"));

        assertEquals(new java.util.HashSet<>(java.util.Arrays.asList(
                        removableName, "session_2026-11-27_01-02-05.csv")),
                new java.util.HashSet<>(deleted));
        assertFalse(removable.exists());
        assertTrue(blockedDirectory.isDirectory());
        assertTrue(new File(blockedDirectory, "keep.txt").isFile());
    }

    @Test
    public void historyFileDeletionRemovesOnlyHistoryIndex() throws Exception {
        File folder = temporaryFolder.getRoot();
        File history = new File(folder, "session_history.txt");
        File session = new File(folder, "session_2026-11-27_01-02-03.csv");
        assertTrue(history.createNewFile());
        assertTrue(session.createNewFile());

        SessionFileManager.deleteHistoryFile(folder);

        assertFalse(history.exists());
        assertTrue(session.exists());
    }

    @Test
    public void deletionHelpersIgnoreNullInputs() {
        SessionFileManager.deletePendingSessionFiles(null,
                Collections.<String>emptyList());
        SessionFileManager.deletePendingSessionFiles(
                temporaryFolder.getRoot(), null);
        SessionFileManager.deleteHistoryFile(null);
    }

    @Test
    public void acceptsOnyxSessionFilenames() {
        assertTrue(SessionFileManager.isSafeSessionFilename(
                "session_2026-11-27_01-02-03.csv"));
        assertTrue(SessionFileManager.isSafeSessionFilename(
                "session_2026-11-27_01-02-03-1.csv"));
        assertTrue(SessionFileManager.isSafeSessionFilename(
                "session_imported_2026-11-27_01-02-03.csv"));
        assertTrue(SessionFileManager.isSafeSessionFilename(
                "session_imported_2026-11-27_01-02-03-12.csv"));
    }

    @Test
    public void rejectsTraversalAndUnexpectedNames() {
        assertFalse(SessionFileManager.isSafeSessionFilename("../session_2026-11-27_01-02-03.csv"));
        assertFalse(SessionFileManager.isSafeSessionFilename("session_../../outside.csv"));
        assertFalse(SessionFileManager.isSafeSessionFilename("session_2026-11-27_01-02-03.csv/../outside"));
        assertFalse(SessionFileManager.isSafeSessionFilename("/session_2026-11-27_01-02-03.csv"));
        assertFalse(SessionFileManager.isSafeSessionFilename("session_2026-11-27_01-02-03.txt"));
        assertFalse(SessionFileManager.isSafeSessionFilename("anything.csv"));
        assertFalse(SessionFileManager.isSafeSessionFilename(""));
        assertFalse(SessionFileManager.isSafeSessionFilename(null));
    }

    @Test
    public void acceptsOnlySafeRecoveryFilenames() {
        assertTrue(SessionFileManager.isSafeRecoveryFilename(
                "overlay_recovery_2026-11-27_01-02-03.tmp"));
        assertTrue(SessionFileManager.isSafeRecoveryFilename(
                "overlay_recovery_2026-11-27_01-02-03-2.tmp"));

        assertFalse(SessionFileManager.isSafeRecoveryFilename(
                "../overlay_recovery_2026-11-27_01-02-03.tmp"));
        assertFalse(SessionFileManager.isSafeRecoveryFilename(
                "overlay_session_rows.tmp"));
        assertFalse(SessionFileManager.isSafeRecoveryFilename(
                "session_2026-11-27_01-02-03.csv"));
        assertFalse(SessionFileManager.isSafeRecoveryFilename(null));
    }

    @Test
    public void listsRecoveryFilesNewestFirstAndIgnoresOtherFiles() throws Exception {
        File folder = temporaryFolder.getRoot();
        File older = new File(folder, "overlay_recovery_2026-11-26_01-02-03.tmp");
        File newer = new File(folder, "overlay_recovery_2026-11-27_01-02-03.tmp");
        File active = new File(folder, "overlay_session_rows.tmp");
        File saved = new File(folder, "session_2026-11-27_01-02-03.csv");
        assertTrue(older.createNewFile());
        assertTrue(newer.createNewFile());
        assertTrue(active.createNewFile());
        assertTrue(saved.createNewFile());
        assertTrue(older.setLastModified(1000L));
        assertTrue(newer.setLastModified(3000L));

        List<String> names = SessionFileManager.listRecoveryFileNames(folder);

        assertEquals(2, names.size());
        assertEquals(newer.getName(), names.get(0));
        assertEquals(older.getName(), names.get(1));
    }

    @Test
    public void recoverSessionFileFinalizesIntoValidCsvAndRemovesTmp() throws Exception {
        File folder = temporaryFolder.getRoot();
        String recoveryName = "overlay_recovery_2026-11-27_01-02-03.tmp";
        File recovery = new File(folder, recoveryName);
        try (FileWriter writer = new FileWriter(recovery)) {
            writer.write(SessionCsvFormatter.headerLine());
            writer.write("00:01,1000,\"Test App\",60.0,1000,4.000,4.00,80,35.0\n");
            writer.write("00:02,2000,\"Test App\",59.5,1050,3.990,4.19,80,35.2\n");
        }

        boolean ok = SessionFileManager.recoverSessionFile(
                folder, recoveryName, "Test Phone", "16");

        assertTrue(ok);
        assertFalse(recovery.exists());
        File finalized = new File(folder, "session_2026-11-27_01-02-03.csv");
        assertTrue(finalized.isFile());
        SessionData loaded = SessionData.load(finalized);
        assertTrue(loaded != null);
        assertEquals("Test Phone", loaded.deviceLabel());
    }

    @Test
    public void deleteRecoveryFileRemovesOnlySafeRecoveryFile() throws Exception {
        File folder = temporaryFolder.getRoot();
        String recoveryName = "overlay_recovery_2026-11-27_01-02-03.tmp";
        File recovery = new File(folder, recoveryName);
        File saved = new File(folder, "session_2026-11-27_01-02-03.csv");
        assertTrue(recovery.createNewFile());
        assertTrue(saved.createNewFile());

        assertTrue(SessionFileManager.deleteRecoveryFile(folder, recoveryName));
        assertFalse(recovery.exists());
        assertFalse(SessionFileManager.deleteRecoveryFile(folder, saved.getName()));
        assertTrue(saved.exists());
    }

    @Test
    public void preserveOrphanedOverlayRowsMovesFileOnlyWhenNotRecording() throws Exception {
        File folder = temporaryFolder.getRoot();
        File rows = new File(folder, "overlay_session_rows.tmp");
        try (FileWriter writer = new FileWriter(rows)) {
            writer.write(SessionCsvFormatter.headerLine());
            writer.write("00:01,1000,\"Test App\",60.0,1000,4.000,4.00,80,35.0\n");
        }

        // Must never touch the file while a recording is active.
        assertFalse(SessionFileManager.preserveOrphanedOverlayRows(folder, true));
        assertTrue(rows.isFile());
        assertTrue(SessionFileManager.listRecoveryFileNames(folder).isEmpty());

        // When no recording is active, move it into overlay_recovery_*.tmp.
        assertTrue(SessionFileManager.preserveOrphanedOverlayRows(folder, false));
        assertFalse(rows.exists());
        assertEquals(1, SessionFileManager.listRecoveryFileNames(folder).size());
    }

    @Test
    public void recoverSessionFileRejectsMalformedTmpAndPreservesOriginal() throws Exception {
        File folder = temporaryFolder.getRoot();
        String recoveryName = "overlay_recovery_2026-11-27_01-02-03.tmp";
        File recovery = new File(folder, recoveryName);
        try (FileWriter writer = new FileWriter(recovery)) {
            writer.write("not a valid csv header or data\n");
        }

        boolean ok = SessionFileManager.recoverSessionFile(
                folder, recoveryName, "Test Phone", "16");

        assertFalse(ok);
        assertTrue(recovery.isFile());
        assertFalse(new File(folder, "session_2026-11-27_01-02-03.csv").exists());
    }

}
