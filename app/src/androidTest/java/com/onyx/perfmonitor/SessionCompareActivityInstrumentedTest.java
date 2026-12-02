package com.onyx.perfmonitor;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isSelected;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static org.hamcrest.Matchers.not;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.SystemClock;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import java.io.File;
import java.io.FileWriter;

import org.hamcrest.Matchers;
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

    @Test
    public void compareScreenLoadsAndDisplaysBothIndependentSessions() throws Exception {
        File sessionA = writeSession(
                "session_2026-11-30_10-00-00.csv", "ONYX Compare A", 60.0);
        File sessionB = writeSession(
                "session_2026-11-30_10-01-00.csv", "ONYX Compare B", 45.0);
        Activity activity = null;

        try {
            Intent intent = new Intent(context(), SessionCompareActivity.class);
            intent.putExtra("a", sessionA.getName());
            intent.putExtra("b", sessionB.getName());
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

            activity = InstrumentationRegistry.getInstrumentation()
                    .startActivitySync(intent);

            // Session parsing runs on the activity's background executor.
            SystemClock.sleep(400);
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();

            onView(withText("SESSION COMPARE")).check(matches(isDisplayed()));
            onView(withText(Matchers.containsString("ONYX Compare A")))
                    .check(matches(isDisplayed()));
            onView(withText(Matchers.containsString("ONYX Compare B")))
                    .check(matches(isDisplayed()));

            onView(withContentDescription("Charts")).check(matches(isSelected()));
            onView(withContentDescription("Stats")).check(matches(not(isSelected())));
            onView(withContentDescription("Adjust zoom")).check(matches(isDisplayed()));

            onView(withContentDescription("Stats")).perform(click());
            onView(withContentDescription("Stats")).check(matches(isSelected()));
            onView(withContentDescription("Charts")).check(matches(not(isSelected())));
            onView(withText("Avg FPS")).check(matches(isDisplayed()));
            onView(withContentDescription("Adjust zoom")).check(matches(not(isDisplayed())));
            onView(withText("LINK SCROLL")).check(matches(not(isDisplayed())));

            onView(withContentDescription("Charts")).perform(click());
            onView(withContentDescription("Charts")).check(matches(isSelected()));
            onView(withContentDescription("Stats")).check(matches(not(isSelected())));
            onView(withContentDescription("Adjust zoom")).check(matches(isDisplayed()));
            onView(withText("LINK SCROLL")).check(matches(isDisplayed()));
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
            onView(withText("Invalid session file.")).check(matches(isDisplayed()));
        } finally {
            InstrumentationRegistry.getInstrumentation()
                    .runOnMainSync(activity::finish);
        }
    }
}
