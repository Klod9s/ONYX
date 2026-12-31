package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.Map;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isPlatformPopup;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.CoreMatchers.not;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class PollingSettingsInstrumentedTest {
    @Test public void onyx() { exercise(AppUiStyle.ONYX, false); }
    @Test public void material() { exercise(AppUiStyle.MATERIAL, false); }
    @Test public void minimalDark() { exercise(AppUiStyle.MINIMAL, false); }
    @Test public void minimalLight() { exercise(AppUiStyle.MINIMAL, true); }

    private static void open(String description) {
        onView(withContentDescription(description)).perform(scrollTo(), click());
    }

    private static void choose(String description) {
        onView(withContentDescription(description)).inRoot(isPlatformPopup()).perform(click());
    }

    private static void exercise(String style, boolean light) {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        SharedPreferences prefs = context.getSharedPreferences("app_settings", 0);
        Map<String, ?> before = prefs.getAll();
        prefs.edit().putString(AppUiStyle.PREF, style).putBoolean(AppUiStyle.MINIMAL_LIGHT, light)
                .putBoolean("settings_group_open_polling", true).putBoolean("settings_group_open_overlay", true)
                .putBoolean(OverlayPolling.ENABLED, true).putInt(OverlayPolling.INTERVAL, 500)
                .putInt(OverlayPolling.METRICS, 0).apply();
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            scenario.onActivity(activity -> {
                assertEquals(style, activity.activeUiStyle());
                assertEquals(light, activity.isMinimalLightUi());
                activity.showTab(2);
            });
            open("Overlay Style: Classic");
            choose("Classic, selected");
            open("Polling rate: 500 ms");
            onView(withContentDescription("500 ms, selected")).inRoot(isPlatformPopup())
                    .check(matches(isSelected()));
            choose("250 ms");
            assertEquals(250, prefs.getInt(OverlayPolling.INTERVAL, 0));
            open("Apply to: None selected");
            choose("CPU load");
            choose("RAM usage");
            choose("CPU load, selected");
            choose("FPS & frametime");
            onView(withContentDescription("RAM usage, selected")).inRoot(isPlatformPopup())
                    .check(matches(isSelected()));
            pressBack();
            int selected = MetricMask.RAM | MetricMask.FPS;
            assertEquals(selected, prefs.getInt(OverlayPolling.METRICS, 0));
            String heading = AppUiStyle.MATERIAL.equals(style)
                    ? "Sampling & refresh rate" : "SAMPLING & REFRESH RATE";
            onView(withText(heading)).perform(scrollTo(), click());
            onView(withText("250 ms · 2 metrics")).check(matches(isDisplayed()));
            onView(withText(heading)).perform(click());
            open("Polling rate: 250 ms");
            choose("Default");
            onView(withText("Apply to")).check(matches(not(isDisplayed())));
            assertFalse(prefs.getBoolean(OverlayPolling.ENABLED, true));
            assertEquals(selected, prefs.getInt(OverlayPolling.METRICS, 0));
            open("Polling rate: Default");
            choose("1 s");
            open("Apply to: 2 selected");
            choose("CPU frequency");
            choose("GPU frequency");
            choose("GPU load");
            choose("CPU load");
            pressBack();
            assertEquals(OverlayPolling.ALLOWED, prefs.getInt(OverlayPolling.METRICS, 0));
            onView(withContentDescription("Apply to: All metrics")).perform(scrollTo()).check(matches(isDisplayed()));
            open("Polling rate: 1 s");
            choose("2 s");
            assertTrue(prefs.getBoolean(OverlayPolling.ENABLED, false));
            assertEquals(2000, prefs.getInt(OverlayPolling.INTERVAL, 0));
            scenario.recreate();
            scenario.onActivity(activity -> activity.showTab(2));
            open("Polling rate: 2 s");
            choose("Default");
        } finally {
            SharedPreferences.Editor restore = prefs.edit();
            for (String key : new String[]{AppUiStyle.PREF, AppUiStyle.MINIMAL_LIGHT,
                    "settings_group_open_polling", "settings_group_open_overlay",
                    OverlayPolling.ENABLED, OverlayPolling.INTERVAL, OverlayPolling.METRICS}) {
                Object value = before.get(key);
                if (value instanceof Integer) restore.putInt(key, (Integer) value);
                else if (value instanceof Boolean) restore.putBoolean(key, (Boolean) value);
                else restore.putString(key, (String) value);
            }
            restore.apply();
        }
    }
}
