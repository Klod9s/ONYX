package com.onyx.perfmonitor;

import android.content.SharedPreferences;
import java.io.*;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.zip.ZipInputStream;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class SessionOrganizationTest {
    private static final String A = "session_2026-12-21_15-01-00.csv";
    private static final String B = "session_2026-12-21_15-02-00.csv";
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void groupsKeepHistoryOrderAndFollowSessionsAcrossEdits() {
        SharedPreferences prefs = mock(SharedPreferences.class);
        SessionItem first = new SessionItem(A, 0, 0, "", false, "");
        SessionItem second = new SessionItem(B, 0, 0, "", false, "");
        when(prefs.getString(A + ".group", "")).thenReturn("Emulator");
        when(prefs.getString(B + ".group", "")).thenReturn("emulator", "", "Other");
        java.util.List<SessionItem> rows = Arrays.asList(second, first);
        java.util.Map<String, java.util.List<SessionItem>> groups = SessionGroups.index(rows, prefs);
        assertEquals(1, groups.size());
        assertEquals(rows, groups.get("EMULATOR"));
        groups = SessionGroups.index(rows, prefs);
        assertEquals(Collections.singletonList(second), groups.get(""));
        assertEquals(Collections.singletonList(first), groups.get("Emulator"));
        groups = SessionGroups.index(Collections.singletonList(second), prefs);
        assertFalse(groups.containsKey("Emulator"));
        assertEquals(Collections.singletonList(second), groups.get("Other"));
    }

    @Test public void localNamesAndUnsafeExportCharacters() {
        assertEquals(A, SessionExportNames.csv(A, "Game", true));
        assertEquals(A, SessionExportNames.csv(A, "", false));
        assertEquals(A, SessionExportNames.csv(A, "...", false));
        assertEquals("Game.csv", SessionExportNames.csv(A, "Game.CSV", false));
        assertEquals("_CON.csv", SessionExportNames.csv(A, "CON", false));
        assertEquals("_Game_Level_2.csv", SessionExportNames.csv(A, "../Game\\Level:2", false));
    }

    @Test public void zipKeepsBothRecordingsWhenLabelsCollide() throws Exception {
        Files.write(folder.newFile(A).toPath(), new byte[]{1});
        Files.write(folder.newFile(B).toPath(), new byte[]{2});
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        assertEquals(2, SessionFileManager.writeSessionsZip(bytes, folder.getRoot(), Arrays.asList(A, B),
                id -> SessionExportNames.csv(id, id.equals(A) ? "Run" : "run", false)));
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertEquals("Run.csv", zip.getNextEntry().getName());
            assertEquals(1, zip.read());
            assertEquals("run (2).csv", zip.getNextEntry().getName());
            assertEquals(2, zip.read());
            assertNull(zip.getNextEntry());
        }
        assertTrue(new File(folder.getRoot(), A).exists());
        assertTrue(new File(folder.getRoot(), B).exists());
    }

    @Test public void onlyFinalDeletionClearsGroupAndExportPreference() throws Exception {
        folder.newFile(A);
        SharedPreferences prefs = mock(SharedPreferences.class);
        SharedPreferences.Editor edit = mock(SharedPreferences.Editor.class, RETURNS_SELF);
        when(prefs.edit()).thenReturn(edit);
        SessionFileManager.finalizePendingDeletes(folder.getRoot(), prefs, Collections.emptyList(), false);
        verifyNoInteractions(edit);
        SessionFileManager.finalizePendingDeletes(folder.getRoot(), prefs, Collections.singleton(A), false);
        verify(edit).remove(A + ".group");
        verify(edit).remove(A + ".local");
        verify(edit).remove(A + ".label");
        verify(edit).apply();
    }
}
