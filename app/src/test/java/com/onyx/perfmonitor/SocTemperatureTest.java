package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class SocTemperatureTest {
    @Test public void explicitNamesNeverTreatBatteryStateOfChargeAsTemperature() {
        assertEquals("SOC", SensorCandidateRegistry.classifyZone("soc_thermal"));
        assertEquals("SOC", SensorCandidateRegistry.classifyZone("mtktsAP"));
        assertEquals("", SensorCandidateRegistry.classifyZone("soc"));
        assertEquals("", SensorCandidateRegistry.classifyZone("soc-step"));
        assertEquals("", SensorCandidateRegistry.classifyZone("battery_soc_temp"));
    }
    @Test public void dedicatedSensorIsIndependentOfCpuAndGpu() {
        Sample s = new Sample();
        MonitoringEngine.parseThermalTemperatures("SOC 58000\nCPU 62000\nGPU 54000\nSOC 990\n", s);
        assertEquals(58, s.socTemperatureC, 0.001);
        assertEquals(62, s.cpuTemperatureC, 0.001);
        assertEquals(54, s.gpuTemperatureC, 0.001);
        assertFalse(s.socTemperatureEstimated);
    }
    @Test public void socOnlyMaskRequestsFallbackSensorsButDoesNotPublishThem() {
        MetricMask m = new MetricMask(MetricMask.SOC_TEMP);
        assertTrue(m.needsCpuTemp());
        assertTrue(m.needsGpuTemp());
        assertTrue(m.needsThermalSysfs());
        Sample s = new Sample();
        s.cpuTemperatureC = 60; s.gpuTemperatureC = 50;
        s.socTemperatureC = 60; s.socTemperatureEstimated = true;
        MonitoringEngine.applyMask(s, m);
        assertEquals(-1, s.cpuTemperatureC, 0);
        assertEquals(-1, s.gpuTemperatureC, 0);
        assertEquals(60, s.socTemperatureC, 0);
        assertTrue(s.socTemperatureEstimated);
    }
    @Test public void customElementDoesNotChangeLegacyIds() {
        CustomOverlayLayout l = new CustomOverlayLayout(0);
        for (CustomOverlayLayout.Element e : l.elements) e.enabled = false;
        l.addElement(CustomOverlayLayout.SOC_TEMP);
        assertEquals(51, CustomOverlayLayout.SOC_TEMP);
        assertEquals(MetricMask.SOC_TEMP, l.maskBits());
        assertEquals(20, CustomOverlayLayout.readingIndex(CustomOverlayLayout.SOC_TEMP));
    }
}
