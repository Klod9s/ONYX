package com.onyx.perfmonitor;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ChartNavigationInstrumentedTest {
    private static void touch(View view, int action, float... xs) {
        MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[xs.length];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[xs.length];
        for (int i = 0; i < xs.length; i++) {
            props[i] = new MotionEvent.PointerProperties();
            props[i].id = i;
            props[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = xs[i];
            coords[i].y = 160;
        }
        MotionEvent event = MotionEvent.obtain(0, 100, action, xs.length, props, coords,
                0, 0, 1, 1, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { assertTrue(view.onTouchEvent(event)); } finally { event.recycle(); }
    }

    @Test public void handMatchesHeaderTheme() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
            android.content.SharedPreferences prefs = c.getSharedPreferences("app_settings", 0);
            String style = prefs.getString(AppUiStyle.PREF, null);
            boolean hasLight = prefs.contains(AppUiStyle.MINIMAL_LIGHT);
            boolean light = prefs.getBoolean(AppUiStyle.MINIMAL_LIGHT, false);
            try {
                String[] modes = {AppUiStyle.ONYX, AppUiStyle.MATERIAL, AppUiStyle.MINIMAL, AppUiStyle.MINIMAL};
                for (int i = 0; i < modes.length; i++) {
                    prefs.edit().putString(AppUiStyle.PREF, modes[i])
                            .putBoolean(AppUiStyle.MINIMAL_LIGHT, i == 3).apply();
                    View button = ChartZoomControl.addNavigation(new LinearLayout(c), AppColors.accent(c), 80);
                    if (i < 2) {
                        assertNotNull(((android.widget.ImageView) button).getDrawable());
                    } else {
                        assertEquals("Hand", ((android.widget.TextView) button).getText().toString());
                    }
                }
            } finally {
                android.content.SharedPreferences.Editor edit = prefs.edit().putString(AppUiStyle.PREF, style);
                if (hasLight) edit.putBoolean(AppUiStyle.MINIMAL_LIGHT, light);
                else edit.remove(AppUiStyle.MINIMAL_LIGHT);
                edit.apply();
            }
        });
    }

    @Test public void linkedSensorAndFrameInspection() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
            ChartTimeline timeline = new ChartTimeline(0, 10);
            SessionData.DoubleList intervals = new SessionData.DoubleList();
            for (int i = 0; i < 500; i++) intervals.addDouble(20);
            FrameChartView frames = new FrameChartView(c,
                    new FrameChartData(intervals, java.util.Collections.emptySet()), timeline);
            java.util.List<Double> times = java.util.Arrays.asList(0., 2., 4., 6., 8., 10.);
            AnalysisContentBuilder.ChartView sensor = new AnalysisContentBuilder.ChartView(
                    c, timeline, java.util.Collections.singletonList(times), times,
                    AppColors.accent(c), false, null, false, 1f, "%");
            LinearLayout root = new LinearLayout(c);
            root.addView(frames);
            root.addView(sensor);
            Bitmap bitmap = Bitmap.createBitmap(1000, 420, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            for (View plot : new View[]{frames, sensor}) {
                plot.layout(0, 0, 1000, 420);
                plot.draw(canvas);
            }
            String full = frames.getContentDescription().toString();
            sensor.navigation(true);
            frames.navigation(true);
            touch(sensor, MotionEvent.ACTION_DOWN, 350);
            touch(sensor, MotionEvent.ACTION_POINTER_DOWN | (1 << 8), 350, 650);
            touch(sensor, MotionEvent.ACTION_MOVE, 200, 800);
            assertTrue(timeline.navigating);
            sensor.draw(canvas);
            frames.draw(canvas);
            touch(sensor, MotionEvent.ACTION_POINTER_UP | (1 << 8), 200, 800);
            touch(sensor, MotionEvent.ACTION_UP, 200);
            assertFalse(timeline.navigating);
            assertNotEquals(full, frames.getContentDescription().toString());
            sensor.navigation(false);
            frames.navigation(false);
            touch(frames, MotionEvent.ACTION_DOWN, 460);
            touch(frames, MotionEvent.ACTION_UP, 460);
            double pin = timeline.cursor;
            assertTrue(Double.isFinite(pin));
            assertTrue(timeline.showsLabel(frames));
            assertFalse(timeline.showsLabel(sensor));
            sensor.draw(canvas);
            touch(sensor, MotionEvent.ACTION_DOWN, 350);
            touch(sensor, MotionEvent.ACTION_MOVE, 800);
            assertTrue(timeline.cursor > pin);
            assertFalse(timeline.showsLabel(frames));
            assertTrue(timeline.showsLabel(sensor));
            frames.draw(canvas);
            touch(sensor, MotionEvent.ACTION_UP, 800);
            assertEquals(pin, timeline.cursor, 0);
            assertTrue(timeline.showsLabel(frames));
            assertFalse(timeline.showsLabel(sensor));
            touch(frames, MotionEvent.ACTION_DOWN, 460);
            touch(frames, MotionEvent.ACTION_UP, 460);
            assertTrue(Double.isNaN(timeline.cursor));
            bitmap.recycle();
        });
    }

    @Test public void pinchRebasesWhenOneOfThreeFingersLifts() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
            ChartTimeline timeline = new ChartTimeline(0, 100);
            SessionData.DoubleList values = new SessionData.DoubleList();
            values.addDouble(16);
            FrameChartView chart = new FrameChartView(c,
                    new FrameChartData(values, java.util.Collections.emptySet()), timeline);
            chart.layout(0, 0, 1000, 420);
            chart.navigation(true);
            touch(chart, MotionEvent.ACTION_DOWN, 350);
            touch(chart, MotionEvent.ACTION_POINTER_DOWN | (1 << 8), 350, 650);
            touch(chart, MotionEvent.ACTION_MOVE, 200, 800);
            int count = timeline.window.count;
            int first = timeline.window.first;
            touch(chart, MotionEvent.ACTION_POINTER_DOWN | (2 << 8), 200, 800, 600);
            touch(chart, MotionEvent.ACTION_POINTER_UP, 200, 800, 600);
            touch(chart, MotionEvent.ACTION_MOVE, 800, 600);
            assertEquals(count, timeline.window.count);
            assertEquals(first, timeline.window.first);
            touch(chart, MotionEvent.ACTION_MOVE, 900, 500);
            assertTrue(timeline.window.count < count);
            touch(chart, MotionEvent.ACTION_CANCEL, 900, 500);
            assertFalse(timeline.navigating);
        });
    }

    @Test public void reflowRevealsPendingChartWithoutScrolling() {
        try (androidx.test.core.app.ActivityScenario<MainActivity> screen =
                     androidx.test.core.app.ActivityScenario.launch(MainActivity.class)) {
            screen.onActivity(activity -> {
                android.widget.FrameLayout parent = new android.widget.FrameLayout(activity);
                activity.addContentView(parent, new android.view.ViewGroup.LayoutParams(100, 100));
                int[] calls = {0};
                View child = new View(activity) {
                    @Override public void invalidate() { calls[0]++; super.invalidate(); }
                };
                parent.addView(child);
                parent.layout(0, 0, 100, 100);
                child.layout(0, 150, 100, 200);
                assertFalse(child.getLocalVisibleRect(new android.graphics.Rect()));
                ChartRedraw redraw = new ChartRedraw(child);
                redraw.run();
                child.layout(0, 0, 100, 50);
                assertTrue(child.getLocalVisibleRect(new android.graphics.Rect()));
                int before = calls[0];
                redraw.onGlobalLayout();
                assertEquals(before + 1, calls[0]);
                redraw.onScrollChanged();
                assertEquals(before + 1, calls[0]);
                redraw.run();
                assertEquals(before + 2, calls[0]);
            });
        }
    }

    @Test public void reusingPathsRestoresIdenticalPixelsAfterZoomAndReset() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
            SessionData.DoubleList times = new SessionData.DoubleList();
            SessionData.DoubleList values = new SessionData.DoubleList();
            for (int i = 0; i < 5000; i++) {
                times.addDouble(i);
                values.addDouble(i % 113 == 0 ? 95 : 50 + 10 * Math.sin(i * .01));
            }
            Bitmap before = Bitmap.createBitmap(900, 400, Bitmap.Config.ARGB_8888);
            Bitmap after = Bitmap.createBitmap(900, 400, Bitmap.Config.ARGB_8888);
            for (int channels : new int[]{1, 8}) {
                ChartTimeline axis = new ChartTimeline(0, 4999);
                AnalysisContentBuilder.ChartView chart = new AnalysisContentBuilder.ChartView(
                        c, axis, java.util.Collections.nCopies(channels, values), times,
                        AppColors.accent(c), false, null, false, 1f, "%");
                chart.layout(0, 0, 900, 400);
                chart.navigation(true);
                before.eraseColor(0);
                chart.draw(new Canvas(before));
                axis.window.begin();
                axis.window.scale(.25, .6);
                axis.moved();
                after.eraseColor(0);
                chart.draw(new Canvas(after));
                assertFalse(before.sameAs(after));
                axis.window.reset();
                axis.moved();
                axis.settle();
                after.eraseColor(0);
                chart.draw(new Canvas(after));
                assertTrue(before.sameAs(after));
            }
            before.recycle();
            after.recycle();
        });
    }

    @Test public void toggleZoomPanInspectAndReset() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context c = InstrumentationRegistry.getInstrumentation().getTargetContext();
            LinearLayout header = new LinearLayout(c);
            View button = ChartZoomControl.addNavigation(header, AppColors.accent(c), 80);
            SessionData.DoubleList frames = new SessionData.DoubleList();
            for (int i = 0; i < 1000; i++) frames.addDouble(i == 500 ? 90 : 16);
            FrameChartView chart = new FrameChartView(c,
                    new FrameChartData(frames, java.util.Collections.singleton(300)));
            header.addView(chart);
            chart.layout(0, 0, 1000, 420);
            Bitmap bitmap = Bitmap.createBitmap(1000, 420, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            chart.draw(canvas);
            String full = chart.getContentDescription().toString();
            button.performClick();
            assertTrue(button.isSelected());
            touch(chart, MotionEvent.ACTION_DOWN, 350);
            touch(chart, MotionEvent.ACTION_POINTER_DOWN | (1 << 8), 350, 650);
            touch(chart, MotionEvent.ACTION_MOVE, 200, 800);
            touch(chart, MotionEvent.ACTION_POINTER_UP | (1 << 8), 200, 800);
            touch(chart, MotionEvent.ACTION_UP, 200);
            assertNotEquals(full, chart.getContentDescription().toString());
            touch(chart, MotionEvent.ACTION_DOWN, 200);
            touch(chart, MotionEvent.ACTION_POINTER_DOWN | (1 << 8), 200, 800);
            touch(chart, MotionEvent.ACTION_MOVE, 350, 650);
            touch(chart, MotionEvent.ACTION_POINTER_UP | (1 << 8), 350, 650);
            touch(chart, MotionEvent.ACTION_UP, 350);
            assertEquals(full, chart.getContentDescription().toString());
            touch(chart, MotionEvent.ACTION_DOWN, 350);
            touch(chart, MotionEvent.ACTION_POINTER_DOWN | (1 << 8), 350, 650);
            touch(chart, MotionEvent.ACTION_MOVE, 200, 800);
            touch(chart, MotionEvent.ACTION_POINTER_UP | (1 << 8), 200, 800);
            touch(chart, MotionEvent.ACTION_UP, 200);
            String zoomed = chart.getContentDescription().toString();
            assertNotEquals(full, zoomed);
            touch(chart, MotionEvent.ACTION_DOWN, 600);
            touch(chart, MotionEvent.ACTION_MOVE, 420);
            touch(chart, MotionEvent.ACTION_UP, 420);
            String panned = chart.getContentDescription().toString();
            assertNotEquals(zoomed, panned);
            button.performClick();
            assertFalse(button.isSelected());
            touch(chart, MotionEvent.ACTION_DOWN, 400);
            touch(chart, MotionEvent.ACTION_MOVE, 650);
            chart.draw(canvas);
            touch(chart, MotionEvent.ACTION_UP, 650);
            assertEquals(panned, chart.getContentDescription().toString());
            button.performClick();
            for (int i = 0; i < 2; i++) {
                touch(chart, MotionEvent.ACTION_DOWN, 500);
                touch(chart, MotionEvent.ACTION_UP, 500);
            }
            assertEquals(full, chart.getContentDescription().toString());
            bitmap.recycle();
        });
    }
}
