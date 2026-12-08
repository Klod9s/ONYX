package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;
import java.util.Arrays;
import java.util.Collections;

public class RecordingEfficiencyTest {
    @Test public void synchronousOverlayWriterPreservesFrameColumnWithoutCopy() {
        Sample source = new Sample();
        source.app = "com.example.game";
        source.fps = 60;
        source.frameIntervalsMs.addAll(Arrays.asList(16.5, 17.0, 16.7));
        source.droppedFrameGaps = 2;
        MetricMask collection = new MetricMask(MetricMask.FPS | MetricMask.FRAME_PACING);
        Sample copied = new Sample();
        SessionDataPreferences.copyForSession(source, collection, copied, true);
        Sample direct = new Sample();
        SessionDataPreferences.copyForSession(source, collection, direct, false);
        assertTrue(direct.frameIntervalsMs.isEmpty());
        assertEquals(2, direct.droppedFrameGaps);
        StringBuilder expected = new StringBuilder();
        StringBuilder actual = new StringBuilder();
        OverlaySessionRecorder.appendRow(expected, copied);
        OverlaySessionRecorder.appendRow(actual, direct, source.frameIntervalsMs);
        assertEquals(expected.toString(), actual.toString());
        assertEquals(3, source.frameIntervalsMs.size());
        assertNotSame(source.frameIntervalsMs, copied.frameIntervalsMs);
    }

    @Test public void disabledFrameCaptureProducesSameEmptyColumn() {
        Sample source = new Sample();
        source.frameIntervalsMs.add(16.5);
        source.droppedFrameGaps = 4;
        Sample filtered = new Sample();
        MetricMask collection = new MetricMask(MetricMask.FPS);
        SessionDataPreferences.copyForSession(source, collection, filtered, false);
        StringBuilder expected = new StringBuilder();
        StringBuilder actual = new StringBuilder();
        OverlaySessionRecorder.appendRow(expected, filtered);
        OverlaySessionRecorder.appendRow(actual, filtered, Collections.emptyList());
        assertEquals(expected.toString(), actual.toString());
        assertEquals(0, filtered.droppedFrameGaps);
        assertEquals(1, source.frameIntervalsMs.size());
    }

    @Test public void collectionMaskDoesNotExpandPowerOrBatteryColumns() {
        Sample source = new Sample();
        source.power = 1.5;
        source.powerValid = true;
        source.currentMa = -400;
        source.voltage = 3.75;
        source.battery = 80;
        source.secondsPerPercent = 12;
        Sample filtered = new Sample();
        SessionDataPreferences.copyForSession(source,
                new MetricMask(MetricMask.BATTERY_POWER | MetricMask.BATTERY_DRAIN), filtered, true);
        assertEquals(1.5, filtered.power, 0);
        assertTrue(filtered.powerValid);
        assertEquals(-1, filtered.currentMa, 0);
        assertEquals(-1, filtered.voltage, 0);
        assertEquals(-1, filtered.battery);
        assertEquals(12, filtered.secondsPerPercent, 0);
    }

    @Test public void duplicateThermalPathReadOncePerAcquisition() {
        String path = "/sys/class/thermal/thermal_zone0/temp";
        ProfiledReadSpec.Spec spec = ProfiledReadSpec.parse("CT:" + path + ";ST:" + path + ";GT:" + path);
        int[] reads = {0};
        ProfiledMetricsReader.Files files = new ProfiledMetricsReader.Files() {
            public String firstLine(String p) {
                assertEquals(path, p);
                return Integer.toString(45000 + ++reads[0] * 1000);
            }
            public String whole(String p) { throw new AssertionError(p); }
        };
        String first = ProfiledMetricsReader.read(spec, files, 8);
        assertEquals(1, reads[0]);
        assertTrue(first.contains("CPU 46000 " + path));
        assertTrue(first.contains("GPU 46000 " + path));
        assertTrue(first.contains("SOC 46000 " + path));
        String second = ProfiledMetricsReader.read(spec, files, 8);
        assertEquals(2, reads[0]);
        assertTrue(second.contains("CPU 47000 " + path));
        assertTrue(second.contains("SOC 47000 " + path));
    }
}
