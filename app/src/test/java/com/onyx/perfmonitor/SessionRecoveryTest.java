package com.onyx.perfmonitor;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static com.onyx.perfmonitor.SessionFileManager.RecoveryResult;
import static org.junit.Assert.*;

public class SessionRecoveryTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    private static final String NAME = "overlay_recovery_2026-12-01_01-02-03.tmp";
    private static final String HEADER = "Time,App,FPS,Current,Voltage,Power,Battery,Temperature\n";
    private static final String FIRST = "00:01,game,60,-100,4,-.4,90,35\n";
    private static final String LAST = "00:03,game,120,-100,4,-.4,89,35\n";

    private File source(String csv) throws IOException {
        File file = new File(temp.getRoot(), NAME);
        Files.write(file.toPath(), csv.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    private RecoveryResult recover() {
        return SessionFileManager.recoverRecording(temp.getRoot(), NAME, "Phone", "16", true);
    }

    private List<SessionItem> history() {
        return SessionFileManager.loadHistoryItems(null, temp.getRoot(), Collections.emptySet());
    }

    private SessionItem onlyItem() {
        List<SessionItem> items = history();
        assertEquals(1, items.size());
        return items.get(0);
    }

    private File saved() {
        return new File(temp.getRoot(), onlyItem().fileName);
    }

    @Test public void completeRecoveryUsesLogicalRecordsWithoutImportedBadge() throws Exception {
        File original = source(SessionCsvFormatter.headerLine(8)
                + "00:01,1250,\"one\ntwo\",60,-100,4,-.4,90,35,1,2,3,4,5,6,7,8\n");
        assertEquals(RecoveryResult.COMPLETE, recover());
        assertFalse(original.exists());
        SessionItem item = onlyItem();
        assertTrue(item.recovered);
        assertFalse(item.imported);
        assertFalse(item.partialRecovery);
        assertArrayEquals(new double[]{1, 1.25, 60, 90, 90},
                SessionsAdapter.readQuickSummary(saved()), 0);
    }

    @Test public void damagedMiddleKeepsBothSidesAndRetryDoesNotDuplicate() throws Exception {
        String rows = HEADER + FIRST + "bad,row\n" + "bad,game,1,-1,4,-4,90,35\n" + LAST;
        File original = source(rows);
        assertEquals(RecoveryResult.PARTIAL, recover());
        assertTrue(onlyItem().partialRecovery);
        assertTrue(SessionData.isValidSession(saved()));
        assertEquals(Arrays.asList(1.0, 3.0), SessionData.load(saved()).times);
        assertArrayEquals(new double[]{2, 3, 90, 90, 89},
                SessionsAdapter.readQuickSummary(saved()), 0);
        assertEquals(RecoveryResult.ALREADY_SAVED, recover());
        assertArrayEquals(rows.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(original.toPath()));
        assertTrue(saved().delete());
        assertEquals(RecoveryResult.PARTIAL, recover());
        assertTrue(SessionFileManager.deleteRecoveryFile(temp.getRoot(), NAME));
        assertTrue(saved().isFile());
    }

    @Test public void gapSeparatesFrameWindowsAcrossSkippedRows() throws Exception {
        String header = SessionCsvFormatter.headerLine(8);
        String[] fields = new String[header.trim().split(",").length];
        Arrays.fill(fields, "");
        fields[0] = "00:01";
        fields[1] = "1250";
        fields[2] = "\"game, \"\"one\"\"\nname\"";
        fields[3] = "60";
        fields[31] = "16.667;16.667";
        fields[38] = "\"0\"";
        String first = String.join(",", fields);
        fields[1] = "3250";
        source(header + first + "\ninvalid\n" + String.join(",", fields) + "\n");
        assertEquals(RecoveryResult.PARTIAL, recover());
        SessionData data = SessionData.load(saved());
        assertEquals(Arrays.asList(1.25, 3.25), data.times);
        assertEquals(1, data.frameCaptureGapCount);
        assertEquals(Collections.singleton(2), data.frameCaptureGapIndices);
        assertEquals("game, \"one\"\nname", data.apps.get(1));
    }

    @Test public void incompleteTailIsRetainedEvenWhenItLooksLikeAValidRow() throws Exception {
        String rows = HEADER + FIRST + LAST.trim();
        File original = source(rows);
        assertEquals(RecoveryResult.PARTIAL, recover());
        assertEquals(Collections.singletonList(1.0), SessionData.load(saved()).times);
        assertArrayEquals(rows.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(original.toPath()));
    }

    @Test public void unclosedFieldCannotInjectReadings() throws Exception {
        String rows = HEADER + FIRST + "00:02,\"broken\n" + LAST;
        File original = source(rows);
        assertEquals(RecoveryResult.PARTIAL, recover());
        assertEquals(Collections.singletonList(1.0), SessionData.load(saved()).times);
        assertArrayEquals(rows.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(original.toPath()));
    }

    @Test public void badHeadersAndEmptyDataNeverPublish() throws Exception {
        for (String rows : new String[]{"bad header\n" + FIRST, HEADER, HEADER + "bad,row\n",
                HEADER + "00:01,\"broken\n" + LAST, HEADER + LAST.trim()}) {
            File original = source(rows);
            assertEquals(RecoveryResult.FAILED, recover());
            assertArrayEquals(rows.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(original.toPath()));
            assertTrue(history().isEmpty());
            assertArrayEquals(new String[]{NAME}, temp.getRoot().list());
        }
    }

    @Test public void overlongRecordFailsSummaryAndAnalysisWithoutReturningPartialStats() throws Exception {
        String huge = "a".repeat(150000);
        for (String value : new String[]{huge + huge, huge + "\n" + huge}) {
            File csv = source("PERFORMANCE READINGS\n" + HEADER + FIRST
                    + "00:02,\"" + value + "\",120,-100,4,-.4,89,35\n");
            assertFalse(SessionData.isValidSession(csv));
            assertNull(SessionsAdapter.readQuickSummary(csv));
            assertNull(SessionData.load(csv));
        }
        assertNull(SessionData.readMeta(null, source("Device," + huge + huge + "\n")));
    }

    @Test public void exactLimitAndLargeMultiRecordFilesStillLoad() throws Exception {
        String row = FIRST.replace("game", "x".repeat(SessionData.MAX_RECORD_CHARS - FIRST.length() + 5));
        assertEquals(SessionData.MAX_RECORD_CHARS, row.length() - 1);
        File csv = source("PERFORMANCE READINGS\n" + HEADER + row + LAST);
        assertTrue(SessionData.isValidSession(csv));
        assertArrayEquals(new double[]{2, 3, 90, 90, 89}, SessionsAdapter.readQuickSummary(csv), 0);
        assertEquals(2, SessionData.load(csv).times.size());
    }

    @Test public void oversizedRowIsSkippedWhenTheBoundaryIsClear() throws Exception {
        String rows = HEADER + FIRST + "00:02,\"" + "x".repeat(300000)
                + "\n" + FIRST + "\",5,0,0,0,0,0\n" + LAST;
        File original = source(rows);
        assertEquals(RecoveryResult.PARTIAL, recover());
        assertEquals(Arrays.asList(1.0, 3.0), SessionData.load(saved()).times);
        assertArrayEquals(rows.getBytes(StandardCharsets.UTF_8), Files.readAllBytes(original.toPath()));
    }

    @Test public void legacyGapDoesNotBecomeCpuOrThermalData() throws Exception {
        source(HEADER + FIRST + "bad,row\n" + LAST);
        assertEquals(RecoveryResult.PARTIAL, recover());
        SessionData data = SessionData.load(saved());
        assertEquals(1, data.frameCaptureGapCount);
        assertTrue(data.sampleCaptureGap.get(1));
        assertEquals(-1, data.cpu.get(0).get(1), 0);
        assertEquals(-1, data.coolingDeviceActive.get(1), 0);
        assertEquals(35, data.temperature.get(1), 0);
        assertTrue(data.frameIntervalsMs.isEmpty());
    }

    @Test public void oldFrameColumnAndLegacyDrainKeepTheirPositions() throws Exception {
        String[] names = new String[32];
        Arrays.fill(names, "");
        String[] prefix = HEADER.trim().replace("Temperature", "Seconds per 1% drain,Temperature").split(",");
        System.arraycopy(prefix, 0, names, 0, prefix.length);
        names[31] = "Frame Intervals (ms)";
        String[] row = new String[32];
        Arrays.fill(row, "");
        row[0] = "00:01";
        row[7] = "120";
        row[8] = "33";
        row[31] = "16;17";
        String first = String.join(",", row);
        row[0] = "00:03";
        source(String.join(",", names) + "\n" + first + "\nbad,row\n" + String.join(",", row) + "\n");
        assertEquals(RecoveryResult.PARTIAL, recover());
        SessionData data = SessionData.load(saved());
        assertEquals(Collections.singleton(2), data.frameCaptureGapIndices);
        assertEquals(4, data.frameIntervalsMs.size());
        assertEquals(120, data.secondsPerPercent.get(1), 0);
        assertEquals(-1, data.ramUsage.get(1), 0);
        assertEquals(-1, data.coolingDeviceActive.get(1), 0);
    }

    @Test public void completeRecoveryRetryDoesNotDuplicateOrMergeDistinctSources() throws Exception {
        source(HEADER + FIRST);
        assertEquals(RecoveryResult.COMPLETE, recover());
        File saved = saved();
        byte[] bytes = Files.readAllBytes(saved.toPath());
        // Restore the same input as if the process died before deleting it.
        File original = source(HEADER + FIRST);
        assertEquals(RecoveryResult.COMPLETE, recover());
        assertFalse(original.exists());
        assertEquals(1, history().size());
        assertArrayEquals(bytes, Files.readAllBytes(saved.toPath()));
        String other = NAME.replace(".tmp", "-1.tmp");
        Files.write(new File(temp.getRoot(), other).toPath(), (HEADER + FIRST).getBytes(StandardCharsets.UTF_8));
        assertEquals(RecoveryResult.COMPLETE, SessionFileManager.recoverRecording(temp.getRoot(),
                other, "Phone", "16", true));
        assertEquals(2, history().size());
    }

    @Test public void undeletableOriginalCannotPublishTwice() throws Exception {
        File original = new File(source(HEADER + FIRST).getPath()) {
            @Override public boolean delete() { return false; }
        };
        for (int i = 0; i < 2; i++) {
            assertTrue(OverlaySessionRecorder.finalizeRowsFile(original, temp.getRoot(),
                    "session_2026-12-01_01-02-03", "Mode,RECOVERED\nPERFORMANCE READINGS\n", true));
            assertTrue(original.exists());
            assertEquals(1, history().size());
        }
    }
}
