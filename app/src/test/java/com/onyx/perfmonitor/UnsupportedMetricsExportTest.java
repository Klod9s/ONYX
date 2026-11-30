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

/**
 * A metric the profile pruned is read as "unavailable" (-1). These tests pin
 * what the existing pipeline then does with it: no misleading zeros, the
 * column stays in the CSV for metrics the user keeps checked, and analysis
 * treats the metric as absent.
 */
public class UnsupportedMetricsExportTest {
    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Before
    public void pinCores() {
        CpuTopology.setCoreCountForTesting(8);
    }

    @After
    public void unpinCores() {
        CpuTopology.setCoreCountForTesting(0);
    }

    private static Sample sampleWithoutGpuAndCpuTemps() {
        Sample s = new Sample();
        s.timeMs = 5000;
        s.app = "game";
        s.fps = 60;
        s.currentMa = 800;
        s.voltage = 4.0;
        s.power = 3.2;
        s.battery = 80;
        s.temperatureC = 35;
        Arrays.fill(s.cpu, 20.0);
        Arrays.fill(s.cpuFreqMHz, 1500);
        // Pruned by the profile: the engine leaves these at -1.
        s.gpuFreqMHz = -1;
        s.gpuLoadPercent = -1;
        s.cpuTemperatureC = -1;
        s.gpuTemperatureC = -1;
        return s;
    }

    private SessionData roundTrip(Sample sample, StringBuilder csvOut) throws Exception {
        StringBuilder csv = new StringBuilder();
        SessionCsvFormatter.appendHeader(csv);
        SessionCsvFormatter.appendSample(csv, sample);
        csvOut.append(csv);
        File file = temp.newFile();
        try (FileWriter w = new FileWriter(file)) {
            w.write("SESSION INFO\nDevice,Test\nPERFORMANCE READINGS\n" + csv);
        }
        return SessionData.load(file);
    }

    @Test
    public void unsupportedMetricsAreBlankCellsNotZeros() throws Exception {
        StringBuilder csv = new StringBuilder();
        roundTrip(sampleWithoutGpuAndCpuTemps(), csv);
        String[] lines = csv.toString().split("\\n");
        String[] header = lines[0].split(",", -1);
        String[] row = lines[1].split(",", -1);
        assertEquals("row and header stay aligned", header.length, row.length);

        for (String name : new String[]{"GPU Frequency (MHz)", "GPU Load (%)",
                "CPU Temperature (°C)", "GPU Temperature (°C)"}) {
            int column = Arrays.asList(header).indexOf(name);
            assertTrue(name + " column is still exported for users who keep it checked", column >= 0);
            assertEquals(name + " is blank, not 0", "", row[column]);
        }
        int cpu0 = Arrays.asList(header).indexOf("CPU 0 (%)");
        assertEquals("20.0", row[cpu0]);
    }

    @Test
    public void analysisTreatsPrunedMetricsAsAbsentAndKeepsTheRest() throws Exception {
        SessionData data = roundTrip(sampleWithoutGpuAndCpuTemps(), new StringBuilder());
        assertNotNull(data);
        assertFalse(AnalysisMetricAvailability.hasAnySignedValues(data.gpuLoad));
        assertFalse(AnalysisMetricAvailability.hasAnySignedValues(data.gpuFreq));
        assertFalse(AnalysisMetricAvailability.hasAnySignedValues(data.cpuTemperature));
        assertFalse(AnalysisMetricAvailability.hasAnySignedValues(data.gpuTemperature));
        // Independent metrics are unaffected.
        assertTrue(AnalysisMetricAvailability.hasAnySignedValues(data.current));
        assertTrue(AnalysisMetricAvailability.hasAnySignedValues(data.temperature));
        assertTrue(AnalysisMetricAvailability.hasAnySignedValues(data.cpu.get(0)));
    }

    @Test
    public void prunedBatteryPathsStillExportAndroidSuppliedValues() throws Exception {
        // Power pruning only stops sysfs polling; BatteryManager keeps supplying values.
        Sample s = sampleWithoutGpuAndCpuTemps();
        SessionData data = roundTrip(s, new StringBuilder());
        assertEquals(800.0, data.current.get(0), 0.001);
        assertEquals(4.0, data.voltage.get(0), 0.001);
    }

    @Test
    public void historicalSessionsWithGpuDataAreNotAffectedByTheCurrentProfile() throws Exception {
        Sample s = sampleWithoutGpuAndCpuTemps();
        s.gpuFreqMHz = 900;
        s.gpuLoadPercent = 45;
        s.cpuTemperatureC = 50;
        s.gpuTemperatureC = 48;
        SessionData data = roundTrip(s, new StringBuilder());
        assertTrue(AnalysisMetricAvailability.hasAnySignedValues(data.gpuLoad));
        assertTrue(AnalysisMetricAvailability.hasAnySignedValues(data.gpuFreq));
        assertTrue(AnalysisMetricAvailability.hasAnySignedValues(data.cpuTemperature));
        assertTrue(AnalysisMetricAvailability.hasAnySignedValues(data.gpuTemperature));
    }

    @Test
    public void zeroGpuLoadIsExportedAsZeroBecauseItIsARealReading() throws Exception {
        Sample s = sampleWithoutGpuAndCpuTemps();
        s.gpuLoadPercent = 0;
        StringBuilder csv = new StringBuilder();
        roundTrip(s, csv);
        String[] lines = csv.toString().split("\\n");
        int column = Arrays.asList(lines[0].split(",", -1)).indexOf("GPU Load (%)");
        assertEquals("0.0", lines[1].split(",", -1)[column]);
    }
}
