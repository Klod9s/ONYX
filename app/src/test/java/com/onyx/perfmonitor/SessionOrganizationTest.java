package com.onyx.perfmonitor;

import android.content.SharedPreferences;
import java.io.*;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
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

    @Test public void allGroupsCollapseWithoutChangingHistoryOrFilteredRows() {
        SessionItem a = new SessionItem(A, 0, 0, "", false, "");
        SessionItem b = new SessionItem(B, 0, 0, "", false, "");
        List<SessionItem> history = Arrays.asList(b, a);
        Map<String, List<SessionItem>> groups = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        groups.put("", Collections.singletonList(b));
        groups.put("Emulator", Collections.singletonList(a));
        List<SessionRow> rows = SessionRow.build(history, groups, true, Collections.singleton(""));
        assertEquals(3, rows.size());
        assertEquals("Emulator", rows.get(0).group);
        assertFalse(rows.get(0).expanded);
        assertEquals(1, rows.get(0).count);
        assertEquals("", rows.get(1).group);
        assertTrue(rows.get(1).expanded);
        assertSame(b, rows.get(2).item);
        assertFalse(rows.get(0).nested());
        assertFalse(rows.get(1).nested());
        assertTrue(rows.get(2).nested());
        List<SessionRow> open = SessionRow.build(history, groups, true, groups.keySet());
        assertEquals(4, open.size());
        assertTrue(rows.get(0).sameRow(open.get(0)));
        assertFalse(rows.get(0).sameRow(open.get(1)));
        assertSame(a, open.get(1).item);
        assertTrue(open.get(1).nested());
        assertTrue(rows.get(2).sameRow(open.get(3)));
        List<SessionRow> filtered = SessionRow.build(groups.get("Emulator"), groups, false,
                Collections.emptySet());
        assertEquals(1, filtered.size());
        assertSame(a, filtered.get(0).item);
        assertFalse(filtered.get(0).nested());
        assertTrue(open.get(1).sameRow(filtered.get(0)));
        assertEquals(Arrays.asList(b, a), history);
    }

    @Test public void movePickerMarksOnlyTheSharedDestination() {
        SharedPreferences meta = mock(SharedPreferences.class);
        List<String> pair = Arrays.asList(A, B);
        when(meta.getString(A + ".group", "")).thenReturn("");
        when(meta.getString(B + ".group", "")).thenReturn("");
        assertEquals("", SessionGroups.commonGroup(pair, meta));
        when(meta.getString(A + ".group", "")).thenReturn("Emulator");
        assertEquals("Emulator", SessionGroups.commonGroup(Collections.singletonList(A), meta));
        assertNull(SessionGroups.commonGroup(pair, meta));
        when(meta.getString(B + ".group", "")).thenReturn("emulator");
        assertEquals("Emulator", SessionGroups.commonGroup(pair, meta));
        when(meta.getString(B + ".group", "")).thenReturn("Other");
        assertNull(SessionGroups.commonGroup(pair, meta));
    }

    @Test public void pickerOrdersNamesThenUngroupedEvenWhenEmpty() {
        Map<String, List<SessionItem>> groups = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        groups.put("Beta", Collections.emptyList());
        groups.put("alpha", Collections.emptyList());
        assertEquals(Arrays.asList("alpha", "Beta", ""), SessionRow.destinations(groups));
        groups.put("", Collections.emptyList());
        assertEquals(Arrays.asList("alpha", "Beta", ""), SessionRow.destinations(groups));
        groups.clear();
        SessionItem a = new SessionItem(A, 0, 0, "", false, "");
        groups.put("", Collections.singletonList(a));
        List<SessionRow> rows = SessionRow.build(groups.get(""), groups, true, Collections.emptySet());
        assertEquals(1, rows.size());
        assertSame(a, rows.get(0).item);
        assertFalse(rows.get(0).nested());
    }

    @Test public void pinAndUnpinReplaceTheSwipedHolderButKeepTheSession() {
        SessionItem item = new SessionItem(A, 0, 0, "", false, "");
        List<SessionItem> records = Collections.singletonList(item);
        List<SessionRow> rows = SessionRow.build(records, Collections.singletonMap("Games", records),
                true, Collections.singleton("Games"));
        SessionPins pins = new SessionPins();
        SessionsAdapter.Host host = mock(SessionsAdapter.Host.class);
        when(host.pinBadge(A)).thenAnswer(call -> pins.badge(A));
        SessionRow header = rows.get(0);
        SessionRow card = rows.get(1);
        int section = SessionsAdapter.viewType(header, host);
        int normal = SessionsAdapter.viewType(card, host);
        pins.toggle(A);
        int pinned = SessionsAdapter.viewType(card, host);
        assertNotEquals(normal, pinned);
        assertNotEquals(section, pinned);
        assertEquals(section, SessionsAdapter.viewType(header, host));
        assertEquals(A, card.item.fileName);
        pins.toggle(A);
        assertEquals(normal, SessionsAdapter.viewType(card, host));
    }

    @Test public void pinsOnlyComparePairsInPinOrderAndSurviveGroupChanges() {
        SessionPins pins = new SessionPins();
        pins.toggle(B);
        assertFalse(pins.canCompare());
        pins.toggle(A);
        assertTrue(pins.canCompare());
        assertEquals("A", pins.badge(B));
        assertEquals("B", pins.badge(A));
        List<String> pair = pins.snapshot();
        for (int i = 2; i < 15; i++) pins.toggle("session" + i);
        assertFalse(pins.canCompare());
        assertEquals("15", pins.badge("session14"));
        assertEquals(15, pins.size());
        assertEquals(Arrays.asList(B, A), pair);
        assertTrue(pins.retain(Arrays.asList(A, B, "session2")));
        assertFalse(pins.canCompare());
        assertTrue(pins.remove(Collections.singleton(B)));
        assertTrue(pins.canCompare());
        assertEquals(Arrays.asList(A, "session2"), pins.snapshot());
        pins.toggle(A);
        assertFalse(pins.canCompare());
        assertEquals("A", pins.badge("session2"));
        pins.clear();
        assertEquals(0, pins.size());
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
