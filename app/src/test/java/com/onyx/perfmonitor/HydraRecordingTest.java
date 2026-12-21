package com.onyx.perfmonitor;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.os.Bundle;

import java.io.File;
import java.nio.file.Files;
import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.mockito.InOrder;
import org.mockito.MockedConstruction;
import org.mockito.MockedStatic;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class HydraRecordingTest {
    private static final String PEER = "com.hydra.kernelmanager";
    private static final String AUTHORITY = PEER + ".advisor";
    @Rule public TemporaryFolder files = new TemporaryFolder();

    @Test public void trustedProviderReceivesMatchingIdAndOriginalBoundaryTimes() {
        Context app = mock(Context.class);
        PackageManager manager = mock(PackageManager.class);
        ProviderInfo provider = mock(ProviderInfo.class);
        provider.packageName = PEER;
        ContentResolver resolver = mock(ContentResolver.class);
        Uri endpoint = mock(Uri.class);
        when(app.getApplicationContext()).thenReturn(app);
        when(app.getPackageName()).thenReturn("com.onyx.perfmonitor");
        when(app.getPackageManager()).thenReturn(manager);
        when(app.getContentResolver()).thenReturn(resolver);
        when(manager.resolveContentProvider(AUTHORITY, 0)).thenReturn(provider);
        when(manager.checkSignatures("com.onyx.perfmonitor", PEER)).thenReturn(PackageManager.SIGNATURE_MATCH);

        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        try (MockedStatic<Uri> uris = mockStatic(Uri.class);
             MockedConstruction<Bundle> data = mockConstruction(Bundle.class)) {
            AtomicLong clock = new AtomicLong(150L);
            uris.when(() -> Uri.parse("content://" + AUTHORITY)).thenReturn(endpoint);
            HydraRecording recording = new HydraRecording(app, queue::add, clock::get);
            String metadata = recording.metadata();
            String id = metadata.substring(metadata.indexOf(',') + 1).trim();
            assertEquals("Meta HYDRA recording," + UUID.fromString(id) + "\n", metadata);
            clock.set(4700L);
            recording.finish();
            clock.set(9000L);
            verifyNoInteractions(resolver);
            assertEquals(2, queue.size());
            queue.remove().run();
            queue.remove().run();
            assertEquals(2, data.constructed().size());
            Bundle start = data.constructed().get(0), stop = data.constructed().get(1);
            verify(start).putLong("elapsed", 150L);
            verify(stop).putLong("elapsed", 4700L);
            InOrder order = inOrder(resolver);
            order.verify(resolver).call(endpoint, "start", id, start);
            order.verify(resolver).call(endpoint, "stop", id, stop);
            verifyNoMoreInteractions(resolver);
            verify(manager, times(2)).checkSignatures("com.onyx.perfmonitor", PEER);
        }
    }

    @Test public void missingWrongOrUntrustedCompanionNeverGetsSessionData() {
        Context app = mock(Context.class);
        PackageManager manager = mock(PackageManager.class);
        ProviderInfo provider = mock(ProviderInfo.class);
        when(app.getApplicationContext()).thenReturn(app);
        when(app.getPackageManager()).thenReturn(manager);
        when(manager.resolveContentProvider(AUTHORITY, 0)).thenReturn(null, provider, provider);
        try (MockedStatic<CompanionTrust> trust = mockStatic(CompanionTrust.class)) {
            provider.packageName = "com.other.app";
            HydraRecording first = new HydraRecording(app, Runnable::run, () -> 1L);
            first.finish();
            provider.packageName = PEER;
            HydraRecording second = new HydraRecording(app, Runnable::run, () -> 1L);
            assertNotEquals(first.metadata(), second.metadata());
            trust.verify(() -> CompanionTrust.trusted(app, PEER));
            verify(app, never()).getContentResolver();
        }
    }

    private void preferences(Context context) {
        SharedPreferences prefs = mock(SharedPreferences.class);
        when(context.getSharedPreferences(anyString(), anyInt())).thenReturn(prefs);
        when(prefs.edit()).thenReturn(mock(SharedPreferences.Editor.class, RETURNS_SELF));
    }

    @Test public void restartingOverlayClosesOldIdAndOnlyOwnerCanStop() {
        Context context = mock(Context.class);
        when(context.getApplicationContext()).thenReturn(context);
        when(context.getFilesDir()).thenReturn(files.getRoot());
        preferences(context);
        try (MockedStatic<SessionMetadata> metadata = mockStatic(SessionMetadata.class);
             MockedConstruction<HydraRecording> signals = mockConstruction(HydraRecording.class)) {
            metadata.when(() -> SessionMetadata.capture(context)).thenReturn("");
            OverlaySessionRecorder owner = new OverlaySessionRecorder(context, () -> 1L);
            OverlaySessionRecorder other = new OverlaySessionRecorder(context, () -> 1L);
            try {
                assertTrue(owner.start());
                assertFalse(other.start());
                assertFalse(other.finish());
                assertEquals(1, signals.constructed().size());
                HydraRecording first = signals.constructed().get(0);
                verify(first, never()).finish();
                assertTrue(owner.start());
                verify(first).finish();
                assertEquals(2, signals.constructed().size());
                HydraRecording second = signals.constructed().get(1);
                assertFalse(owner.finish()); // no rows to save
                assertFalse(owner.finish());
                verify(second).finish();
                verifyNoMoreInteractions(first, second);
            } finally {
                if (owner.ownsRows()) owner.finish();
                if (other.ownsRows()) other.finish();
            }
        }
    }

    private static void initialize(MainActivity app, String field, Object value) throws Exception {
        Field f = MainActivity.class.getDeclaredField(field);
        f.setAccessible(true);
        f.set(app, value);
    }

    @Test public void appStartAndStopShareMetadataAndIgnoreDuplicateActions() throws Exception {
        MainActivity app = mock(MainActivity.class);
        when(app.getPrefs()).thenReturn(mock(SharedPreferences.class));
        preferences(app);
        when(app.isFinishing()).thenReturn(true); // skip view updates on the host JVM
        app.monitoringEngine = mock(MonitoringEngine.class);
        initialize(app, "samples", new ArrayList<Sample>());
        initialize(app, "csv", new StringBuilder());
        initialize(app, "sessionAccessModes", new SessionAccessModes());
        try (MockedStatic<SessionMetadata> metadata = mockStatic(SessionMetadata.class);
             MockedConstruction<HydraRecording> signals = mockConstruction(HydraRecording.class,
                     (recording, info) -> when(recording.metadata()).thenReturn("Meta HYDRA recording,123\n"))) {
            metadata.when(() -> SessionMetadata.capture(app)).thenReturn("Meta ONYX version,1\n");
            SessionController controller = new SessionController(app);
            controller.startSession();
            controller.startSession();
            assertEquals("Meta ONYX version,1\nMeta HYDRA recording,123\n", app.sessionMetadata);
            assertEquals(1, signals.constructed().size());
            HydraRecording recording = signals.constructed().get(0);
            verify(recording, never()).finish();
            controller.stopSession();
            verify(recording).finish();
            controller.stopSession();
            controller.finishHydra();
            verify(recording, times(1)).finish();
        }
    }

    @Test public void savedOverlaySessionKeepsHydraIdAndOnlyMeasuredFrames() throws Exception {
        Context context = mock(Context.class);
        when(context.getApplicationContext()).thenReturn(context);
        when(context.getFilesDir()).thenReturn(files.getRoot());
        preferences(context);
        SharedPreferences prefs = context.getSharedPreferences("overlay_session_recorder", 0);
        when(prefs.getBoolean("recording", false)).thenReturn(true);
        when(prefs.getString("advanced_metadata", "")).thenReturn("");
        AtomicLong clock = new AtomicLong(1000L);
        String id = "Meta HYDRA recording," + UUID.randomUUID() + "\n";
        try (MockedStatic<SessionMetadata> metadata = mockStatic(SessionMetadata.class);
             MockedConstruction<HydraRecording> signals = mockConstruction(HydraRecording.class,
                     (recording, info) -> when(recording.metadata()).thenReturn(id))) {
            metadata.when(() -> SessionMetadata.capture(context)).thenReturn("");
            OverlaySessionRecorder recorder = new OverlaySessionRecorder(context, clock::get);
            try {
                assertTrue(recorder.start());
                Sample sample = new Sample();
                sample.app = "com.example.reader";
                MonitoringEngine.applyLiveFps(sample, new FpsDetector.Result(120, GfxInfoFallback.SOURCE, false));
                assertTrue(recorder.append(sample, "ROOT", MetricMask.ALL));
                clock.addAndGet(1000);
                MonitoringEngine.applyLiveFps(sample, new FpsDetector.Result(90, "SF Counter", false));
                assertTrue(recorder.append(sample, "ROOT", MetricMask.ALL));
                assertTrue(recorder.finish());
            } finally {
                if (recorder.ownsRows()) recorder.finish();
            }
            assertEquals(1, signals.constructed().size());
            verify(signals.constructed().get(0)).finish();
            File[] saved = files.getRoot().listFiles((dir, name) -> name.endsWith(".csv"));
            assertNotNull(saved);
            assertEquals(1, saved.length);
            String csv = Files.readString(saved[0].toPath());
            assertTrue(csv.contains(id));
            assertFalse(csv.contains(GfxInfoFallback.SOURCE));
            SessionData session = SessionData.load(saved[0]);
            assertEquals(2, session.fps.size());
            assertEquals(-1, session.fps.get(0), 0);
            assertEquals(90, session.fps.get(1), 0);
        }
    }
}
