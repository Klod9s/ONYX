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
            touch(chart, MotionEvent.ACTION_DOWN, 200);
            touch(chart, MotionEvent.ACTION_POINTER_DOWN | (1 << 8), 200, 800);
            touch(chart, MotionEvent.ACTION_MOVE, 350, 650);
            touch(chart, MotionEvent.ACTION_POINTER_UP | (1 << 8), 350, 650);
            touch(chart, MotionEvent.ACTION_UP, 350);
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
