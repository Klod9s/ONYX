package com.onyx.perfmonitor;

import android.content.Context;
import android.os.Build;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

@RunWith(AndroidJUnit4.class)
public class OptimizationLifecycleInstrumentedTest {
    private static Context context() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static Method method(Class<?> type, String name, Class<?>... args) throws Exception {
        Method m = type.getDeclaredMethod(name, args);
        m.setAccessible(true);
        return m;
    }

    @Test public void concurrentJavaSensorCacheEvictionAndClose() throws Exception {
        assumeTrue(Build.VERSION.SDK_INT >= 27);
        // Test the real Java fallback directly, even when JNI is available.
        Class<?> type = Class.forName("com.onyx.perfmonitor.ShizukuShellService$PersistentSysfsCache");
        Constructor<?> constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        Object cache = constructor.newInstance();
        Method read = method(type, "read", String.class, boolean.class, boolean.class);
        Method closeAll = method(type, "closeAll");
        Field openCount = field(type, "openCount");
        List<File> files = new ArrayList<>();
        ExecutorService workers = Executors.newFixedThreadPool(4);
        try {
            for (int i = 0; i < 80; i++) {
                File f = File.createTempFile("onyx-sensor-", ".txt", context().getCacheDir());
                files.add(f);
                try (FileOutputStream out = new FileOutputStream(f)) {
                    out.write((i + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
            List<Future<?>> results = new ArrayList<>();
            for (int worker = 0; worker < 4; worker++) {
                final int shift = worker;
                results.add(workers.submit(() -> {
                    for (int n = 0; n < 160; n++) {
                        int i = (n + shift * 19) % files.size();
                        assertEquals(Integer.toString(i), read.invoke(cache, files.get(i).getPath(), true, false));
                    }
                    return null;
                }));
            }
            for (Future<?> f : results) f.get(10, TimeUnit.SECONDS);
            assertTrue(openCount.getInt(cache) <= 64);
            assertTrue(openCount.getInt(cache) > 0);

            // Hold an actual descriptor reference over eviction/closeAll.
            String path = files.get(0).getPath();
            assertEquals("0", read.invoke(cache, path, true, false));
            Object entry = method(type, "acquire", String.class).invoke(cache, path);
            assertNotNull(entry);
            FileDescriptor fd = (FileDescriptor) field(entry.getClass(), "fd").get(entry);
            try {
                closeAll.invoke(cache);
                assertTrue("An in-flight reader must retain its descriptor", fd.valid());
                assertEquals(1, openCount.getInt(cache));
            } finally {
                method(type, "release", String.class, entry.getClass(), boolean.class)
                        .invoke(cache, path, entry, false);
            }
            assertFalse(fd.valid());
            assertEquals(0, openCount.getInt(cache));
        } finally {
            workers.shutdownNow();
            workers.awaitTermination(5, TimeUnit.SECONDS);
            closeAll.invoke(cache);
            for (File f : files) f.delete();
        }
    }

    @Test public void stopWhileDetectorStartIsBlockedCleansSupersededCapture() throws Exception {
        exerciseBlockedCapture(false);
    }

    @Test public void restartWhileDetectorStartIsBlockedPreservesNewEpoch() throws Exception {
        exerciseBlockedCapture(true);
    }

    private static void exerciseBlockedCapture(boolean restart) throws Exception {
        MonitoringEngine engine = new MonitoringEngine(context());
        Object detector = field(MonitoringEngine.class, "fpsDetector").get(engine);
        Field requested = field(MonitoringEngine.class, "frameCaptureRequested");
        Field detectorActive = field(detector.getClass(), "frameCaptureActive");
        Field detectorStart = field(detector.getClass(), "frameCaptureStartNs");
        Field engineStart = field(MonitoringEngine.class, "frameCaptureStartNs");
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch entered = new CountDownLatch(1);
        engine.beginFrameCapture();
        Thread sampler = new Thread(() -> {
            entered.countDown();
            try { engine.applyFrameCaptureForSample(true); }
            catch (Throwable t) { failure.set(t); }
        }, "capture-lifecycle-test");
        try {
            synchronized (detector) {
                sampler.start();
                assertTrue(entered.await(2, TimeUnit.SECONDS));
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
                while (sampler.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
                    Thread.sleep(1);
                }
                assertEquals(Thread.State.BLOCKED, sampler.getState());
                engine.endFrameCapture();
                if (restart) engine.beginFrameCapture();
            }
            sampler.join(3000);
            assertFalse("Sampling worker did not finish", sampler.isAlive());
            assertNull(failure.get());
            if (restart) {
                assertTrue("New capture request must not be cleared by old start", requested.getBoolean(engine));
                engine.applyFrameCaptureForSample(true);
                assertFalse(requested.getBoolean(engine));
                assertTrue(detectorActive.getBoolean(detector));
                assertEquals(engineStart.getLong(engine), detectorStart.getLong(detector));
            } else {
                assertFalse(requested.getBoolean(engine));
                assertFalse(detectorActive.getBoolean(detector));
            }
        } finally {
            sampler.join(3000);
            engine.endFrameCapture();
            engine.applyFrameCaptureForSample(false);
        }
    }
}
