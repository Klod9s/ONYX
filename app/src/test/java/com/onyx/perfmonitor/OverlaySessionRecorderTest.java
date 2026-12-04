package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

public class OverlaySessionRecorderTest {

    @Rule
    public final TemporaryFolder temp = new TemporaryFolder();

    private File writeTempRows(File dir) throws Exception {
        File rows = new File(dir, "overlay_session_rows.tmp");
        try (FileOutputStream out = new FileOutputStream(rows)) {
            out.write((SessionCsvFormatter.headerLine()
                    + "00:01,1000,\"com.example.game\",60.0,0,4.000,0.00,80,36.5\n")
                    .getBytes(StandardCharsets.UTF_8));
        }
        return rows;
    }

    @Test
    public void sameSecondCollisionUsesHyphenSuffixAcceptedBySessionFileManager() throws Exception {
        File filesDir = temp.newFolder("files");
        String baseName = "session_2026-12-01_00-00-00";
        String meta = "SESSION INFO\nDevice,\"Test\"\n\nPERFORMANCE READINGS\n";

        File firstRows = writeTempRows(filesDir);
        assertTrue(OverlaySessionRecorder.finalizeRowsFile(firstRows, filesDir, baseName, meta));
        assertFalse(firstRows.exists());

        File secondRows = writeTempRows(filesDir);
        assertTrue(OverlaySessionRecorder.finalizeRowsFile(secondRows, filesDir, baseName, meta));
        assertFalse(secondRows.exists());

        File[] files = filesDir.listFiles((dir, name) -> name.endsWith(".csv"));
        assertNotNull(files);
        assertEquals(2, files.length);
        for (File f : files) {
            assertTrue("Expected safe hyphenated filename, got: " + f.getName(),
                    SessionFileManager.isSafeSessionFilename(f.getName()));
            assertFalse("Unexpected underscore collision suffix: " + f.getName(),
                    f.getName().matches(".*_[0-9]+\\.csv"));
        }
    }

    @Test
    public void recoveryStopsAtLastCompleteCsvRecord() throws Exception {
        File filesDir = temp.newFolder("truncated");
        File rows = writeTempRows(filesDir);
        long complete = rows.length();
        try (FileOutputStream out = new FileOutputStream(rows, true)) {
            out.write("00:02,2000,\"Incomplete\nname".getBytes(StandardCharsets.UTF_8));
        }
        assertEquals(complete, OverlaySessionRecorder.completeRowsLength(rows));
        String meta = "SESSION INFO\nDevice,\"Test\"\n\nPERFORMANCE READINGS\n";
        assertTrue(OverlaySessionRecorder.finalizeRowsFile(rows, filesDir,
                "session_2026-12-01_00-00-00", meta, true));
        File saved = new File(filesDir, "session_2026-12-01_00-00-00.csv");
        assertEquals(complete + meta.getBytes(StandardCharsets.UTF_8).length, saved.length());
        assertFalse(rows.exists());
    }

    @Test
    public void recoveryRejectsHeaderWithoutCompleteDataRow() throws Exception {
        File filesDir = temp.newFolder("header_only");
        File rows = new File(filesDir, "overlay_session_rows.tmp");
        try (FileOutputStream out = new FileOutputStream(rows)) {
            out.write((SessionCsvFormatter.headerLine() + "00:01,1000,\"Truncated")
                    .getBytes(StandardCharsets.UTF_8));
        }
        assertEquals(-1L, OverlaySessionRecorder.completeRowsLength(rows));
        assertFalse(OverlaySessionRecorder.finalizeRowsFile(rows, filesDir,
                "session_2026-12-01_00-00-00", "SESSION INFO\n", true));
        assertTrue(rows.exists());
    }

    @Test
    public void failedSavePreservesTemporaryRowsFileForRecovery() throws Exception {
        File filesDir = temp.newFolder("files");
        File rows = writeTempRows(filesDir);
        File missingDir = new File(filesDir, "does_not_exist_dir");

        assertFalse(OverlaySessionRecorder.finalizeRowsFile(
                rows, missingDir, "session_2026-12-01_00-00-00", "SESSION INFO\n"));
        assertTrue("Temporary rows file must not be deleted when save fails",
                rows.exists() && rows.length() > 0);
    }

    @Test
    public void preserveUnfinishedRowsRenamesFileWhenBackupSucceeds() throws Exception {
        File filesDir = temp.newFolder("preserve_ok");
        File rows = writeTempRows(filesDir);

        assertTrue(OverlaySessionRecorder.preserveUnfinishedRows(rows, filesDir));
        assertFalse("Original temp file should be moved to backup", rows.exists());

        File[] backups = filesDir.listFiles(
                (dir, name) -> name.startsWith("overlay_recovery_") && name.endsWith(".tmp"));
        assertNotNull(backups);
        assertEquals(1, backups.length);
        assertTrue(backups[0].length() > 0);
    }

    @Test
    public void preserveUnfinishedRowsReturnsFalseAndKeepsOriginalWhenRenameFails() throws Exception {
        File filesDir = temp.newFolder("preserve_fail");
        File rows = writeTempRows(filesDir);
        long originalLength = rows.length();
        File missingBackupDir = new File(filesDir, "nonexistent_dir");

        assertFalse(OverlaySessionRecorder.preserveUnfinishedRows(rows, missingBackupDir));
        assertTrue("Original unfinished recording must remain intact", rows.exists());
        assertEquals(originalLength, rows.length());
    }

}