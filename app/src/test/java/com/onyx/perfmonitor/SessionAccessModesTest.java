package com.onyx.perfmonitor;

import java.io.File;
import java.io.FileWriter;
import java.util.Arrays;
import org.junit.Test;
import org.junit.Rule;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class SessionAccessModesTest {
    @Rule public TemporaryFolder temp = new TemporaryFolder();

    private static Sample sample(String mode) {
        Sample s = new Sample();
        s.app = "com.example.game";
        s.accessMode = mode;
        return s;
    }

    @Test public void tracksOnlyRecordedModesAndCountsTransitions() {
        SessionAccessModes modes = new SessionAccessModes();
        assertEquals("UNKNOWN", modes.mode());
        modes.observe(sample("WADB"), true);
        modes.observe(sample("WADB"), true);
        assertEquals("WADB", modes.mode());
        Sample fallback = sample("ANDROID");
        modes.observe(fallback, true);
        assertEquals(1, fallback.droppedFrameGaps);
        Sample shizuku = sample("SHIZUKU");
        shizuku.droppedFrameGaps = 2;
        modes.observe(shizuku, true);
        assertEquals(2, shizuku.droppedFrameGaps);
        modes.observe(sample("WADB"), true);
        assertEquals("MIXED", modes.mode());
        assertTrue(modes.metadata().contains("WADB / ANDROID / SHIZUKU"));
        assertTrue(modes.metadata().contains("Meta Access mode switches,3\n"));
        modes.reset();
        modes.observe(sample("ROOT"), true);
        assertEquals("ROOT", modes.mode());
        assertTrue(modes.metadata().contains("Meta Access mode switches,0\n"));
    }

    @Test public void pacingDisabledAndUnknownModeDoNotFabricateGaps() {
        SessionAccessModes modes = new SessionAccessModes();
        modes.observe(sample("ROOT"), false);
        Sample invalid = sample("=untrusted");
        modes.observe(invalid, true);
        assertEquals("", invalid.accessMode);
        Sample wadb = sample("WADB");
        modes.observe(wadb, false);
        assertEquals(0, wadb.droppedFrameGaps);
        assertEquals("MIXED", modes.mode());
    }

    @Test public void bothWritersRoundTripPerSampleModesAndGapMarkers() throws Exception {
        for (boolean overlay : new boolean[]{false, true}) {
            SessionAccessModes modes = new SessionAccessModes();
            StringBuilder rows = new StringBuilder(SessionCsvFormatter.headerLine());
            StringBuilder scratch = new StringBuilder();
            long time = 0;
            for (String mode : Arrays.asList("WADB", "ANDROID", "SHIZUKU", "ROOT", "WADB")) {
                Sample s = sample(mode);
                s.timeMs = time += 1000;
                if (!"ANDROID".equals(mode)) s.frameIntervalsMs.add(8.333);
                modes.observe(s, true);
                if (overlay) {
                    OverlaySessionRecorder.appendRow(scratch, s);
                    rows.append(scratch);
                } else SessionCsvFormatter.appendSample(rows, s);
            }
            File file = temp.newFile();
            try (FileWriter w = new FileWriter(file)) {
                w.write(SessionCsvFormatter.buildSessionCsv(rows, "test", modes.mode(), modes.metadata()));
            }
            SessionData d = SessionData.load(file);
            assertNotNull(d);
            assertEquals("MIXED", d.mode);
            assertEquals(Arrays.asList("WADB", "ANDROID", "SHIZUKU", "ROOT", "WADB"), d.accessModes);
            assertEquals("4", d.advancedMetadata.get("Access mode switches"));
            assertEquals(4, d.frameCaptureGapCount);
        }
    }

    @Test public void legacyModeHeaderDoesNotInventPerRowAccessModes() throws Exception {
        StringBuilder rows = new StringBuilder(SessionCsvFormatter.headerLine());
        SessionCsvFormatter.appendSample(rows, sample("ROOT"));
        StringBuilder legacy = new StringBuilder();
        for (String line : rows.toString().split("\\n"))
            legacy.append(line.substring(0, line.lastIndexOf(','))).append('\n');
        File file = temp.newFile();
        try (FileWriter w = new FileWriter(file)) {
            w.write(SessionCsvFormatter.buildSessionCsv(legacy, "test", "ROOT"));
        }
        SessionData d = SessionData.load(file);
        assertNotNull(d);
        assertEquals("ROOT", d.mode);
        assertEquals(Arrays.asList(""), d.accessModes);
    }
}
