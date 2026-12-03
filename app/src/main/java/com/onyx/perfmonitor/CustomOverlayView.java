package com.onyx.perfmonitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.view.MotionEvent;
import android.view.View;
import java.util.List;

/** One drawing surface shared by editor and live overlay. No child reflow or internal margins. */
final class CustomOverlayView extends View {
    interface EditorListener { void changed(int selected); }
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path graph = new Path();
    private final android.graphics.drawable.Drawable[] icons = new android.graphics.drawable.Drawable[8];
    private final int[] iconColors = new int[8];
    private int historySize = -1;
    private static final Typeface[] FONTS = {
            Typeface.DEFAULT, Typeface.DEFAULT_BOLD,
            Typeface.create(Typeface.DEFAULT, Typeface.ITALIC),
            Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)};
    private static final float[] PREVIEW_GRAPH = {8.3f, 9, 8, 8.2f, 14, 8.3f, 8.4f, 9, 8, 12, 8};
    private CustomOverlayLayout layout;
    private String[] readings;
    private List<Float> history;
    private int accent = 0xff45a8f5, text = Color.WHITE, bg = 0xff141920;
    private int selection = -1;
    private boolean editor, grid, snap;
    private EditorListener listener;
    private float drawScale = 1, originX, originY, dragX, dragY;
    private int startX, startY;

    CustomOverlayView(Context context) {
        super(context);
        int[] resources = {R.drawable.ic_metric_fps, R.drawable.ic_metric_temp,
                R.drawable.ic_compare_charts, R.drawable.ic_metric_cpu, R.drawable.ic_metric_gpu,
                R.drawable.ic_metric_ram, R.drawable.ic_metric_cpu, R.drawable.ic_metric_gpu};
        for (int i = 0; i < resources.length; i++) {
            android.graphics.drawable.Drawable drawable = context.getDrawable(resources[i]);
            if (drawable != null) icons[i] = drawable.mutate();
        }
    }

    void configure(CustomOverlayLayout model, int accentColor, int textColor, int backgroundColor) {
        layout = model; accent = accentColor; text = textColor; bg = backgroundColor;
        invalidate();
    }

    void setReadings(String[] values, List<Float> frames, boolean graphChanged) {
        boolean dirty = false;
        if (layout != null) {
            for (int i = 0; i < CustomOverlayLayout.GRAPH; i++) {
                if (!layout.elements[i].enabled) continue;
                int index = CustomOverlayLayout.READING_INDEX[i];
                if (readings == null || !java.util.Objects.equals(readings[index], values[index])) {
                    dirty = true;
                    break;
                }
            }
            int count = frames == null ? 0 : frames.size();
            dirty |= layout.elements[CustomOverlayLayout.GRAPH].enabled
                    && (graphChanged || historySize != count);
            historySize = count;
        }
        readings = values; history = frames;
        if (dirty) invalidate();
    }

    void edit(boolean showGrid, boolean snapToGrid, int selected, EditorListener callback) {
        editor = true; grid = showGrid; snap = snapToGrid; selection = selected; listener = callback;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (layout == null) return;
        drawScale = Math.min(getWidth() / (float) layout.width, getHeight() / (float) layout.height);
        if (drawScale <= 0) return;
        originX = (getWidth() - layout.width * drawScale) / 2f;
        originY = (getHeight() - layout.height * drawScale) / 2f;
        c.save();
        c.translate(originX, originY);
        c.scale(drawScale, drawScale);
        c.clipRect(0, 0, layout.width, layout.height);
        if (editor) {
            c.drawColor(bg);
            if (grid) {
                paint.setColor(0x22ffffff); paint.setStrokeWidth(0.5f);
                for (int x = 0; x < layout.width; x += 5) c.drawLine(x, 0, x, layout.height, paint);
                for (int y = 0; y < layout.height; y += 5) c.drawLine(0, y, layout.width, y, paint);
            }
        }
        for (int i = 0; i < layout.elements.length; i++) {
            CustomOverlayLayout.Element e = layout.elements[i];
            if (!e.enabled) continue;
            c.save();
            c.clipRect(e.x, e.y, e.x + e.width, e.y + e.height);
            paint.setColor(e.accent ? accent : text);
            if (i == CustomOverlayLayout.GRAPH) {
                drawGraph(c, e);
            } else if (layout.usesIcon(i)) {
                int index = i - (CustomOverlayLayout.isIcon(i)
                        ? CustomOverlayLayout.ICON_START : CustomOverlayLayout.LABEL_START);
                android.graphics.drawable.Drawable icon = icons[index];
                if (icon != null) {
                    int color = e.accent ? accent : text;
                    if (iconColors[index] != color) {
                        icon.setTint(color);
                        iconColors[index] = color;
                    }
                    int side = Math.min(e.size, Math.min(e.width, e.height));
                    float left = e.x + (e.align == 1 ? (e.width - side) / 2f
                            : e.align == 2 ? e.width - side : 0);
                    float top = e.y + (e.height - side) / 2f;
                    c.translate(left, top);
                    icon.setBounds(0, 0, side, side);
                    icon.draw(c);
                }
            } else {
                String value = CustomOverlayLayout.isLabel(i) ? e.label
                        : editor ? CustomOverlayLayout.PREVIEW[i]
                        : readings != null && CustomOverlayLayout.READING_INDEX[i] < readings.length
                        ? readings[CustomOverlayLayout.READING_INDEX[i]] : "--";
                if (value != null) {
                    paint.setTypeface(FONTS[(e.bold ? 1 : 0) + (e.italic ? 2 : 0)]);
                    paint.setTextSize(e.size);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setTextAlign(e.align == 1 ? Paint.Align.CENTER
                            : e.align == 2 ? Paint.Align.RIGHT : Paint.Align.LEFT);
                    float x = e.x + (e.align == 1 ? e.width / 2f : e.align == 2 ? e.width : 0);
                    float y = e.y + (e.height - paint.descent() - paint.ascent()) / 2f;
                    c.drawText(value, x, y, paint);
                }
            }
            c.restore();
        }
        if (editor && selection >= 0 && selection < layout.elements.length
                && layout.elements[selection].enabled) {
            CustomOverlayLayout.Element e = layout.elements[selection];
            paint.setColor(accent); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(0.8f);
            c.drawRect(e.x + 0.4f, e.y + 0.4f, e.x + e.width - 0.4f,
                    e.y + e.height - 0.4f, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        c.restore();
    }

    private void drawGraph(Canvas c, CustomOverlayLayout.Element e) {
        int n = editor ? PREVIEW_GRAPH.length : history == null ? 0 : history.size();
        if (n < 2) return;
        graph.reset();
        for (int i = 0; i < n; i++) {
            float v = editor ? PREVIEW_GRAPH[i] : history.get(i);
            float x = e.x + (e.width - 1f) * i / (n - 1f);
            float y = e.y + e.height - 1f - Math.min(50, Math.max(0, v)) / 50f * (e.height - 1f);
            if (i == 0) graph.moveTo(x, y); else graph.lineTo(x, y);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1f);
        c.drawPath(graph, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!editor || layout == null) return false;
        float x = (event.getX() - originX) / drawScale;
        float y = (event.getY() - originY) / drawScale;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (x < 0 || y < 0 || x > layout.width || y > layout.height) return false;
                int hit = -1;
                if (selection >= 0 && contains(layout.elements[selection], x, y)) hit = selection;
                else for (int i = layout.elements.length - 1; i >= 0; i--) {
                    if (contains(layout.elements[i], x, y)) { hit = i; break; }
                }
                if (hit < 0) return false;
                selection = hit;
                dragX = x; dragY = y;
                startX = layout.elements[hit].x; startY = layout.elements[hit].y;
                getParent().requestDisallowInterceptTouchEvent(true);
                if (listener != null) listener.changed(selection);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (selection < 0) return false;
                CustomOverlayLayout.Element e = layout.elements[selection];
                e.x = Math.round(startX + x - dragX); e.y = Math.round(startY + y - dragY);
                if (snap) { e.x = Math.round(e.x / 5f) * 5; e.y = Math.round(e.y / 5f) * 5; }
                layout.constrain(e);
                if (listener != null) listener.changed(selection);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                getParent().requestDisallowInterceptTouchEvent(false);
                if (event.getActionMasked() == MotionEvent.ACTION_UP) performClick();
                return true;
            default: return true;
        }
    }

    @Override public boolean performClick() { super.performClick(); return true; }

    private static boolean contains(CustomOverlayLayout.Element e, float x, float y) {
        return e.enabled && x >= e.x && y >= e.y && x <= e.x + e.width && y <= e.y + e.height;
    }
}
