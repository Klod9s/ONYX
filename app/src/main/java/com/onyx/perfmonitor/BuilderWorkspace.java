package com.onyx.perfmonitor;

import android.content.Context;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

/** Reflow the live editor without detaching its preview or rebuilding the draft. */
final class BuilderWorkspace extends LinearLayout {
    final LinearLayout canvas;
    final FrameLayout inspector;
    private boolean expanded;

    BuilderWorkspace(Context context) {
        super(context);
        canvas = new LinearLayout(context);
        canvas.setOrientation(VERTICAL);
        inspector = new FrameLayout(context);
        addView(canvas, new LayoutParams(-1, -2));
        addView(inspector, new LayoutParams(-1, 0, 1f));
    }

    void expandPreview(boolean expand) {
        if (expanded == expand) return;
        expanded = expand;
        requestLayout();
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int w = Math.max(0, MeasureSpec.getSize(widthSpec) - getPaddingLeft() - getPaddingRight());
        int h = Math.max(0, MeasureSpec.getSize(heightSpec) - getPaddingTop() - getPaddingBottom());
        float density = getResources().getDisplayMetrics().density;
        boolean split = WindowLayout.sideBySide(w, h, density, 600);
        setOrientation(split ? HORIZONTAL : VERTICAL);
        LayoutParams left = (LayoutParams) canvas.getLayoutParams();
        LayoutParams right = (LayoutParams) inspector.getLayoutParams();
        left.width = split ? 0 : -1;
        left.height = split ? -1 : WindowLayout.canvasHeight(h, density, expanded);
        left.weight = split ? 1 : 0;
        right.width = split ? 0 : -1;
        right.height = split ? -1 : 0;
        right.leftMargin = split ? Math.round(12 * density) : 0;
        super.onMeasure(widthSpec, heightSpec);
    }
}
