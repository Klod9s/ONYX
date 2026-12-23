package com.onyx.perfmonitor;

import java.io.File;
import java.io.FileWriter;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class SessionHistoryRefreshTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    private File save(int number, String device) throws Exception {
        File file = folder.newFile("session_2026-12-21_15-01-00-" + number + ".csv");
        try (FileWriter writer = new FileWriter(file)) {
            writer.write("ONYX SESSION\nDevice," + device + "\nPERFORMANCE READINGS\n");
        }
        assertTrue(file.setLastModified(1760000000000L));
        return file;
    }

    @Test public void unchangedHeaderIsReusedButChangedSizeIsReadAgain() throws Exception {
        File file = save(1, "Device A");
        SessionItem first = SessionFileManager.loadHistoryItems(null, folder.getRoot(),
                Collections.emptyList()).get(0);
        Map<String, SessionItem> previous = Collections.singletonMap(first.fileName, first);
        assertSame(first, SessionFileManager.loadHistoryItems(null, folder.getRoot(),
                Collections.emptyList(), previous, () -> false).get(0));
        assertFalse(first.canReuse(file.lastModified(), file.length(), "new-import.csv"));
        assertFalse(first.canReuse(file.lastModified() + 1, file.length(), null));
        try (FileWriter writer = new FileWriter(file)) {
            writer.write("ONYX SESSION\nDevice,Replacement device\nPERFORMANCE READINGS\n");
        }
        assertTrue(file.setLastModified(first.lastModified));
        SessionItem replacement = SessionFileManager.loadHistoryItems(null, folder.getRoot(),
                Collections.emptyList(), previous, () -> false).get(0);
        assertEquals("Replacement device", replacement.deviceLabel);
        assertFalse(first.sameStatsSource(replacement));
    }

    @Test public void staleScanCannotPublishPartialListOrBringBackPendingDeletion() throws Exception {
        File hidden = save(1, "Hidden");
        save(3, "C");
        save(2, "B");
        AtomicInteger checks = new AtomicInteger();
        assertTrue(SessionFileManager.loadHistoryItems(null, folder.getRoot(), Collections.emptyList(),
                Collections.emptyMap(), () -> checks.incrementAndGet() >= 3).isEmpty());
        List<SessionItem> shown = SessionFileManager.loadHistoryItems(null, folder.getRoot(),
                Collections.singleton(hidden.getName()));
        assertEquals(2, shown.size());
        assertTrue(shown.get(0).fileName.endsWith("-2.csv"));
        assertTrue(shown.get(1).fileName.endsWith("-3.csv"));
    }
}
