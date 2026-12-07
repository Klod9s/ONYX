package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileWriter;
import java.util.Arrays;

import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** Core-count detection and the 8-to-10-core CSV layout. */
public class CpuCoreCountTest {

    private static final int LEGACY_COLUMNS = 39;

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    @After
    public void restoreCoreDetection() {
        CpuTopology.setCoreCountForTesting(0);
    }

    @Test
    public void parsesKernelPossibleMasks() {
        assertEquals(8, CpuTopology.parsePossible("0-7\n"));
        assertEquals(10, CpuTopology.parsePossible("0-9"));
        assertEquals(6, CpuTopology.parsePossible("0-5"));
        assertEquals(1, CpuTopology.parsePossible("0"));
        assertEquals(6, CpuTopology.parsePossible("0,2-5"));
        assertEquals(-1, CpuTopology.parsePossible(""));
        assertEquals(-1, CpuTopology.parsePossible(null));
        assertEquals(-1, CpuTopology.parsePossible("0-"));
        assertEquals(-1, CpuTopology.parsePossible("abc"));
        assertEquals(-1, CpuTopology.parsePossible("5-2"));
    }

    @Test
    public void buildsShellCoreList() {
        assertEquals("0 1 2 3 4 5", CpuTopology.coreIndexList(6));
        assertEquals("0 1 2 3 4 5 6 7 8 9", CpuTopology.coreIndexList(10));
    }

    @Test
    public void pinnedCoreCountIsClamped() {
        CpuTopology.setCoreCountForTesting(64);
        assertEquals(CpuTopology.MAX_CORES, CpuTopology.coreCount());
        CpuTopology.setCoreCountForTesting(4);
        assertEquals(4, CpuTopology.coreCount());
        // The CSV never shrinks below the legacy 8 columns.
        assertEquals(8, CpuTopology.csvCoreCount());
    }

    @Test
    public void eightCoreDeviceWritesTheClassicLayout() {
        CpuTopology.setCoreCountForTesting(8);
        String header = SessionCsvFormatter.headerLine();
        assertEquals(LEGACY_COLUMNS + 4, header.trim().split(",", -1).length);
        assertFalse(header.contains("CPU 8"));
    }

    @Test
    public void smallerDeviceKeepsEightCpuColumns() {
        CpuTopology.setCoreCountForTesting(4);
        assertEquals(LEGACY_COLUMNS + 4,
                SessionCsvFormatter.headerLine().trim().split(",", -1).length);
    }

    @Test
    public void tenCoreDeviceAppendsExtraColumnsAtTheEnd() {
        CpuTopology.setCoreCountForTesting(10);
        String[] header = SessionCsvFormatter.headerLine().trim().split(",", -1);
        assertEquals(LEGACY_COLUMNS + 8, header.length);
        assertEquals("Frame Refresh Period (ms)", header[LEGACY_COLUMNS - 2]);
        assertEquals("Frame Capture Gaps", header[LEGACY_COLUMNS - 1]);
        assertEquals("CPU 8 (%)", header[LEGACY_COLUMNS]);
        assertEquals("CPU 9 (%)", header[LEGACY_COLUMNS + 1]);
        assertEquals("CPU 8 Frequency (MHz)", header[LEGACY_COLUMNS + 2]);
        assertEquals("CPU 9 Frequency (MHz)", header[LEGACY_COLUMNS + 3]);
    }

    @Test
    public void tenCoreRowKeepsEveryLegacyColumnInPlace() {
        Sample sample = fullSample();

        CpuTopology.setCoreCountForTesting(8);
        StringBuilder eight = new StringBuilder();
        SessionCsvFormatter.appendSample(eight, sample);

        CpuTopology.setCoreCountForTesting(10);
        StringBuilder ten = new StringBuilder();
        SessionCsvFormatter.appendSample(ten, sample);

        String[] legacyRow = eight.toString().trim().split(",", -1);
        String[] tenRow = ten.toString().trim().split(",", -1);
        assertEquals(LEGACY_COLUMNS + 4, legacyRow.length);
        assertEquals(LEGACY_COLUMNS + 8, tenRow.length);
        // Older readers address columns by position: the first 38 must be identical.
        assertEquals(Arrays.asList(legacyRow).subList(0, LEGACY_COLUMNS),
                Arrays.asList(tenRow).subList(0, LEGACY_COLUMNS));
        assertEquals("18.0", tenRow[LEGACY_COLUMNS]);
        assertEquals("19.0", tenRow[LEGACY_COLUMNS + 1]);
        assertEquals("1800.0", tenRow[LEGACY_COLUMNS + 2]);
        assertEquals("1900.0", tenRow[LEGACY_COLUMNS + 3]);
        assertEquals(legacyRow[LEGACY_COLUMNS], tenRow[LEGACY_COLUMNS + 4]);
    }

    @Test
    public void tenCoreSessionRoundTrips() throws Exception {
        CpuTopology.setCoreCountForTesting(10);
        SessionData data = SessionData.load(writeSession(fullSample()));

        assertNotNull(data);
        assertEquals(10, data.cpu.size());
        assertEquals(10, data.cpuFreq.size());
        for (int core = 0; core < 10; core++) {
            assertEquals(10.0 + core, data.cpu.get(core).get(0), 0.0001);
            assertEquals(1000.0 + core * 100.0, data.cpuFreq.get(core).get(0), 0.0001);
        }
        assertEquals(10, data.activeCpuCoreCount());
        assertEquals(10, data.activeCpuFreqCoreCount());
        // Columns after the CPU block are not disturbed by the extra columns.
        assertEquals(950.0, data.gpuFreq.get(0), 0.0001);
        assertEquals(64.2, data.ramUsage.get(0), 0.0001);
        assertEquals(1.0, data.coolingDeviceActive.get(0), 0.0001);
    }

    @Test
    public void sessionSizeComesFromTheFileNotTheDevice() throws Exception {
        CpuTopology.setCoreCountForTesting(10);
        File file = writeSession(fullSample());

        // The same file viewed on an 8-core phone still shows all 10 cores.
        CpuTopology.setCoreCountForTesting(8);
        SessionData data = SessionData.load(file);

        assertNotNull(data);
        assertEquals(10, data.activeCpuCoreCount());
        assertEquals(19.0, data.cpu.get(9).get(0), 0.0001);
    }

    @Test
    public void legacyEightCoreFileLoadsWithoutExtraCores() throws Exception {
        CpuTopology.setCoreCountForTesting(8);
        SessionData data = SessionData.load(writeSession(fullSample()));

        assertNotNull(data);
        assertEquals(8, data.cpu.size());
        assertEquals(8, data.cpuFreq.size());
        assertEquals(17.0, data.cpu.get(7).get(0), 0.0001);
        assertEquals(8, data.activeCpuCoreCount());
    }

    @Test
    public void sixCoreSessionShowsOnlySixCores() throws Exception {
        CpuTopology.setCoreCountForTesting(6);
        Sample sample = fullSample();
        for (int core = 6; core < CpuTopology.MAX_CORES; core++) {
            sample.cpu[core] = -1;
            sample.cpuFreqMHz[core] = -1;
        }
        SessionData data = SessionData.load(writeSession(sample));

        assertNotNull(data);
        // Still 8 lists (legacy layout), but only 6 cores carry data.
        assertEquals(8, data.cpu.size());
        assertEquals(6, data.activeCpuCoreCount());
        assertEquals(6, data.activeCpuFreqCoreCount());
    }

    @Test
    public void sessionWithoutCpuReadingsHasNoActiveCores() throws Exception {
        CpuTopology.setCoreCountForTesting(8);
        Sample sample = fullSample();
        Arrays.fill(sample.cpu, -1);
        Arrays.fill(sample.cpuFreqMHz, -1);
        SessionData data = SessionData.load(writeSession(sample));

        assertNotNull(data);
        assertEquals(0, data.activeCpuCoreCount());
        assertEquals(0, data.activeCpuFreqCoreCount());
    }

    @Test
    public void extraColumnsAreFoundByHeaderNotPosition() throws Exception {
        // Extra cores deliberately reordered and with a gap (CPU 9 absent).
        File file = temporaryFolder.newFile("reordered.csv");
        String[] base = SessionCsvFormatter.headerLine(8).trim().split(",", -1);
        StringBuilder header = new StringBuilder(String.join(",", base));
        header.append(",CPU 10 Frequency (MHz),CPU 8 (%)");
        StringBuilder row = new StringBuilder();
        for (int i = 0; i < base.length; i++) {
            if (i > 0) row.append(',');
            if (i == 0) row.append("00:01");
            else if (i == 1) row.append("1000");
            else if (i == 2) row.append("\"App\"");
        }
        row.append(",2100,42.5");
        try (FileWriter writer = new FileWriter(file)) {
            writer.write("SESSION INFO\nDevice,Test\nPERFORMANCE READINGS\n");
            writer.write(header + "\n" + row + "\n");
        }
        // MAX_CORES is 10, so core index 10 is out of range and must be ignored safely.
        SessionData data = SessionData.load(file);

        assertNotNull(data);
        assertEquals(9, data.cpu.size());
        assertEquals(42.5, data.cpu.get(8).get(0), 0.0001);
        assertEquals(9, data.activeCpuCoreCount());
    }

    private Sample fullSample() {
        Sample sample = new Sample();
        sample.timeMs = 5_000;
        sample.app = "Game";
        sample.fps = 60;
        sample.currentMa = 1200;
        sample.voltage = 4.0;
        sample.power = 4.8;
        sample.battery = 80;
        sample.temperatureC = 40;
        for (int core = 0; core < CpuTopology.MAX_CORES; core++) {
            sample.cpu[core] = 10 + core;
            sample.cpuFreqMHz[core] = 1000 + core * 100;
        }
        sample.gpuFreqMHz = 950;
        sample.gpuLoadPercent = 70;
        sample.fpsSource = "SURFACE_FLINGER";
        sample.ramUsagePercent = 64.2;
        sample.cpuTemperatureC = 52.1;
        sample.gpuTemperatureC = 46.7;
        sample.thermalStatus = 2;
        sample.coolingDeviceActive = 1;
        return sample;
    }

    private File writeSession(Sample sample) throws Exception {
        StringBuilder csv = new StringBuilder();
        SessionCsvFormatter.appendHeader(csv);
        SessionCsvFormatter.appendSample(csv, sample);
        File file = temporaryFolder.newFile();
        try (FileWriter writer = new FileWriter(file)) {
            writer.write("SESSION INFO\nDevice,Test device\nPERFORMANCE READINGS\n");
            writer.write(csv.toString());
        }
        return file;
    }

    @Test
    public void headerAndRowAlwaysHaveTheSameColumnCount() {
        for (int cores = 8; cores <= 10; cores++) {
            CpuTopology.setCoreCountForTesting(cores);
            Sample s = new Sample();
            s.app = "Test";

            int headerCols = SessionCsvFormatter.headerLine().trim().split(",", -1).length;
            StringBuilder row = new StringBuilder();
            SessionCsvFormatter.appendSample(row, s);
            int rowCols = row.toString().split(",", -1).length;

            assertEquals("cores=" + cores, headerCols, rowCols);
        }
        CpuTopology.setCoreCountForTesting(0);
    }

}
