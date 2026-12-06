package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileWriter;
import java.util.Arrays;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class SessionCsvRoundTripTest {

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    // These tests describe the classic 8-core file layout (38 columns), so pin the
    // device to 8 cores instead of depending on the machine running the tests.
    @Before
    public void pinEightCoreDevice() {
        CpuTopology.setCoreCountForTesting(8);
    }

    @After
    public void restoreCoreDetection() {
        CpuTopology.setCoreCountForTesting(0);
    }

    @Test
    public void formatterOutputRoundTripsAllCurrentColumns() throws Exception {
        Sample sample = new Sample();
        sample.timeMs = 125_000;
        sample.app = "Game, \"Pro\"";
        sample.fps = 59.8;
        sample.currentMa = 1200;
        sample.voltage = 4.012;
        sample.power = 4.81;
        sample.battery = 87;
        sample.secondsPerPercent = 540;
        sample.temperatureC = 39.4;
        Arrays.fill(sample.cpu, 12.5);
        Arrays.fill(sample.cpuFreqMHz, 1800);
        sample.gpuFreqMHz = 950;
        sample.gpuLoadPercent = 72.3;
        sample.averageFrameTimeMs = 16.72;
        sample.frameTimeStdDevMs = 1.25;
        sample.stutterCount = 3;
        sample.frameRefreshPeriodMs = 8.333333;
        sample.droppedFrameGaps = 2;
        sample.fpsSource = "SURFACE_FLINGER";
        sample.frameIntervalsMs.add(16.667);
        sample.frameIntervalsMs.add(33.333);
        sample.frameIntervalsMs.add(10_001.0);
        sample.ramUsagePercent = 64.2;
        sample.cpuTemperatureC = 52.1;
        sample.gpuTemperatureC = 46.7;
        sample.thermalStatus = 2;
        sample.coolingDeviceActive = 1;
        sample.socTemperatureC = 54.3;

        StringBuilder csv = new StringBuilder();
        SessionCsvFormatter.appendHeader(csv);
        SessionCsvFormatter.appendSample(csv, sample);

        String[] lines = csv.toString().split("\\n");
        assertEquals(2, lines.length);
        assertEquals(42, lines[0].split(",", -1).length);
        org.junit.Assert.assertTrue(lines[0].contains("Hitch Count (sampled window)"));

        File file = temporaryFolder.newFile("round_trip.csv");
        try (FileWriter writer = new FileWriter(file)) {
            writer.write("SESSION INFO\n");
            writer.write("Device,Test device\n");
            writer.write("PERFORMANCE READINGS\n");
            writer.write(csv.toString());
        }

        SessionData data = SessionData.load(file);

        assertNotNull(data);
        assertFalse(data.legacyStutterCountColumn);
        assertEquals(1, data.times.size());
        assertEquals(125.0, data.times.get(0), 0.0001);
        assertEquals(59.8, data.fps.get(0), 0.0001);
        assertEquals(1200.0, data.current.get(0), 0.0001);
        assertEquals(4.012, data.voltage.get(0), 0.0001);
        assertEquals(4.81, data.power.get(0), 0.0001);
        assertEquals(87.0, data.battery.get(0), 0.0001);
        assertEquals(-1.0, data.secondsPerPercent.get(0), 0.0001);
        assertEquals(39.4, data.temperature.get(0), 0.0001);
        assertEquals(12.5, data.cpu.get(0).get(0), 0.0001);
        assertEquals(1800.0, data.cpuFreq.get(0).get(0), 0.0001);
        assertEquals(950.0, data.gpuFreq.get(0), 0.0001);
        assertEquals(72.3, data.gpuLoad.get(0), 0.0001);
        assertEquals(16.72, data.averageFrameTime.get(0), 0.0001);
        assertEquals(1.25, data.frameTimeStdDev.get(0), 0.0001);
        assertEquals(3.0, data.stutterCount.get(0), 0.0001);
        assertEquals(Arrays.asList(16.667, 33.333, 10_001.0), data.frameIntervalsMs);
        assertEquals(Arrays.asList(8.333333, 8.333333, 8.333333),
                data.frameIntervalRefreshPeriodsMs);
        assertEquals(2, data.frameCaptureGapCount);
        assertEquals(64.2, data.ramUsage.get(0), 0.0001);
        assertEquals(52.1, data.cpuTemperature.get(0), 0.0001);
        assertEquals(46.7, data.gpuTemperature.get(0), 0.0001);
        assertEquals(54.3, data.socTemperature.get(0), 0.0001);
        assertEquals(-1, data.socHotspotEstimate.get(0), 0.0001);
        assertEquals(2.0, data.thermalStatus.get(0), 0.0001);
        assertEquals(1.0, data.coolingDeviceActive.get(0), 0.0001);
    }

    @Test
    public void unavailableThermalValuesAreWrittenAsEmptyCsvFields() throws Exception {
        Sample sample = new Sample();
        sample.app = "Test";
        sample.thermalStatus = ThermalStatusReader.UNAVAILABLE;
        sample.coolingDeviceActive = ThermalCoolingReader.UNAVAILABLE;

        StringBuilder csv = new StringBuilder();
        SessionCsvFormatter.appendHeader(csv);
        SessionCsvFormatter.appendSample(csv, sample);

        String[] lines = csv.toString().split("\\n");
        String[] columns = lines[1].split(",", -1);

        assertEquals(42, columns.length);
        assertEquals("", columns[35]);
        assertEquals("", columns[36]);
        assertEquals("", columns[38]);
    }

    @Test public void signedPowerValiditySurvivesCsvRoundTrip() throws Exception {
        Sample sample = new Sample();
        sample.app = "game"; sample.power = -1; sample.powerValid = true;
        StringBuilder csv = new StringBuilder();
        SessionCsvFormatter.appendHeader(csv);
        SessionCsvFormatter.appendSample(csv, sample);
        sample.timeMs = 1000; sample.powerValid = false;
        sample.socTemperatureC = 61.2; sample.socTemperatureEstimated = true;
        SessionCsvFormatter.appendSample(csv, sample);
        sample.timeMs = 2000; sample.power = -0.999;
        SessionCsvFormatter.appendSample(csv, sample);
        File file = temporaryFolder.newFile("power.csv");
        try (FileWriter writer = new FileWriter(file)) {
            writer.write("PERFORMANCE READINGS\n" + csv);
        }
        SessionData data = SessionData.load(file);
        assertNotNull(data);
        assertEquals(-1d, data.power.get(0), 0);
        org.junit.Assert.assertTrue(Double.isNaN(data.power.get(1)));
        assertEquals(-1d, data.power.get(2), 0);
        assertEquals(-1d, data.socTemperature.get(1), 0);
        assertEquals(61.2, data.socHotspotEstimate.get(1), 0.0001);
        File legacy = temporaryFolder.newFile("legacy_power.csv");
        try (FileWriter writer = new FileWriter(legacy)) {
            writer.write("PERFORMANCE READINGS\n");
            for (String line : csv.toString().split("\\n")) {
                String legacyLine = line;
                for (int i = 0; i < 3; i++) legacyLine = legacyLine.substring(0, legacyLine.lastIndexOf(','));
                writer.write(legacyLine + "\n");
            }
        }
        org.junit.Assert.assertTrue(Double.isNaN(SessionData.load(legacy).power.get(0)));
    }

    @Test
    public void formulaLikeTextCellsAreExportedAsPlainText() {
        Sample sample = new Sample();
        sample.app = "=HYPERLINK(\"https://example.com\",\"open\")";
        sample.fpsSource = "+cmd|' /C calc'!A0";

        StringBuilder csv = new StringBuilder();
        SessionCsvFormatter.appendSample(csv, sample);

        org.junit.Assert.assertTrue(csv.toString().contains("\"'=HYPERLINK("));
        org.junit.Assert.assertTrue(csv.toString().contains("\"'+cmd|'"));
    }

    @Test
    public void completeSessionExportRoundTripsMetadataAndReadings() throws Exception {
        Sample sample = new Sample();
        sample.timeMs = 12_000;
        sample.app = "Game";
        sample.fps = 60.0;

        StringBuilder readings = new StringBuilder();
        SessionCsvFormatter.appendHeader(readings);
        SessionCsvFormatter.appendSample(readings, sample);

        String summary = "Run time: 2 minutes\nGame: \"Pro\", stable";
        String csv = SessionCsvFormatter.buildSessionCsv(readings, summary, "ROOT");

        assertTrue(csv.startsWith("SESSION INFO\nDevice,"));
        assertTrue(csv.contains("\nAndroid,"));
        assertTrue(csv.contains("\nMode,ROOT\n"));
        assertTrue(csv.contains("\nSummary\n\"Run time: 2 minutes\n"
                + "Game: \"\"Pro\"\", stable\"\n\nPERFORMANCE READINGS\n"));
        assertTrue(csv.endsWith(readings.toString()));

        File file = temporaryFolder.newFile("complete_export.csv");
        try (FileWriter writer = new FileWriter(file)) {
            writer.write(csv);
        }

        SessionData data = SessionData.load(file);
        assertNotNull(data);
        assertEquals("ROOT", data.mode);
        assertEquals(1, data.times.size());
        assertEquals(12.0, data.times.get(0), 0.0001);
        assertEquals(60.0, data.fps.get(0), 0.0001);
    }

    @Test
    public void wadbSessionRoundTripsCapturedFrameIntervalsAndMode() throws Exception {
        Sample sample = new Sample();
        sample.timeMs = 1000;
        sample.app = "com.example.game";
        sample.fps = 120;
        sample.fpsSource = "BLAST SF latency";
        sample.frameRefreshPeriodMs = 8.333333;
        sample.frameIntervalsMs.addAll(Arrays.asList(8.333, 8.334, 16.667));
        sample.droppedFrameGaps = 1;
        StringBuilder readings = new StringBuilder();
        SessionCsvFormatter.appendHeader(readings);
        SessionCsvFormatter.appendSample(readings, sample);
        File file = temporaryFolder.newFile("wadb_session.csv");
        try (FileWriter writer = new FileWriter(file)) {
            writer.write(SessionCsvFormatter.buildSessionCsv(readings, "WADB test", "WADB"));
        }
        SessionData data = SessionData.load(file);
        assertNotNull(data);
        assertEquals("WADB", data.mode);
        assertEquals(120.0, data.fps.get(0), 0.001);
        assertEquals(Arrays.asList(8.333, 8.334, 16.667), data.frameIntervalsMs);
        assertEquals(Arrays.asList(8.333333, 8.333333, 8.333333),
                data.frameIntervalRefreshPeriodsMs);
        assertEquals(1, data.frameCaptureGapCount);
    }

    @Test
    public void formulaLikeSummaryIsExportedAsPlainText() {
        String csv = SessionCsvFormatter.buildSessionCsv(
                new StringBuilder(), "=1+1", "ROOT");
        org.junit.Assert.assertTrue(csv.contains("\"'=1+1\""));
    }
}
