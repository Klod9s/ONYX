package com.onyx.perfmonitor;

import android.content.SharedPreferences;
import java.io.ByteArrayOutputStream;
import java.io.OutputStreamWriter;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
import static org.junit.Assert.*;

public class RecordingBufferTest {
    private static SharedPreferences preferences(Map<String, Boolean> values) {
        return (SharedPreferences) Proxy.newProxyInstance(
                SharedPreferences.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class}, (proxy, method, args) -> {
                    if ("contains".equals(method.getName())) return values.containsKey(args[0]);
                    if ("getBoolean".equals(method.getName())) {
                        Boolean v = values.get(args[0]);
                        return v != null ? v : args[1];
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test public void reusableSampleDoesNotLeakDisabledMetricsOrOldIntervals() {
        Map<String, Boolean> values = new HashMap<>();
        SharedPreferences prefs = preferences(values);
        Sample source = new Sample();
        Sample target = new Sample();
        source.app = "Game";
        source.fps = 120;
        source.fpsSource = "BLAST";
        source.averageFrameTimeMs = 8.3;
        source.frameTimeStdDevMs = 1.2;
        source.stutterCount = 3;
        source.frameRefreshPeriodMs = 8.333333;
        source.droppedFrameGaps = 2;
        source.frameIntervalsMs.addAll(Arrays.asList(8.0, 9.0));
        source.cpu = new double[]{10, 20, 30};
        source.cpuFreqMHz = new double[]{100, 200, 300};
        source.battery = 80;
        source.currentMa = 300;
        source.voltage = 4;
        source.power = -1;
        source.powerValid = true;
        source.temperatureC = 32;
        source.secondsPerPercent = 20;
        source.cpuTemperatureC = 55;
        source.gpuTemperatureC = 50;
        source.gpuFreqMHz = 600;
        source.gpuLoadPercent = 70;
        source.ramUsagePercent = 60;
        source.thermalStatus = 2;
        source.coolingDeviceActive = 1;
        SessionDataPreferences.copyForSession(source, prefs, true, target);
        assertEquals(120, target.fps, 0);
        assertTrue(target.hasPower());
        assertEquals(source.frameIntervalsMs, target.frameIntervalsMs);
        assertNotSame(source.frameIntervalsMs, target.frameIntervalsMs);
        assertNotSame(source.cpu, target.cpu);
        assertArrayEquals(source.cpuFreqMHz, target.cpuFreqMHz, 0);
        double[] firstCpu = target.cpu;
        source.frameIntervalsMs.clear();
        source.frameIntervalsMs.add(16.0);
        SessionDataPreferences.copyForSession(source, prefs, true, target);
        assertSame(firstCpu, target.cpu);
        assertEquals(Arrays.asList(16.0), target.frameIntervalsMs);

        for (String key : Arrays.asList(SessionDataPreferences.FPS, SessionDataPreferences.FRAME_PACING,
                SessionDataPreferences.BATTERY, SessionDataPreferences.CPU,
                SessionDataPreferences.GPU, SessionDataPreferences.RAM)) values.put(key, false);
        SessionDataPreferences.copyForSession(source, prefs, false, target);
        assertEquals(-1, target.fps, 0);
        assertEquals("", target.fpsSource);
        assertEquals(-1, target.averageFrameTimeMs, 0);
        assertEquals(-1, target.frameTimeStdDevMs, 0);
        assertEquals(-1, target.stutterCount);
        assertEquals(-1, target.frameRefreshPeriodMs, 0);
        assertEquals(0, target.droppedFrameGaps);
        assertTrue(target.frameIntervalsMs.isEmpty());
        assertEquals(-1, target.battery);
        assertEquals(-1, target.currentMa, 0);
        assertEquals(-1, target.voltage, 0);
        assertEquals(-1, target.power, 0);
        assertFalse(target.hasPower());
        assertEquals(-1, target.temperatureC, 0);
        assertEquals(-1, target.secondsPerPercent, 0);
        assertEquals(-1, target.cpuTemperatureC, 0);
        assertEquals(-1, target.gpuTemperatureC, 0);
        assertEquals(-1, target.gpuFreqMHz, 0);
        assertEquals(-1, target.gpuLoadPercent, 0);
        assertEquals(-1, target.ramUsagePercent, 0);
        assertEquals(CpuTopology.MAX_CORES, target.cpu.length);
        for (double v : target.cpu) assertEquals(-1, v, 0);
        for (double v : target.cpuFreqMHz) assertEquals(-1, v, 0);
        assertEquals(ThermalStatusReader.UNAVAILABLE, target.thermalStatus);
        assertEquals(ThermalCoolingReader.UNAVAILABLE, target.coolingDeviceActive);
        assertEquals(120, source.fps, 0);
        assertEquals(Arrays.asList(16.0), source.frameIntervalsMs);
        assertEquals(10, source.cpu[0], 0);

        values.clear();
        SessionDataPreferences.copyForSession(source, prefs, true, target);
        assertEquals(120, target.fps, 0);
        assertArrayEquals(source.cpu, target.cpu, 0);
        assertEquals(source.frameIntervalsMs, target.frameIntervalsMs);
        assertEquals(2, target.thermalStatus);
    }

    @Test public void writerPreservesUtf8EscapingAndDoesNotAppendStaleCharacters() throws Exception {
        Sample sample = new Sample();
        sample.timeMs = 1234;
        sample.app = "遊戲 \"A\" 🎮";
        sample.fps = 120;
        sample.fpsSource = "BLAST";
        sample.frameIntervalsMs.addAll(Arrays.asList(8.333, 16.667));
        StringBuilder row = new StringBuilder();
        OverlaySessionRecorder.appendRow(row, sample);
        String first = row.toString();
        assertTrue(first.startsWith("00:01,1234,\"遊戲 \"\"A\"\" 🎮\",120.0,"));
        assertTrue(first.contains(",BLAST,\"8.333;16.667\","));

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        OutputStreamWriter writer = new OutputStreamWriter(bytes, StandardCharsets.UTF_8);
        char[] buffer = OverlaySessionRecorder.writeBufferedRow(writer, row, new char[8]);
        assertTrue(buffer.length >= row.length());
        sample.app = null;
        sample.frameIntervalsMs.clear();
        OverlaySessionRecorder.appendRow(row, sample);
        String second = row.toString();
        assertTrue(second.startsWith("00:01,1234,\"Unknown\",120.0,"));
        assertTrue(second.contains(",BLAST,\"\","));
        assertSame(buffer, OverlaySessionRecorder.writeBufferedRow(writer, row, buffer));
        writer.flush();
        assertArrayEquals((first + second).getBytes(StandardCharsets.UTF_8), bytes.toByteArray());
        writer.close();
    }
}
