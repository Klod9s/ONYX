package com.onyx.perfmonitor;

import java.io.File;
import java.io.FileWriter;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class SessionFileManagerTest {

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();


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

    private File writeSessionFile(File folder, String name, String device)
            throws Exception {
        File file = new File(folder, name);
        try (FileWriter writer = new FileWriter(file)) {
            writer.write("SESSION INFO\\n");
            writer.write("Device," + device + "\\n");
            writer.write("Android,16\\n");
            writer.write("Mode,ROOT\\n");
        }
        return file;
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
}
