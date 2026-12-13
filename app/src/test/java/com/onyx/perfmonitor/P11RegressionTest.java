package com.onyx.perfmonitor;

import static org.junit.Assert.*;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class P11RegressionTest {
    @Rule public final TemporaryFolder temp = new TemporaryFolder();

    @Test public void partialRowsNeverReachHistoryOrClobberSavedSessions() throws Exception {
        File dir = temp.newFolder();
        String base = "session_2026-12-13_21-50-00";
        File a = SessionPublication.stage(dir), b = SessionPublication.stage(dir);
        Files.write(a.toPath(), new byte[]{1});
        Files.write(b.toPath(), new byte[]{2});
        assertTrue(SessionFileManager.listVisibleSessionNames(dir, Collections.emptySet()).isEmpty());
        File first = SessionPublication.publish(a, base);
        File second = SessionPublication.publish(b, base);
        assertEquals(base + ".csv", first.getName());
        assertEquals(base + "-1.csv", second.getName());
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(first.toPath()));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(second.toPath()));
        assertFalse(a.exists());
        assertFalse(b.exists());
    }

    @Test public void recoveryUsesLastCompleteTimestampEvenWithQuotedNewlines() throws Exception {
        File file = temp.newFile();
        String rows = "time,ms,app\n00:01,1000,\"one\n00:11,11000,foo\"\n";
        String tail = "01:00,60000,\"unfinished\n00:59,59000,foo";
        Files.write(file.toPath(), (rows + tail).getBytes(StandardCharsets.UTF_8));
        OverlaySessionRecorder.RecoveryScan scan = OverlaySessionRecorder.scanRows(file);
        assertEquals(rows.length(), scan.completeBytes);
        assertEquals(1000, scan.lastTimeMs);
    }

    @Test public void sparseRowsStillRejectOverflowAndNonzeroPresentation() {
        LatencyTimestampBuffer buf = new LatencyTimestampBuffer();
        String header = " 8333333\r\n";
        assertEquals(8333333, ExperimentalLatencyTransport.zeroPresentationHeader(
                header + " -1\t0  2 \r\n0 9223372036854775807 1\n", buf));
        for (String row : new String[]{"0 1 2", "0 0", "0 0 0 extra", "0 0 9223372036854775808",
                "-9223372036854775809 0 0", "0 9223372036854775808 0", "0 +0 0"}) {
            assertEquals(row, -1, ExperimentalLatencyTransport.zeroPresentationHeader(header + row, buf));
        }
    }

    @Test public void maskUnionsReuseExistingImmutableValues() {
        MetricMask fps = new MetricMask(MetricMask.FPS);
        assertSame(fps, MetricMask.NONE.or(fps));
        assertSame(MetricMask.ALL, MetricMask.ALL.or(fps));
        assertEquals(MetricMask.FPS | MetricMask.RAM, fps.or(new MetricMask(MetricMask.RAM)).bits);
    }
    @Test public void bothWritersEscapeNamesAndKeepFormulaLikeTextInert() {
        Sample sample = new Sample();
        sample.app = " =\"Game\"";
        StringBuilder app = new StringBuilder(), overlay = new StringBuilder();
        SessionCsvFormatter.appendSample(app, sample);
        OverlaySessionRecorder.appendRow(overlay, sample);
        String prefix = "00:00,0,\"' =\"\"Game\"\"\",";
        assertTrue(app.toString().startsWith(prefix));
        assertTrue(overlay.toString().startsWith(prefix));
    }
}
