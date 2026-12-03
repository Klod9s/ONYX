package com.onyx.perfmonitor;
import org.junit.Test;
import static org.junit.Assert.*;

public class GpuFrequencyTest {
    @Test public void knownUnitsAndVendorExceptions() {
        assertEquals(800, GpuFrequency.mhz("800000000", StockSensorExtras.KGSL_GPUCLK), 0);
        assertEquals(800, GpuFrequency.mhz("800", StockSensorExtras.KGSL_CLOCKMHZ), 0);
        assertEquals(800, GpuFrequency.mhz("800", StockSensorExtras.EXYNOS_CLOCK), 0);
        assertEquals(800, GpuFrequency.mhz("800000000", GpuFrequency.MALI), 0);
        assertEquals(800, GpuFrequency.mhz("800000000", GpuFrequency.XCLIPSE), 0);
        assertEquals(800, GpuFrequency.mhz("800000", GpuFrequency.POWERVR), 0);
        assertEquals(800, GpuFrequency.mhz("800000000", GpuFrequency.TEGRA), 0);
        assertEquals(800, GpuFrequency.mhz("800000000", GpuFrequency.OMAP), 0);
    }
    @Test public void mediaTekFormats() {
        assertEquals(800, GpuFrequency.mhz("[GPU   OPP] Freq: 900000\n[GPU   REALOPP] OutFreq: 800000", GpuFrequency.MTK_STATUS), 0);
        assertEquals(900, GpuFrequency.mhz("[GPU   OPP] Freq: 900000", GpuFrequency.MTK_STATUS), 0);
        assertEquals(800, GpuFrequency.mhz("g_cur_opp_freq = 800000", GpuFrequency.MTK_LEGACY), 0);
        assertEquals(338, GpuFrequency.mhz("338000,0,338000,75000,666666666,1", GpuFrequency.MTK_THERMAL), 0);
        assertEquals(800, GpuFrequency.mhz("3 800000", StockSensorExtras.MTK_FREQ), 0);
        assertEquals(800, GpuFrequency.mhz("800000000", StockSensorExtras.MTK_FREQ), 0);
        assertEquals(-1, GpuFrequency.mhz("voltage: 800000", GpuFrequency.MTK_STATUS), 0);
    }
    @Test public void unknownAndInvalidValuesStayUnavailable() {
        assertEquals(-1, GpuFrequency.mhz("800000", "/sys/class/devfreq/gpu/cur_freq"), 0);
        assertEquals(-1, GpuFrequency.mhz("800", "/sys/unknown/clock"), 0);
        assertEquals(-1, GpuFrequency.mhz("0", GpuFrequency.MALI), 0);
        assertTrue(ProbePaths.isSafe(GpuFrequency.MTK_STATUS));
        assertFalse(ProbePaths.isSafe("/proc/gpufreqv2/other"));
        assertFalse(ProbePaths.isSafe("/proc/self/mem"));
        assertEquals(800, MonitoringEngine.parseGpuFrequencyMHz("800000\n" + GpuFrequency.MTK_STATUS, GpuFrequency.MTK_STATUS), 0);
    }
}
