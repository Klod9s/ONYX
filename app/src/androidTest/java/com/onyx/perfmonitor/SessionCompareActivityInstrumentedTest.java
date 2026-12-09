package com.onyx.perfmonitor;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.util.function.Predicate;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import java.io.File;
import java.io.FileWriter;

import org.junit.Test;
import org.junit.runner.RunWith;

/** Instrumented coverage for loading two independent sessions in the compare screen. */
@RunWith(AndroidJUnit4.class)
public class SessionCompareActivityInstrumentedTest {

    private Context context() {
        return InstrumentationRegistry.getInstrumentation().getTargetContext();
    }

    private File writeSession(String filename, String device, double fps) throws Exception {
        File file = new File(context().getFilesDir(), filename);
        if (!file.createNewFile()) throw new java.io.IOException("Test session already exists");
        Sample sample = new Sample();
        sample.timeMs = 1_000;
        sample.app = "Comparison test";
        sample.fps = fps;
        sample.currentMa = 500;
        sample.voltage = 4.0;
        sample.power = 2.0;
        sample.battery = 80;

        StringBuilder readings = new StringBuilder();
        SessionCsvFormatter.appendHeader(readings);
        SessionCsvFormatter.appendSample(readings, sample);

        try (FileWriter writer = new FileWriter(file)) {
            writer.write("SESSION INFO\n");
            writer.write("Device," + device + "\n");
            writer.write("Android,16\n");
            writer.write("Mode,ROOT\n");
            writer.write("PERFORMANCE READINGS\n");
            writer.write(readings.toString());
        }
        return file;
    }

    // Espresso's input-controller reflection is incompatible with Android 17.
    // Exercise actual Activity views and click listeners on the main thread instead.
    private static View find(View root, Predicate<View> predicate) {
        if (predicate.test(root)) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = find(group.getChildAt(i), predicate);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static View requireView(Activity activity, Predicate<View> predicate, String label) {
        View view = find(activity.getWindow().getDecorView(), predicate);
        assertNotNull("Missing view: " + label, view);
        return view;
    }

    private static Predicate<View> description(String label) {
        return v -> label.contentEquals(v.getContentDescription() == null ? "" : v.getContentDescription());
    }

    private static Predicate<View> textContaining(String label) {
        return v -> v instanceof TextView && ((TextView) v).getText().toString().contains(label);
    }

    private static void onMain(Runnable task) {
        // Propagate assertion failures back to the test thread.
        java.util.concurrent.atomic.AtomicReference<Throwable> failure = new java.util.concurrent.atomic.AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try { task.run(); } catch (Throwable t) { failure.set(t); }
        });
        if (failure.get() != null) throw new AssertionError("UI assertion failed", failure.get());
    }

    private static void waitForComparison(Activity activity) {
        long deadline = SystemClock.uptimeMillis() + 10000;
        java.util.concurrent.atomic.AtomicBoolean ready = new java.util.concurrent.atomic.AtomicBoolean();
        do {
            onMain(() -> ready.set(find(activity.getWindow().getDecorView(), description("Charts")) != null));
            if (ready.get()) return;
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Comparison did not load");
    }

    @Test
    public void compareScreenLoadsAndDisplaysBothIndependentSessions() throws Exception {
        String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", java.util.Locale.US)
                .format(new java.util.Date());
        int suffix = new java.util.Random().nextInt(900000) + 100000;
        File sessionA = writeSession(
                "session_" + stamp + "-" + suffix + ".csv", "ONYX Compare A", 60.0);
        File sessionB = writeSession(
                "session_" + stamp + "-" + (suffix - 1) + ".csv", "ONYX Compare B", 45.0);
        Activity activity = null;

        try {
            Intent intent = new Intent(context(), SessionCompareActivity.class);
            intent.putExtra("a", sessionA.getName());
            intent.putExtra("b", sessionB.getName());
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

            activity = InstrumentationRegistry.getInstrumentation()
                    .startActivitySync(intent);

            Activity launched = activity;
            waitForComparison(launched);
            onMain(() -> {
                assertTrue(requireView(launched, description("Back"), "Back").isShown());
                assertTrue(requireView(launched, textContaining("ONYX Compare A"), "Session A").isShown());
                assertTrue(requireView(launched, textContaining("ONYX Compare B"), "Session B").isShown());

                View charts = requireView(launched, description("Charts"), "Charts");
                View stats = requireView(launched, description("Stats"), "Stats");
                View zoom = requireView(launched, description("Adjust zoom"), "Zoom");
                View link = requireView(launched, v -> v instanceof TextView &&
                        java.util.Arrays.asList("LINK SCROLL", "Link scroll", "Linked", "Link")
                                .contains(((TextView) v).getText().toString()), "Link scroll");
                assertTrue(charts.isSelected());
                assertFalse(stats.isSelected());
                assertTrue(zoom.isShown());
                assertTrue(link.isShown());

                assertTrue(stats.performClick());
                assertTrue(stats.isSelected());
                assertFalse(charts.isSelected());
                assertTrue(requireView(launched, textContaining("Avg FPS"), "Avg FPS").isShown());
                assertFalse(zoom.isShown());
                assertFalse(link.isShown());

                assertTrue(charts.performClick());
                assertTrue(charts.isSelected());
                assertFalse(stats.isSelected());
                assertTrue(zoom.isShown());
                assertTrue(link.isShown());
            });
        } finally {
            if (activity != null) {
                Activity launched = activity;
                InstrumentationRegistry.getInstrumentation()
                        .runOnMainSync(launched::finish);
            }
            sessionA.delete();
            sessionB.delete();
        }
    }

    @Test
    public void compareScreenRejectsUnsafeSessionNames() {
        Intent intent = new Intent(context(), SessionCompareActivity.class);
        intent.putExtra("a", "../outside.csv");
        intent.putExtra("b", "session_2026-11-30_10-01-00.csv");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        Activity activity = InstrumentationRegistry.getInstrumentation()
                .startActivitySync(intent);
        try {
            onMain(() -> assertTrue(requireView(activity, textContaining("Invalid session file."),
                    "Invalid session file").isShown()));
        } finally {
            InstrumentationRegistry.getInstrumentation()
                    .runOnMainSync(activity::finish);
        }
    }
}
