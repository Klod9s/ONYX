package com.onyx.perfmonitor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import java.io.File;
import java.util.HashSet;
import java.util.Set;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class OverlaySessionRecorderInstrumentedTest {

    private Context context() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    private Set<String> sessionFiles() {
        Set<String> names = new HashSet<>();
        File[] files = context().getFilesDir().listFiles();
        if (files != null) {
            for (File file : files) {
                if (file.isFile() && file.getName().startsWith("session_")
                        && file.getName().endsWith(".csv")) {
                    names.add(file.getName());
                }
            }
        }
        return names;
    }

    @Test
    public void startAppendAndFinishSaveReadableSessionWithThermalColumns() {
        Set<String> before = sessionFiles();
        OverlaySessionRecorder recorder = new OverlaySessionRecorder(context());

        recorder.start();
        assertTrue(recorder.isRecording());

        Sample sample = new Sample();
        sample.app = "Game, \"Pro\"";
        sample.fps = 60;
        sample.battery = 81;
        sample.thermalStatus = ThermalStatusReader.MODERATE;
        sample.coolingDeviceActive = ThermalCoolingReader.ACTIVE;
        sample.timeMs = 987654321L;
        recorder.append(sample, "ROOT");
        assertEquals(987654321L, sample.timeMs);
        recorder.finish();

        assertFalse(recorder.isRecording());
        Set<String> after = sessionFiles();
        after.removeAll(before);
        assertEquals(1, after.size());

        File saved = new File(context().getFilesDir(), after.iterator().next());
        try {
            SessionData data = SessionData.load(saved);
            assertNotNull(data);
            assertEquals(1, data.times.size());
            assertEquals("ROOT", data.mode);
            assertEquals(60.0, data.fps.get(0), 0.0001);
            assertEquals((double) ThermalStatusReader.MODERATE,
                    data.thermalStatus.get(0), 0.0001);
            assertEquals((double) ThermalCoolingReader.ACTIVE,
                    data.coolingDeviceActive.get(0), 0.0001);
            assertTrue(data.fileName.endsWith(".csv"));
        } finally {
            saved.delete();
        }
    }

    @Test
    public void finishingWithoutSamplesDoesNotCreateSessionFile() {
        Set<String> before = sessionFiles();
        OverlaySessionRecorder recorder = new OverlaySessionRecorder(context());

        recorder.start();
        assertTrue(recorder.isRecording());
        recorder.append(null, "ANDROID");
        recorder.finish();
        recorder.finish();

        assertFalse(recorder.isRecording());
        Set<String> after = sessionFiles();
        after.removeAll(before);
        assertTrue(after.isEmpty());
    }

    @Test
    public void startingAgainResetsPreviousUnfinishedRecording() {
        Set<String> before = sessionFiles();
        OverlaySessionRecorder recorder = new OverlaySessionRecorder(context());

        recorder.start();
        Sample discarded = new Sample();
        discarded.app = "Discarded";
        discarded.fps = 10;
        recorder.append(discarded, "ANDROID");

        recorder.start();
        Sample retained = new Sample();
        retained.app = "Retained";
        retained.fps = 55;
        retained.thermalStatus = ThermalStatusReader.LIGHT;
        recorder.append(retained, "SHIZUKU");
        recorder.finish();

        Set<String> after = sessionFiles();
        after.removeAll(before);
        assertEquals(1, after.size());

        File saved = new File(context().getFilesDir(), after.iterator().next());
        try {
            SessionData data = SessionData.load(saved);
            assertNotNull(data);
            assertEquals(1, data.times.size());
            assertEquals(55.0, data.fps.get(0), 0.0001);
            assertEquals("SHIZUKU", data.mode);
            assertEquals((double) ThermalStatusReader.LIGHT,
                    data.thermalStatus.get(0), 0.0001);
        } finally {
            saved.delete();
        }
    }


    @Test
    public void sampleElapsedTimeUsesMonotonicClockWhenWallClockChanges() {
        Set<String> before = sessionFiles();
        Context context = context();
        OverlaySessionRecorder recorder = new OverlaySessionRecorder(context);
        android.content.SharedPreferences prefs = context.getSharedPreferences(
                "overlay_session_recorder", Context.MODE_PRIVATE);

        recorder.start();
        long startElapsed = prefs.getLong("start_elapsed_ms", -1);
        assertTrue("Recorder must capture a monotonic start time", startElapsed >= 0);

        // Simulate a large wall-clock adjustment after recording starts.
        prefs.edit().putLong("start_wall_ms", 0L).commit();

        Sample sample = new Sample();
        sample.app = "Clock adjustment";
        sample.fps = 60;
        recorder.append(sample, "ANDROID");
        recorder.finish();

        Set<String> after = sessionFiles();
        after.removeAll(before);
        assertEquals(1, after.size());

        File saved = new File(context.getFilesDir(), after.iterator().next());
        try {
            SessionData data = SessionData.load(saved);
            assertNotNull(data);
            assertEquals(1, data.times.size());
            assertTrue("Elapsed sample time must be non-negative",
                    data.times.get(0) >= 0);
            assertTrue("Elapsed sample time must not follow the current monotonic clock",
                    data.times.get(0) <= SystemClock.elapsedRealtime());
            assertTrue("Wall-clock time must not leak into elapsed sample time",
                    data.times.get(0) < 60_000);
        } finally {
            saved.delete();
        }
    }

    @Test
    public void appendingAfterFinishDoesNotReopenOrModifySavedSession() {
        Set<String> before = sessionFiles();
        OverlaySessionRecorder recorder = new OverlaySessionRecorder(context());

        recorder.start();
        Sample first = new Sample();
        first.app = "Before stop";
        first.fps = 60;
        recorder.append(first, "ANDROID");
        recorder.finish();

        Sample late = new Sample();
        late.app = "After stop";
        late.fps = 30;
        recorder.append(late, "ROOT");
        recorder.finish();

        assertFalse(recorder.isRecording());
        Set<String> after = sessionFiles();
        after.removeAll(before);
        assertEquals(1, after.size());

        File saved = new File(context().getFilesDir(), after.iterator().next());
        try {
            SessionData data = SessionData.load(saved);
            assertNotNull(data);
            assertEquals(1, data.times.size());
            assertEquals(60.0, data.fps.get(0), 0.0001);
            assertEquals("ANDROID", data.mode);
        } finally {
            saved.delete();
        }
    }
    @Test
    public void oldRecorderCannotFinalizeOrAppendToNewRecording() {
        Set<String> before = sessionFiles();
        OverlaySessionRecorder old = new OverlaySessionRecorder(context());
        OverlaySessionRecorder next = new OverlaySessionRecorder(context());
        try {
            assertTrue(old.start());
            assertFalse(next.start());
            assertTrue(old.isRecording());
            old.finish();
            assertTrue(next.start());
            assertFalse(old.isRecording());
            Sample sample = new Sample();
            sample.fps = 60;
            next.append(sample, "ROOT");
            assertFalse(old.finish());
            old.append(sample, "ANDROID");
            assertTrue(next.isRecording());
            assertTrue(next.finish());
            Set<String> after = sessionFiles();
            after.removeAll(before);
            assertEquals(1, after.size());
            File saved = new File(context().getFilesDir(), after.iterator().next());
            SessionData data = SessionData.load(saved);
            assertNotNull(data);
            assertEquals(1, data.times.size());
            assertEquals("ROOT", data.mode);
        } finally {
            old.finish();
            next.finish();
            Set<String> after = sessionFiles();
            after.removeAll(before);
            for (String name : after) new File(context().getFilesDir(), name).delete();
        }
    }
}
