package com.onyx.perfmonitor;

import android.graphics.Rect;
import android.view.View;
import android.view.ViewTreeObserver;

/** Coalesce linked updates for a scrolled-out chart until it enters the viewport. */
final class ChartRedraw implements Runnable, ViewTreeObserver.OnScrollChangedListener,
        ViewTreeObserver.OnGlobalLayoutListener, View.OnAttachStateChangeListener {
    private final View view;
    private final Rect visible = new Rect();
    private boolean pending;

    ChartRedraw(View view) {
        this.view = view;
    }

    @Override public void run() {
        if (pending) return;
        if (!view.isAttachedToWindow() || view.getLocalVisibleRect(visible)) {
            view.invalidate();
        } else {
            pending = true;
            view.addOnAttachStateChangeListener(this);
            ViewTreeObserver tree = view.getViewTreeObserver();
            tree.addOnScrollChangedListener(this);
            tree.addOnGlobalLayoutListener(this);
        }
    }

    // A resize or comparison-pane reflow can reveal a plot without a scroll event.
    @Override public void onGlobalLayout() { redrawIfVisible(); }
    @Override public void onScrollChanged() { redrawIfVisible(); }

    private void redrawIfVisible() {
        if (pending && view.getLocalVisibleRect(visible)) {
            stop();
            view.invalidate();
        }
    }

    private void stop() {
        pending = false;
        view.removeOnAttachStateChangeListener(this);
        ViewTreeObserver tree = view.getViewTreeObserver();
        if (tree.isAlive()) {
            tree.removeOnScrollChangedListener(this);
            tree.removeOnGlobalLayoutListener(this);
        }
    }

    @Override public void onViewDetachedFromWindow(View v) { stop(); }
    @Override public void onViewAttachedToWindow(View v) { }
}
