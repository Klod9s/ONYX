package com.onyx.perfmonitor;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

/** One touch mode per screen, one independent visible window per plot. */
final class ChartGestures {
    interface Plot {
        void navigation(boolean enabled);
    }

    final ChartViewport window;
    boolean enabled;
    private final View view;
    private final Runnable redraw;
    private final int slop;
    private float x, y, distance, pivot, tapX, tapY;
    private long lastTap = -1;
    private boolean moving;

    ChartGestures(View view, int count, Runnable redraw) {
        window = new ChartViewport(count);
        this.view = view;
        this.redraw = redraw;
        slop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
    }

    void enable(boolean on) {
        enabled = on;
        lastTap = -1;
        capture(false);
    }

    private void capture(boolean active) {
        if (view.getParent() != null) view.getParent().requestDisallowInterceptTouchEvent(active);
    }

    private static float separation(MotionEvent e) {
        return (float) Math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
    }

    boolean touch(MotionEvent e, float left, float right) {
        float width = Math.max(1, right - left);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                window.begin();
                x = e.getX();
                y = e.getY();
                moving = false;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
                moving = true;
                capture(true);
                if (e.getPointerCount() == 2) {
                    window.begin();
                    distance = Math.max(1, separation(e));
                    pivot = ((e.getX(0) + e.getX(1)) / 2 - left) / width;
                }
                break;
            case MotionEvent.ACTION_MOVE:
                if (e.getPointerCount() == 2) {
                    // Increasing finger separation narrows the visible sample window.
                    if (window.scale(distance / Math.max(1f, separation(e)), pivot)) redraw.run();
                } else if (e.getPointerCount() == 1) {
                    float dx = e.getX() - x;
                    if (!moving && Math.abs(dx) > slop && Math.abs(dx) > Math.abs(e.getY() - y)) {
                        moving = true;
                        capture(true);
                    }
                    if (moving && window.move(dx / width)) redraw.run();
                }
                break;
            case MotionEvent.ACTION_POINTER_UP:
                window.begin();
                x = e.getX(e.getActionIndex() == 0 ? 1 : 0);
                break;
            case MotionEvent.ACTION_UP:
                if (!moving && lastTap >= 0 && e.getEventTime() - lastTap <= ViewConfiguration.getDoubleTapTimeout()
                        && Math.hypot(x - tapX, y - tapY) <= slop * 3) {
                    if (window.reset()) redraw.run();
                    lastTap = -1;
                } else {
                    lastTap = moving ? -1 : e.getEventTime();
                    tapX = x;
                    tapY = y;
                }
                capture(false);
                break;
            case MotionEvent.ACTION_CANCEL:
                lastTap = -1;
                capture(false);
                break;
        }
        return true;
    }
}
