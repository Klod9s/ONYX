package com.onyx.perfmonitor;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;

/**
 * Uniformly scales its single child (like browser page zoom) while keeping it
 * flush to the viewport width—no empty margins when zoomed out and no horizontal
 * clipping when zoomed in.
 */
final class ZoomLayout extends ViewGroup {

    private float scale = 1f;

    ZoomLayout(Context context) {
        super(context);
        setClipChildren(false);
    }

    void setZoomPercent(int percent) {
        float clamped = Math.max(
                AnalysisContentBuilder.MIN_CHART_ZOOM,
                Math.min(AnalysisContentBuilder.MAX_CHART_ZOOM, percent)) / 100f;
        if (Math.abs(clamped - scale) < 0.001f) return;
        scale = clamped;
        requestLayout();
        invalidate();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int viewportWidth = MeasureSpec.getSize(widthMeasureSpec);
        if (getChildCount() == 0 || viewportWidth <= 0) {
            setMeasuredDimension(viewportWidth, 0);
            return;
        }
        View child = getChildAt(0);
        int virtualWidth = Math.max(1, Math.round(viewportWidth / scale));
        child.measure(
                MeasureSpec.makeMeasureSpec(virtualWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int scaledHeight = Math.round(child.getMeasuredHeight() * scale);
        setMeasuredDimension(viewportWidth, scaledHeight);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        if (getChildCount() == 0) return;
        View child = getChildAt(0);
        child.layout(0, 0, child.getMeasuredWidth(), child.getMeasuredHeight());
        child.setPivotX(0f);
        child.setPivotY(0f);
        child.setScaleX(scale);
        child.setScaleY(scale);
    }
}