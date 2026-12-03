package com.onyx.perfmonitor;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import static org.junit.Assert.*;

public class BackupSessionIndexTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private File write(File dir, String name, String content) throws Exception {
        File file = new File(dir, name);
        Files.write(file.toPath(), content.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    @Test public void findsRenamedDuplicateButNotSameSizeDifferentContent() throws Exception {
        File target = temp.newFolder("target");
        File staged = temp.newFolder("staged");
        String original = "session_2026-12-03_12-00-00.csv";
        write(target, original, "other");
        write(target, "session_imported_2026-12-03_12-00-01.csv", "match");
        BackupSessionIndex index = new BackupSessionIndex(target);
        File source = write(staged, original, "match");
        assertTrue(index.contains(source));
        write(staged, original, "newer");
        assertFalse(index.contains(source));
        write(staged, original, "longer content");
        assertFalse(index.contains(source));
    }

    @Test public void indexesSuccessfulImportsWithinSameRestoreAndIgnoresUnrelatedFiles() throws Exception {
        File target = temp.newFolder("target");
        File staged = temp.newFolder("staged");
        write(target, "unrelated.csv", "same");
        File source = write(staged, "session_2026-12-03_12-00-00.csv", "same");
        BackupSessionIndex index = new BackupSessionIndex(target);
        assertFalse(index.contains(source));
        File imported = write(target, "session_imported_2026-12-03_12-00-01.csv", "same");
        index.add(imported);
        assertTrue(index.contains(source));
        assertTrue(new BackupSessionIndex(target).contains(source));
    }
}
