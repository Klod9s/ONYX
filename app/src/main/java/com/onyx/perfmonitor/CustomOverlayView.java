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
    interface EditorListener {
        void changed(int selected);
        default void beginDrag() {}
        default void endDrag() {}
    }
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final OverlayTextCache[] textCaches = new OverlayTextCache[CustomOverlayLayout.COUNT];
    private final Path graph = new Path();
    private final Path graphFill = new Path();
    private final GraphPathCache graphCache = new GraphPathCache(60);
    private final float[] graphX = new float[60], graphY = new float[60];
    private float graphMinY;
    private final Paint graphPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float cachedGlowTop = Float.NaN, cachedGlowBottom = Float.NaN;
    private int cachedGraphColor;
    private android.graphics.LinearGradient cachedGraphGradient;
    private final android.graphics.Matrix graphGradientMatrix = new android.graphics.Matrix();
    static final int GRAPH_CAPACITY = 60;
    private final android.graphics.drawable.Drawable[] icons = new android.graphics.drawable.Drawable[8];
    private final int[] iconColors = new int[8];
    private final android.graphics.Bitmap[] imported = new android.graphics.Bitmap[
            CustomOverlayLayout.IMPORT_END - CustomOverlayLayout.IMPORT_START];
    private final String[] importedData = new String[imported.length];
    private final Paint imagePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final android.graphics.RectF imageRect = new android.graphics.RectF();
    private android.graphics.Bitmap statusBitmap, chargingBitmap;
    private String chargingImageData;
    private boolean previewCharging;
    private final OverlayImageColor.Cache chargingFilter = new OverlayImageColor.Cache(), dischargingFilter = new OverlayImageColor.Cache();
    private android.graphics.ColorFilter chargingTint, dischargingTint;
    private String statusImageData;
    private boolean statusRecording;
    private final OverlayImageColor.Cache statusRecordingFilter = new OverlayImageColor.Cache();
    private final OverlayImageColor.Cache statusIdleFilter = new OverlayImageColor.Cache();
    private final OverlayImageColor.Cache backgroundHueFilter = new OverlayImageColor.Cache();
    private final OverlayImageColor.Cache frameHueFilter = new OverlayImageColor.Cache();
    private android.graphics.ColorFilter statusRecordingTint, statusIdleTint;
    private final Paint statusImagePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final android.graphics.RectF statusImageRect = new android.graphics.RectF();
    private android.graphics.Bitmap frameBitmap;
    private String frameData;
    private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final android.graphics.RectF frameRect = new android.graphics.RectF();
    private final android.graphics.RectF frameClip = new android.graphics.RectF();
    private android.graphics.Bitmap fittedMaskSource;
    private Path sourceFrameMask;
    private Path fittedFrameMask;
    private android.graphics.Matrix fittedMaskMatrix;
    private boolean frameMaskActive;
    private android.graphics.Bitmap backgroundBitmap;
    private String backgroundData;
    private boolean builtInBackground, extendBackground;
    private final Path backgroundExtension = new Path();
    private final Paint backgroundExtensionPaint = new Paint();
    private final Paint backgroundImagePaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final android.graphics.RectF backgroundImageRect = new android.graphics.RectF();
    private final Path backgroundImageClip = new Path();
    private final float[] backgroundBounds = new float[4];
    private boolean moveBackground, draggingBackground;
    private boolean eraseMode, erasing;
    private int eraseShape = BackgroundEraseMask.SQUARE, eraseX, eraseY, eraseEndX, eraseEndY;
    private final Path pendingErasePath = new Path();
    // Only allocated when the editor uses the polygon tool or magnifier.
    private int[] polygonPoints;
    private int polygonCount;
    private boolean polygonPointer;
    private float pointerX, pointerY;
    private Path polygonGuide, lensClip;
    private Paint lensPaint;
    private boolean eraseMagnifier = true;
    private float eraseLeft, eraseTop, eraseWidth, eraseHeight;
    private final Path erasedBackground = new Path();
    private String cachedErase;
    private float cachedEraseX, cachedEraseY, cachedEraseW, cachedEraseH;
    private boolean moveFrame, draggingFrame, resizeSolid;
    private final android.graphics.RectF solidRect = new android.graphics.RectF();
    private boolean[] syncElements, syncPreview;
    private java.util.function.IntConsumer syncScreenSelection;
    private int syncTap = -1;
    private float syncDownX, syncDownY;
    private float editorCenterX = Float.NaN, editorCenterY = Float.NaN;
    private int[] groupStartX, groupStartY;
    private int frameStartLeft, frameStartTop, frameStartWidth, frameStartHeight, frameStartScale;
    private int startImageX, startImageY, startImageScale, resizeCorner = -1;
    private float startImageLeft, startImageTop, startImageWidth, startImageHeight;
    private final int[] resizedImage = new int[4];
    private int startImageWidthScale, startImageHeightScale;
    private final Path outsideCrop = new Path();
    private final Paint cropPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ghostPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final android.graphics.ColorFilter[] imageTints = new android.graphics.ColorFilter[imported.length];
    private final Integer[] tintColors = new Integer[imported.length];
    private int historySize = -1;
    private android.graphics.drawable.Drawable thermalBattery, thermalFlame;
    private int thermalBatteryColor, thermalFlameColor;
    private int thermalLevel;
    private Typeface[] fonts = {
            Typeface.DEFAULT, Typeface.DEFAULT_BOLD,
            Typeface.create(Typeface.DEFAULT, Typeface.ITALIC),
            Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC)};
    private static final float[] PREVIEW_GRAPH = {8.3f, 9, 8, 8.2f, 14, 8.3f, 8.4f, 9, 8, 12, 8};
    private CustomOverlayLayout layout;
    private CustomOverlayLayout.Bounds visualBounds;
    private int liveOutlineColor;
    private String[] readings;
    private String internetLatency = "-- ms";
    private String displayRefreshRate = "-- Hz";
    private String displayResolution = SurfaceResolution.NA, surfaceResolution = SurfaceResolution.NA;

    void setDisplayResolution(String value) {
        if (displayResolution.equals(value)) return;
        displayResolution = value;
        invalidate();
    }

    void setSurfaceResolution(String value) {
        if (surfaceResolution.equals(value)) return;
        surfaceResolution = value;
        invalidate();
    }
    private long durationSeconds;
    private String sessionDuration = SessionDuration.format(0);

    void setSessionDuration(long seconds) {
        if (durationSeconds == seconds) return;
        durationSeconds = seconds;
        sessionDuration = SessionDuration.format(seconds);
        if (layout != null && layout.elements[CustomOverlayLayout.SESSION_DURATION].enabled) invalidate();
    }

    void setDisplayRefreshRate(String value) {
        if (java.util.Objects.equals(displayRefreshRate, value)) return;
        displayRefreshRate = value;
        if (layout != null && layout.elements[CustomOverlayLayout.SCREEN_REFRESH_RATE].enabled) invalidate();
    }

    void setInternetLatency(String value) {
        if (java.util.Objects.equals(internetLatency, value)) return;
        internetLatency = value;
        if (layout != null && layout.elements[CustomOverlayLayout.NETWORK_LATENCY].enabled) invalidate();
    }
    private boolean ramGb;

    private boolean graphGuide;
    void setGraphGuide(boolean value) {
        if (graphGuide == value) return;
        graphGuide = value;
        invalidate();
    }
    private boolean sharpGraph;
    void setSharpGraph(boolean sharp) {
        if (sharpGraph == sharp) return;
        sharpGraph = sharp;
        graphCache.invalidate();
        invalidate();
    }

    void setRamGb(boolean enabled) {
        if (ramGb != enabled) { ramGb = enabled; invalidate(); }
    }

    private int displayReadingIndex(int id) {
        return id == CustomOverlayLayout.RAM && ramGb ? OverlayMetricsStore.RAM_GB_INDEX : CustomOverlayLayout.readingIndex(id);
    }
    private List<Float> history;
    private int accent = 0xff45a8f5, text = Color.WHITE, bg = 0xff141920;
    private int selection = -1;
    private boolean editor, grid, snap;
    private boolean showInteractionGuide = true;
    private EditorListener listener;
    private float drawScale = 1, originX, originY, dragX, dragY;
    private int startX, startY;
    private float previewZoom = 1f, panX, panY, lastTouchX, lastTouchY;
    private boolean panMode, panning, dragging;

    void setPreviewZoom(float zoom) {
        float next = Math.max(1f, Math.min(4f, zoom));
        if (next == previewZoom) return;
        panX *= next / previewZoom;
        panY *= next / previewZoom;
        previewZoom = next;
        updateViewport();
        invalidate();
    }

    void resetPreviewZoom() {
        previewZoom = 1f;
        panX = panY = 0f;
        editorCenterX = editorCenterY = Float.NaN;
        updateViewport();
        invalidate();
    }

    void setPanMode(boolean enabled) {
        panMode = enabled;
    }

    private static float clampEditorPan(float offset, float viewport, float content, boolean editing) {
        if (!editing) return CustomOverlayPreviewGeometry.clampPan(offset, viewport, content);
        float max = Math.max(viewport * .35f, (content - viewport) / 2f);
        return Math.max(-max, Math.min(max, offset));
    }

    private void updateViewport() {
        if (layout == null || getWidth() <= 0 || getHeight() <= 0) return;
        if (layout.independentInteraction) {
            if (editor && listener != null) {
                if (dragging || draggingFrame || draggingBackground || erasing || polygonPointer) return;
                visualBounds = layout.visualBounds();
                // Leave room beyond the design for positioning and expansion.
                float right = Math.min(CustomOverlayLayout.MAX_SIDE, Math.max(240, visualBounds.right + 80));
                float bottom = Math.min(CustomOverlayLayout.MAX_SIDE, Math.max(140, visualBounds.bottom + 80));
                float left = 0f, top = 0f;
                if (!isCropping()) {
                    if (Float.isNaN(editorCenterX) || Float.isNaN(editorCenterY)) {
                        editorCenterX = (visualBounds.left + visualBounds.right) / 2f;
                        editorCenterY = (visualBounds.top + visualBounds.bottom) / 2f;
                    }
                    float cx = editorCenterX, cy = editorCenterY;
                    float halfW = Math.max(120f, Math.max(cx - visualBounds.left, visualBounds.right - cx) + 40f);
                    float halfH = Math.max(70f, Math.max(cy - visualBounds.top, visualBounds.bottom - cy) + 40f);
                    left = cx - halfW; right = cx + halfW;
                    top = cy - halfH; bottom = cy + halfH;
                }
                if (isCropping()) {
                    left = Math.min(0, backgroundImageRect.left);
                    top = Math.min(0, backgroundImageRect.top);
                    right = Math.max(right, backgroundImageRect.right);
                    bottom = Math.max(bottom, backgroundImageRect.bottom);
                }
                float padding = (isCropping() || isFrameResizing() ? 24f : 8f)
                        * getResources().getDisplayMetrics().density;
                float fit = Math.min(Math.max(1, getWidth() - 2 * padding) / Math.max(1, right - left),
                        Math.max(1, getHeight() - 2 * padding) / Math.max(1, bottom - top));
                boolean resizing = isCropping() || isFrameResizing() || eraseMode;
                drawScale = fit * previewZoom;
                float contentW = (right - left) * drawScale, contentH = (bottom - top) * drawScale;
                panX = clampEditorPan(panX, getWidth(), contentW, resizing);
                panY = clampEditorPan(panY, getHeight(), contentH, resizing);
                originX = (getWidth() - contentW) / 2f - left * drawScale + panX;
                originY = (getHeight() - contentH) / 2f - top * drawScale + panY;
            } else {
                drawScale = Math.min(getWidth() / (float) visualBounds.width(), getHeight() / (float) visualBounds.height());
                originX = (getWidth() - visualBounds.width() * drawScale) / 2f - visualBounds.left * drawScale;
                originY = (getHeight() - visualBounds.height() * drawScale) / 2f - visualBounds.top * drawScale;
            }
            return;
        }
        if (isCropping()) {
            if (draggingBackground) return; // Stable coordinates for the entire gesture.
            float left = Math.min(0f, backgroundImageRect.left);
            float top = Math.min(0f, backgroundImageRect.top);
            float right = Math.max(layout.width, backgroundImageRect.right);
            float bottom = Math.max(layout.height, backgroundImageRect.bottom);
            float padding = 30f * getResources().getDisplayMetrics().density;
            drawScale = Math.min(Math.max(1f, getWidth() - 2f * padding) / Math.max(1f, right - left),
                    Math.max(1f, getHeight() - 2f * padding) / Math.max(1f, bottom - top)) * previewZoom;
            panX = clampEditorPan(panX, getWidth(), (right - left) * drawScale, true);
            panY = clampEditorPan(panY, getHeight(), (bottom - top) * drawScale, true);
            originX = (getWidth() - (right - left) * drawScale) / 2f - left * drawScale + panX;
            originY = (getHeight() - (bottom - top) * drawScale) / 2f - top * drawScale + panY;
            return;
        }
        if (isFrameResizing()) {
            if (draggingFrame) return;
            float padding = 24f * getResources().getDisplayMetrics().density;
            drawScale = Math.min(Math.max(1f, getWidth() - 2 * padding) / layout.width,
                    Math.max(1f, getHeight() - 2 * padding) / layout.height) * previewZoom;
            panX = clampEditorPan(panX, getWidth(), layout.width * drawScale, true);
            panY = clampEditorPan(panY, getHeight(), layout.height * drawScale, true);
            originX = (getWidth() - layout.width * drawScale) / 2f + panX;
            originY = (getHeight() - layout.height * drawScale) / 2f + panY;
            return;
        }
        float fit = Math.min(getWidth() / (float) layout.width, getHeight() / (float) layout.height);
        boolean interactiveEditor = editor && listener != null;
        drawScale = fit * (interactiveEditor ? previewZoom : 1f);
        float contentW = layout.width * drawScale, contentH = layout.height * drawScale;
        if (interactiveEditor) {
            panX = clampEditorPan(panX, getWidth(), contentW, eraseMode);
            panY = clampEditorPan(panY, getHeight(), contentH, eraseMode);
        }
        originX = (getWidth() - contentW) / 2f + (interactiveEditor ? panX : 0);
        originY = (getHeight() - contentH) / 2f + (interactiveEditor ? panY : 0);
    }

    CustomOverlayView(Context context) {
        super(context);
        graphPaint.setStyle(Paint.Style.STROKE);
        graphPaint.setStrokeWidth(1.6f);
        graphPaint.setStrokeCap(Paint.Cap.ROUND);
        graphPaint.setStrokeJoin(Paint.Join.ROUND);
        fillPaint.setStyle(Paint.Style.FILL);
        thermalBattery = context.getDrawable(R.drawable.ic_battery_temp);
        thermalFlame = context.getDrawable(R.drawable.ic_thermal_flame);
        if (thermalBattery != null) thermalBattery = thermalBattery.mutate();
        if (thermalFlame != null) thermalFlame = thermalFlame.mutate();
        int[] resources = {R.drawable.ic_metric_fps, R.drawable.ic_metric_temp,
                R.drawable.ic_compare_charts, R.drawable.ic_metric_cpu, R.drawable.ic_metric_gpu,
                R.drawable.ic_metric_ram, R.drawable.ic_metric_cpu, R.drawable.ic_metric_gpu};
        for (int i = 0; i < resources.length; i++) {
            android.graphics.drawable.Drawable drawable = context.getDrawable(resources[i]);
            if (drawable != null) icons[i] = drawable.mutate();
        }
    }

    void setBackgroundEraser(boolean enabled, int shape) {
        if (!enabled || eraseShape != shape) {
            finishErase(false);
            cancelPolygon();
        }
        eraseShape = shape;
        if (eraseMode == enabled) return;
        eraseMode = enabled;
        invalidate();
    }

    void setEraseMagnifier(boolean enabled) {
        eraseMagnifier = enabled;
        invalidate();
    }

    void cancelPolygon() {
        polygonCount = 0;
        polygonPointer = false;
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        invalidate();
    }

    void undoPolygonPoint() {
        polygonPointer = false;
        if (polygonCount > 0) polygonCount--;
        invalidate();
    }

    void closePolygon() {
        if (!eraseMode || eraseShape != BackgroundEraseMask.POLYGON || layout == null || listener == null) return;
        String polygon = polygonPoints == null ? "" : BackgroundEraseMask.polygon(polygonPoints, polygonCount);
        if (polygon.isEmpty()) {
            android.widget.Toast.makeText(getContext(), "Choose at least three non-collinear points.",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        CustomOverlayLayout.Element back = layout.elements[CustomOverlayLayout.BACKGROUND];
        if (BackgroundEraseMask.count(back.eraseMask) >= BackgroundEraseMask.MAX_SEGMENTS
                || back.eraseMask.length() + polygon.length() > BackgroundEraseMask.MAX_DATA) {
            android.widget.Toast.makeText(getContext(), "Erase limit reached. Undo or reset erased areas.",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        listener.beginDrag();
        back.eraseMask += polygon;
        cancelPolygon();
        updateEraseGeometry();
        listener.changed(CustomOverlayLayout.BACKGROUND);
        listener.endDrag();
        invalidate();
    }

    private void addPolygonPoint(float x, float y) {
        CustomOverlayLayout.Element back = layout.elements[CustomOverlayLayout.BACKGROUND];
        if (!back.enabled) return;
        if (polygonPoints == null) polygonPoints = new int[2 * BackgroundEraseMask.MAX_VERTICES];
        if (polygonCount >= 3) {
            float firstX = back.x + polygonPoints[0] * back.scaledWidth() / BackgroundEraseMask.UNIT;
            float firstY = back.y + polygonPoints[1] * back.scaledHeight() / BackgroundEraseMask.UNIT;
            float hit = 12f * getResources().getDisplayMetrics().density / Math.max(.001f, drawScale);
            if (Math.hypot(x - firstX, y - firstY) <= hit) {
                closePolygon();
                return;
            }
        }
        if (polygonCount >= BackgroundEraseMask.MAX_VERTICES) {
            android.widget.Toast.makeText(getContext(), "Point limit reached. Close the shape or undo a point.",
                    android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        int nx = BackgroundEraseMask.quantizeOutside((x - back.x) / back.scaledWidth());
        int ny = BackgroundEraseMask.quantizeOutside((y - back.y) / back.scaledHeight());
        if (polygonCount > 0 && polygonPoints[2*polygonCount-2] == nx
                && polygonPoints[2*polygonCount-1] == ny) return;
        polygonPoints[2*polygonCount] = nx;
        polygonPoints[2*polygonCount+1] = ny;
        polygonCount++;
        invalidate();
    }

    private void drawPolygonGuide(Canvas c) {
        if (!editor || !eraseMode || eraseShape != BackgroundEraseMask.POLYGON
                || (polygonCount == 0 && !polygonPointer)) return;
        CustomOverlayLayout.Element back = layout.elements[CustomOverlayLayout.BACKGROUND];
        if (polygonGuide == null) polygonGuide = new Path();
        polygonGuide.reset();
        float density = getResources().getDisplayMetrics().density;
        float unit = density / Math.max(.001f, drawScale);
        paint.setColor(accent | 0xff000000);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.5f * unit);
        for (int i = 0; i < polygonCount; i++) {
            float x = back.x + polygonPoints[i*2] * back.scaledWidth() / BackgroundEraseMask.UNIT;
            float y = back.y + polygonPoints[i*2+1] * back.scaledHeight() / BackgroundEraseMask.UNIT;
            if (i == 0) polygonGuide.moveTo(x, y);
            else polygonGuide.lineTo(x, y);
        }
        if (polygonPointer && polygonCount > 0) polygonGuide.lineTo(pointerX, pointerY);
        c.drawPath(polygonGuide, paint);
        for (int i = 0; i < polygonCount; i++) {
            float x = back.x + polygonPoints[i*2] * back.scaledWidth() / BackgroundEraseMask.UNIT;
            float y = back.y + polygonPoints[i*2+1] * back.scaledHeight() / BackgroundEraseMask.UNIT;
            paint.setStyle(i == 0 ? Paint.Style.STROKE : Paint.Style.FILL);
            c.drawCircle(x, y, (i == 0 ? 5f : 2.5f) * unit, paint);
        }
        paint.setStyle(Paint.Style.FILL);
    }

    private void updateEraseGeometry() {
        if (layout == null || erasing) return;
        CustomOverlayLayout.Element e = layout.elements[CustomOverlayLayout.BACKGROUND];
        float w = e.scaledWidth(), h = e.scaledHeight();
        if (java.util.Objects.equals(cachedErase, e.eraseMask) && cachedEraseX == e.x
                && cachedEraseY == e.y && cachedEraseW == w && cachedEraseH == h) return;
        cachedErase = e.eraseMask;
        cachedEraseX = e.x; cachedEraseY = e.y; cachedEraseW = w; cachedEraseH = h;
        BackgroundEraseMask.build(erasedBackground, e.eraseMask, e.x, e.y, w, h);
    }

    private boolean beginErase(float x, float y) {
        CustomOverlayLayout.Element e = layout.elements[CustomOverlayLayout.BACKGROUND];
        if (!e.enabled) return false;
        if (BackgroundEraseMask.count(e.eraseMask) >= BackgroundEraseMask.MAX_SEGMENTS
                || e.eraseMask.length() + 8 > BackgroundEraseMask.MAX_DATA) {
            android.widget.Toast.makeText(getContext(), "Erase limit reached. Undo or reset erased areas.",
                    android.widget.Toast.LENGTH_SHORT).show();
            return false;
        }
        eraseLeft = e.x; eraseTop = e.y; eraseWidth = e.scaledWidth(); eraseHeight = e.scaledHeight();
        eraseX = eraseEndX = BackgroundEraseMask.quantizeOutside((x - eraseLeft) / eraseWidth);
        eraseY = eraseEndY = BackgroundEraseMask.quantizeOutside((y - eraseTop) / eraseHeight);
        pendingErasePath.reset();
        erasing = true;
        listener.beginDrag();
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
        return true;
    }

    private void continueErase(float x, float y) {
        eraseEndX = BackgroundEraseMask.quantizeOutside((x - eraseLeft) / eraseWidth);
        eraseEndY = BackgroundEraseMask.quantizeOutside((y - eraseTop) / eraseHeight);
        pendingErasePath.reset();
        BackgroundEraseMask.addShape(pendingErasePath, eraseShape, eraseX, eraseY, eraseEndX, eraseEndY,
                eraseLeft, eraseTop, eraseWidth, eraseHeight);
        invalidate();
    }

    private void finishErase(boolean commit) {
        if (!erasing) return;
        erasing = false;
        if (commit && layout != null && eraseX != eraseEndX && eraseY != eraseEndY) {
            CustomOverlayLayout.Element e = layout.elements[CustomOverlayLayout.BACKGROUND];
            String cutout = BackgroundEraseMask.shape(eraseShape, eraseX, eraseY, eraseEndX, eraseEndY);
            if (e.eraseMask.length() + cutout.length() <= BackgroundEraseMask.MAX_DATA) {
                e.eraseMask += cutout;
                updateEraseGeometry();
                if (listener != null) listener.changed(CustomOverlayLayout.BACKGROUND);
            } else {
                android.widget.Toast.makeText(getContext(), "Erase limit reached. Undo or reset erased areas.",
                        android.widget.Toast.LENGTH_SHORT).show();
            }
        }
        pendingErasePath.reset();
        if (listener != null) listener.endDrag();
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        invalidate();
    }

    void setMoveBackground(boolean enabled) {
        if (moveBackground == enabled) return;
        moveBackground = enabled;
        if (!enabled && draggingBackground) {
            if (listener != null) listener.endDrag();
            draggingBackground = false;
            resizeCorner = -1;
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        }
        updateBackgroundGeometry();
        updateViewport();
        invalidate();
    }

    void setMoveFrame(boolean enabled) {
        if (moveFrame == enabled) return;
        moveFrame = enabled;
        if (!enabled && draggingFrame) {
            if (listener != null) listener.endDrag();
            draggingFrame = false;
            resizeCorner = -1;
            if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        }
        updateViewport();
        invalidate();
    }

    void setSyncElements(boolean[] members) { syncElements = members; invalidate(); }

    /** Temporary selection while the non-dimming editor popup is open. */
    void setSyncPreview(boolean[] members) { syncPreview = members; invalidate(); }

    void setSyncScreenSelection(java.util.function.IntConsumer selection) {
        syncScreenSelection = selection;
        syncTap = -1;
        invalidate();
    }

    private int syncHit(float x, float y) {
        // Match visible drawing order, with the frame/background behind metrics.
        for (int order = layout.elements.length - 1; order >= 0; order--) {
            int id = order == 0 ? CustomOverlayLayout.GRAPH
                    : order <= CustomOverlayLayout.GRAPH ? order - 1 : order;
            if (id != CustomOverlayLayout.BACKGROUND && id != CustomOverlayLayout.CUSTOM_FRAME
                    && contains(layout.elements[id], x, y)) return id;
        }
        if (contains(layout.elements[CustomOverlayLayout.CUSTOM_FRAME], x, y))
            return CustomOverlayLayout.CUSTOM_FRAME;
        if (!layout.backgroundFollowsFrame() && contains(layout.elements[CustomOverlayLayout.BACKGROUND], x, y))
            return CustomOverlayLayout.BACKGROUND;
        return -1;
    }

    void setResizeSolid(boolean enabled) {
        if (resizeSolid == enabled) return;
        resizeSolid = enabled;
        if (draggingFrame) {
            draggingFrame = false; resizeCorner = -1;
            if (listener != null) listener.endDrag();
        }
        updateViewport(); invalidate();
    }

    private boolean isSolidResizing() {
        return editor && listener != null && resizeSolid && layout != null
                && layout.elements[CustomOverlayLayout.BACKGROUND].enabled
                && !layout.hasBackgroundImage() && !layout.backgroundFollowsFrame();
    }

    private android.graphics.RectF resizeBounds() {
        if (!isSolidResizing()) return frameClip;
        CustomOverlayLayout.Element e = layout.elements[CustomOverlayLayout.BACKGROUND];
        solidRect.set(e.x, e.y, e.x + e.scaledWidth(), e.y + e.scaledHeight());
        return solidRect;
    }

    private int resizeElementId() { return isSolidResizing() ? CustomOverlayLayout.BACKGROUND : CustomOverlayLayout.CUSTOM_FRAME; }

    private boolean isFrameResizing() {
        if (isSolidResizing()) return true;
        return editor && listener != null && moveFrame && layout != null && frameBitmap != null
                && layout.elements[CustomOverlayLayout.CUSTOM_FRAME].enabled
                && layout.elements[CustomOverlayLayout.CUSTOM_FRAME].imageFit == CustomOverlayLayout.IMAGE_FREE;
    }

    /** Start free mode at the visible fit-inside bounds, rather than stretching on entry. */
    void initializeFreeFrameSize(CustomOverlayLayout.Element e) {
        if (layout == null || frameBitmap == null || e.imageFit != CustomOverlayLayout.IMAGE_FIT) return;
        int left = Math.round(frameRect.left), top = Math.round(frameRect.top);
        int right = Math.round(frameRect.right), bottom = Math.round(frameRect.bottom);
        e.x = left; e.y = top;
        e.width = Math.max(1, right - left); e.height = Math.max(1, bottom - top);
        e.scalePercent = 100;
        layout.constrain(e);
    }

    private boolean isCropping() {
        return editor && listener != null && moveBackground && backgroundBitmap != null
                && layout != null && layout.hasBackgroundImage();
    }

    private void updateBackgroundGeometry() {
        if (layout == null || backgroundBitmap == null) return;
        CustomOverlayLayout.Element e = layout.elements[CustomOverlayLayout.BACKGROUND];
        float bw = e.scaledWidth(), bh = e.scaledHeight();
        CustomOverlayImageGeometry.bounds(bw, bh,
                backgroundBitmap.getWidth(), backgroundBitmap.getHeight(),
                e.imageFit, e.imageScale, e.imageX, e.imageY,
                e.imageWidthScale, e.imageHeightScale, backgroundBounds);
        backgroundImageRect.set(e.x + backgroundBounds[0], e.y + backgroundBounds[1],
                e.x + backgroundBounds[2], e.y + backgroundBounds[3]);
        backgroundImageClip.reset();
        // Keep the existing outer one-dp border visible.
        float inset = layout.showDefaultOutline && !layout.backgroundFollowsFrame() ? 1f : 0f;
        float radius = layout.backgroundFollowsFrame() ? 0f : Math.max(0f, layout.backgroundRadius() - inset);
        backgroundImageClip.addRoundRect(e.x + inset, e.y + inset, e.x + bw - inset, e.y + bh - inset,
                radius, radius, Path.Direction.CW);
        int alpha = OverlayInteractionPolicy.compensateAlpha(layout.backgroundAlpha(backgroundOpacityOverride), windowOpacity);
        backgroundImagePaint.setAlpha(alpha);
        // Extend the bundled black backdrop into the letterbox area without stretching the logo.
        // Do not paint under the bitmap: that would increase opacity when the overlay is translucent.
        extendBackground = builtInBackground && e.imageFit == CustomOverlayLayout.IMAGE_FIT
                && (backgroundImageRect.left > e.x || backgroundImageRect.top > e.y
                || backgroundImageRect.right < e.x + bw || backgroundImageRect.bottom < e.y + bh);
        backgroundExtension.reset();
        if (extendBackground) {
            backgroundExtension.setFillType(Path.FillType.EVEN_ODD);
            backgroundExtension.addRect(e.x, e.y, e.x + bw, e.y + bh, Path.Direction.CW);
            backgroundExtension.addRect(backgroundImageRect, Path.Direction.CW);
            backgroundExtensionPaint.setColor(Color.BLACK);
            backgroundExtensionPaint.setAlpha(alpha);
        }
        if (moveBackground) {
            outsideCrop.reset();
            outsideCrop.setFillType(Path.FillType.EVEN_ODD);
            outsideCrop.addRect(Math.min(e.x, backgroundImageRect.left),
                    Math.min(e.y, backgroundImageRect.top),
                    Math.max(e.x + bw, backgroundImageRect.right),
                    Math.max(e.y + bh, backgroundImageRect.bottom), Path.Direction.CW);
            outsideCrop.addRect(e.x, e.y, e.x + bw, e.y + bh, Path.Direction.CW);
        }
    }

    private int backgroundOpacityOverride = -1;
    private float windowOpacity = 1f;

    void setBackgroundOpacityOverride(int percent) {
        if (backgroundOpacityOverride == percent) return;
        backgroundOpacityOverride = percent;
        if (layout != null && backgroundBitmap != null) {
            int alpha = OverlayInteractionPolicy.compensateAlpha(layout.backgroundAlpha(percent), windowOpacity);
            backgroundImagePaint.setAlpha(alpha);
            backgroundExtensionPaint.setAlpha(alpha);
        }
        invalidate();
    }

    void setWindowOpacity(float value) {
        if (windowOpacity == value) return;
        windowOpacity = value;
        if (layout != null) {
            updateBackgroundGeometry();
            updateFrameGeometry();
        }
        invalidate();
    }

    void setOverlayFont(Typeface font) {
        fonts = new Typeface[]{Typeface.create(font, Typeface.NORMAL), Typeface.create(font, Typeface.BOLD),
                Typeface.create(font, Typeface.ITALIC), Typeface.create(font, Typeface.BOLD_ITALIC)};
        invalidate();
    }

    void configure(CustomOverlayLayout model, int accentColor, int textColor, int backgroundColor) {
        if (layout != model) {
            if (erasing) finishErase(false);
            if (polygonCount > 0 || polygonPointer) cancelPolygon();
        }
        layout = model; visualBounds = model.visualBounds();
        updateEraseGeometry();
        accent = accentColor; text = textColor; bg = backgroundColor;
        liveOutlineColor = model.outlineColor(false);
        String image = model.hasBackgroundImage()
                ? model.elements[CustomOverlayLayout.BACKGROUND].imageData : "";
        if (!java.util.Objects.equals(backgroundData, image)) {
            backgroundData = image;
            builtInBackground = OverlayIconImporter.isBuiltInBackground(getContext(), image);
            backgroundBitmap = OverlayIconImporter.renderImage(getContext(), image, true);
        }
        android.graphics.ColorFilter backgroundFilter = backgroundHueFilter.get(
                model.elements[CustomOverlayLayout.BACKGROUND].imageHue, false, 0);
        backgroundImagePaint.setColorFilter(backgroundFilter);
        ghostPaint.setColorFilter(backgroundFilter);
        updateBackgroundGeometry();
        CustomOverlayLayout.Element frame = model.elements[CustomOverlayLayout.CUSTOM_FRAME];
        String nextFrame = frame.enabled ? frame.imageData : "";
        if (!java.util.Objects.equals(frameData, nextFrame)) {
            frameData = nextFrame;
            frameBitmap = OverlayIconImporter.renderImage(nextFrame, true);
        }
        framePaint.setColorFilter(frameHueFilter.get(frame.imageHue, false, 0));
        updateFrameGeometry();
        CustomOverlayLayout.Element status = model.elements[CustomOverlayLayout.RECORDING_STATUS];
        String nextStatusImage = status.enabled ? status.imageData : "";
        if (!java.util.Objects.equals(statusImageData, nextStatusImage)) {
            statusImageData = nextStatusImage;
            statusBitmap = OverlayIconImporter.renderImage(nextStatusImage, false);
        }
        statusRecordingTint = statusBitmap == null ? null : statusRecordingFilter.get(
                status.recordingHue, status.colorizeRecording, status.recordingColor);
        statusIdleTint = statusBitmap == null ? null : statusIdleFilter.get(
                status.idleHue, status.colorizeIdle, status.idleColor);
        CustomOverlayLayout.Element charge = model.elements[CustomOverlayLayout.CHARGING_STATUS];
        String nextChargeImage = charge.enabled ? charge.imageData : "";
        if (!java.util.Objects.equals(chargingImageData, nextChargeImage)) {
            chargingImageData = nextChargeImage;
            chargingBitmap = OverlayIconImporter.renderImage(nextChargeImage, false);
        }
        chargingTint = chargingBitmap == null ? null : chargingFilter.get(charge.recordingHue, charge.colorizeRecording, charge.recordingColor);
        dischargingTint = chargingBitmap == null ? null : dischargingFilter.get(charge.idleHue, charge.colorizeIdle, charge.idleColor);
        for (int i = 0; i < imported.length; i++) {
            CustomOverlayLayout.Element e = model.elements[CustomOverlayLayout.IMPORT_START + i];
            String data = e.enabled ? e.imageData : "";
            if (!java.util.Objects.equals(importedData[i], data)) {
                importedData[i] = data;
                imported[i] = OverlayIconImporter.renderImage(data, false);
            }
            if (!java.util.Objects.equals(tintColors[i], e.customColor)) {
                tintColors[i] = e.customColor;
                imageTints[i] = e.customColor == null ? null :
                        new android.graphics.PorterDuffColorFilter(e.customColor, android.graphics.PorterDuff.Mode.SRC_IN);
            }
        }
        invalidate();
    }

    private static String readingAt(String[] values, int index) {
        return values != null && index < values.length ? values[index] : "--";
    }

    void setReadings(String[] values, List<Float> frames, boolean graphChanged) {
        // The service supplies immutable render snapshots. The graph history has
        // its own mutation flag and size; it may change with an identical snapshot.
        boolean readingsChanged = readings != values;
        int count = frames == null ? 0 : frames.size();
        boolean dirty = layout != null && layout.elements[CustomOverlayLayout.GRAPH].enabled
                && (graphChanged || historySize != count || history != frames);
        historySize = count;
        if (layout != null && readingsChanged) {
            for (int i = 0; i < CustomOverlayLayout.GRAPH; i++) {
                if (!layout.elements[i].enabled) continue;
                int index = displayReadingIndex(i);
                if (readings == null || !java.util.Objects.equals(readingAt(readings, index), readingAt(values, index))) {
                    dirty = true;
                    break;
                }
            }
            if (layout.elements[CustomOverlayLayout.BATTERY_LEVEL].enabled) {
                int index = OverlayMetricsStore.BATTERY_LEVEL_INDEX;
                dirty |= !java.util.Objects.equals(readingAt(readings, index), readingAt(values, index));
            }
            if (layout.elements[CustomOverlayLayout.BATTERY_CURRENT].enabled) {
                int index = OverlayMetricsStore.BATTERY_CURRENT_INDEX;
                dirty |= !java.util.Objects.equals(readingAt(readings, index), readingAt(values, index));
            }
            if (layout.elements[CustomOverlayLayout.POWER].enabled) {
                int index = OverlayMetricsStore.POWER_INDEX;
                dirty |= !java.util.Objects.equals(readingAt(readings, index), readingAt(values, index));
            }
            for (int id = CustomOverlayLayout.CPU_TEMP; id <= CustomOverlayLayout.SOC_TEMP; id++) {
                if (layout.elements[id].enabled) {
                    int index = CustomOverlayLayout.readingIndex(id);
                    dirty |= !java.util.Objects.equals(readingAt(readings, index), readingAt(values, index));
                }
            }
            for (int id = CustomOverlayLayout.CORE_USAGE_START; id < CustomOverlayLayout.CORE_LABEL_START; id++) {
                if (layout.elements[id].enabled) {
                    int index = CustomOverlayLayout.readingIndex(id);
                    dirty |= !java.util.Objects.equals(readingAt(readings, index), readingAt(values, index));
                }
            }
        }
        if (layout != null && layout.elements[CustomOverlayLayout.THERMAL_ICON].enabled) {
            // Re-evaluate on layout changes too; same-array checks are cheap here.
            int nextLevel = 0;
            try {
                nextLevel = ThermalStatusReader.overlayLevel(Integer.parseInt(readingAt(values, 6)));
            } catch (NumberFormatException | IndexOutOfBoundsException ignored) {}
            dirty |= nextLevel != thermalLevel;
            thermalLevel = nextLevel;
        } else {
            thermalLevel = 0;
        }
        readings = values; history = frames;
        if (dirty) invalidate();
    }

    /** Editor-only guide; never changes the actual touch rectangle or saved layout. */
    void setShowInteractionGuide(boolean show) {
        if (showInteractionGuide == show) return;
        showInteractionGuide = show;
        invalidate();
    }

    void edit(boolean showGrid, boolean snapToGrid, int selected, EditorListener callback) {
        editor = true; grid = showGrid; snap = snapToGrid; selection = selected; listener = callback;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        super.onDraw(c);
        if (layout == null) return;
        if (getWidth() <= 0 || getHeight() <= 0) return;
        updateViewport();
        if (drawScale <= 0) return;
        c.save();
        c.translate(originX, originY);
        c.scale(drawScale, drawScale);
        drawScene(c);
        c.restore();
        if (isCropping()) drawCropHandles(c);
        else if (isFrameResizing()) drawResizeHandles(c, resizeBounds(), 8);
        if (editor && eraseMode && eraseMagnifier && (erasing || polygonPointer)) drawEraseLens(c);
    }

    private void drawScene(Canvas c) {
        boolean cropping = isCropping();
        if (cropping) {
            // Show the part of the original picture outside the crop, dimmed.
            c.save();
            c.clipPath(outsideCrop);
            ghostPaint.setAlpha(90);
            c.drawBitmap(backgroundBitmap, null, backgroundImageRect, ghostPaint);
            c.restore();
        }
        if (!layout.independentInteraction) c.clipRect(0, 0, layout.width, layout.height);
        else if (!editor || listener == null) c.clipRect(visualBounds.left, visualBounds.top, visualBounds.right, visualBounds.bottom);
        boolean hasErase = !erasedBackground.isEmpty() || (erasing && !pendingErasePath.isEmpty());
        boolean fitted = frameMaskActive && layout.backgroundFollowsFrame();
        if (fitted) {
            c.save();
            c.clipRect(frameClip);
            c.clipPath(fittedFrameMask);
        }
        if (hasErase) {
            c.save();
            if (!erasedBackground.isEmpty()) c.clipOutPath(erasedBackground);
            if (erasing && !pendingErasePath.isEmpty()) c.clipOutPath(pendingErasePath);
        }
        if (layout.hasBackgroundImage() && backgroundBitmap != null) {
            c.save();
            c.clipPath(backgroundImageClip);
            if (extendBackground) c.drawPath(backgroundExtension, backgroundExtensionPaint);
            c.drawBitmap(backgroundBitmap, null, backgroundImageRect, backgroundImagePaint);
            c.restore();
        } else if (editor || layout.hasBackgroundImage() || layout.independentInteraction) {
            // Corrupt/unsupported images fall back to the saved solid color.
            paint.setStyle(Paint.Style.FILL);
            int color = layout.backgroundColor(editor ? -1 : backgroundOpacityOverride);
            if (!editor) color = (color & 0xffffff) | (OverlayInteractionPolicy.compensateAlpha(color >>> 24, windowOpacity) << 24);
            paint.setColor(color);
            float radius = fitted ? 0f : layout.backgroundRadius();
            CustomOverlayLayout.Element back = layout.elements[CustomOverlayLayout.BACKGROUND];
            c.drawRoundRect(back.x, back.y, back.x + back.scaledWidth(), back.y + back.scaledHeight(), radius, radius, paint);
        }
        if (hasErase) c.restore();
        if (fitted) c.restore();
        drawImportedFrame(c);
        if (editor || layout.independentInteraction) {
            int outline = editor ? layout.outlineColor(false) : liveOutlineColor;
            if (outline != 0) {
                CustomOverlayLayout.Element back = layout.elements[CustomOverlayLayout.BACKGROUND];
                float left = back.enabled ? back.x : layout.touchX;
                float top = back.enabled ? back.y : layout.touchY;
                float right = left + (back.enabled ? back.scaledWidth() : layout.width);
                float bottom = top + (back.enabled ? back.scaledHeight() : layout.height);
                float radius = Math.max(0, layout.backgroundRadius() - .5f);
                paint.setColor(outline);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1f);
                c.drawRoundRect(left + .5f, top + .5f, right - .5f, bottom - .5f, radius, radius, paint);
                paint.setStyle(Paint.Style.FILL);
            }
            if (editor && listener != null && showInteractionGuide
                    && (layout.independentInteraction || outline == 0)) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1f);
                paint.setColor(0xff7d91a6);
                c.drawRect(layout.touchX + .5f, layout.touchY + .5f,
                        layout.touchX + layout.width - .5f, layout.touchY + layout.height - .5f, paint);
                paint.setStyle(Paint.Style.FILL);
            }
            if (editor && grid && !cropping) {
                paint.setColor(0x22ffffff); paint.setStrokeWidth(0.5f);
                int gw = layout.workspaceWidth(), gh = layout.workspaceHeight();
                for (int x = 0; x < gw; x += 5) c.drawLine(x, 0, x, gh, paint);
                for (int y = 0; y < gh; y += 5) c.drawLine(0, y, gw, y, paint);
            }
        }
        for (int order = 0; order < layout.elements.length; order++) {
            int i = order == 0 ? CustomOverlayLayout.GRAPH
                    : order <= CustomOverlayLayout.GRAPH ? order - 1 : order;
            CustomOverlayLayout.Element e = layout.elements[i];
            if (!e.enabled || i == CustomOverlayLayout.BACKGROUND || i == CustomOverlayLayout.CUSTOM_FRAME
                    || (i == CustomOverlayLayout.RECORDING_STATUS && !e.statusVisible(statusRecording))) continue;
            c.save();
            // Transform the whole element, including glyphs, icons, graph stroke and bounds.
            c.translate(e.x, e.y);
            c.scale(e.scale(), e.scale());
            c.translate(-e.x, -e.y);
            c.clipRect(e.x, e.y, e.x + e.width, e.y + e.height);
            paint.setColor(e.color(accent, text));
            if (i == CustomOverlayLayout.GRAPH) {
                drawGraph(c, e);
            } else if (i == CustomOverlayLayout.RECORDING_STATUS) {
                drawRecordingStatus(c, e);
            } else if (i == CustomOverlayLayout.CHARGING_STATUS) {
                drawChargingStatus(c, e);
            } else if (CustomOverlayLayout.isDecoration(i)) {
                paint.setStyle(Paint.Style.FILL);
                if (e.decoration == CustomOverlayLayout.DOT) {
                    c.drawCircle(e.x + e.width / 2f, e.y + e.height / 2f,
                            Math.min(e.width, e.height) / 2f, paint);
                } else {
                    c.drawRect(e.x, e.y, e.x + e.width, e.y + e.height, paint);
                }
            } else if (i == CustomOverlayLayout.THERMAL_ICON) {
                drawThermalIcon(c, e);
            } else if (CustomOverlayLayout.isImportedIcon(i)) {
                int index = i - CustomOverlayLayout.IMPORT_START;
                android.graphics.Bitmap bitmap = imported[index];
                if (bitmap != null) {
                    float side = Math.min(e.width, e.height);
                    float factor = Math.min(side / bitmap.getWidth(), side / bitmap.getHeight());
                    float w = bitmap.getWidth() * factor, h = bitmap.getHeight() * factor;
                    float left = e.x + (e.width - w) / 2f;
                    float top = e.y + (e.height - h) / 2f;
                    imageRect.set(left, top, left + w, top + h);
                    imagePaint.setColorFilter(imageTints[index]);
                    c.drawBitmap(bitmap, null, imageRect, imagePaint);
                }
            } else if (layout.usesIcon(i)) {
                int index = i - (CustomOverlayLayout.isIcon(i)
                        ? CustomOverlayLayout.ICON_START : CustomOverlayLayout.LABEL_START);
                android.graphics.drawable.Drawable icon = icons[index];
                if (icon != null) {
                    int color = e.color(accent, text);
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
                String value = CustomOverlayLayout.isTextLabel(i) ? e.label
                        : i == CustomOverlayLayout.DISPLAY_RESOLUTION ? (editor ? CustomOverlayLayout.previewValue(i) : displayResolution)
                        : i == CustomOverlayLayout.SURFACE_RESOLUTION ? (editor ? CustomOverlayLayout.previewValue(i) : surfaceResolution)
                        : i == CustomOverlayLayout.SESSION_DURATION ? (editor ? CustomOverlayLayout.previewValue(i) : sessionDuration)
                        : i == CustomOverlayLayout.SCREEN_REFRESH_RATE ? (editor ? CustomOverlayLayout.previewValue(i) : displayRefreshRate)
                        : i == CustomOverlayLayout.NETWORK_LATENCY ? (editor ? "24 ms" : internetLatency)
                        : editor ? (i == CustomOverlayLayout.RAM && ramGb ? "6.2 GB" : CustomOverlayLayout.previewValue(i))
                        : readingAt(readings, displayReadingIndex(i));
                if (value != null) {
                    Typeface font = fonts[(e.bold ? 1 : 0) + (e.italic ? 2 : 0)];
                    paint.setTypeface(font);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setTextAlign(e.align == 1 ? Paint.Align.CENTER
                            : e.align == 2 ? Paint.Align.RIGHT : Paint.Align.LEFT);
                    float x = e.x + (e.align == 1 ? e.width / 2f : e.align == 2 ? e.width : 0);
                    OverlayTextCache cache = textCaches[i];
                    if (cache == null) textCaches[i] = cache = new OverlayTextCache();
                    String display = cache.display(e.prefix, value);
                    // Geometry and font are part of the key, including editor
                    // changes. Position, color and alignment do not affect fit.
                    if (cache.needsFit(display, font, e.size, e.width, e.height)) {
                        paint.setTextSize(e.size);
                        float measured = paint.measureText(display);
                        float fontHeight = paint.descent() - paint.ascent();
                        float fit = Math.min(1f, Math.min(e.width / Math.max(1f, measured + 1f),
                                e.height / Math.max(1f, fontHeight)));
                        if (fit < 1f) paint.setTextSize(e.size * fit);
                        cache.fitApplied(display, font, e.size, e.width, e.height,
                                paint.getTextSize(), paint.descent(), paint.ascent());
                    } else {
                        paint.setTextSize(cache.fittedSize());
                    }
                    // Keep the original floating-point evaluation order.
                    float y = e.y + (e.height - cache.descent() - cache.ascent()) / 2f;
                    c.drawText(display, x, y, paint);
                }
            }
            c.restore();
        }
        if (editor && syncPreview != null) {
            paint.setColor(accent);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(.8f, 1.5f / drawScale));
            for (int i = 0; i < layout.elements.length; i++) {
                if (!layout.groupMember(syncPreview, i)) continue;
                CustomOverlayLayout.Element member = layout.elements[i];
                c.drawRect(member.x, member.y, member.x + member.scaledWidth(), member.y + member.scaledHeight(), paint);
            }
            paint.setStyle(Paint.Style.FILL);
        }
        if (editor && syncPreview == null && !eraseMode && !cropping && !isFrameResizing() && selection >= 0 && layout.groupMember(syncElements, selection)) {
            paint.setColor(accent); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(.8f);
            for (int i = 0; i < layout.elements.length; i++) {
                if (i == selection || !layout.groupMember(syncElements, i)) continue;
                CustomOverlayLayout.Element member = layout.elements[i];
                c.drawRect(member.x, member.y, member.x + member.scaledWidth(), member.y + member.scaledHeight(), paint);
            }
            paint.setStyle(Paint.Style.FILL);
        }
        if (editor && syncPreview == null && !eraseMode && !cropping && !isFrameResizing() && selection >= 0 && selection < layout.elements.length
                && layout.elements[selection].enabled) {
            CustomOverlayLayout.Element e = layout.elements[selection];
            paint.setColor(accent); paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(0.8f);
            float inset = Math.min(0.4f, Math.min(e.scaledWidth(), e.scaledHeight()) / 4f);
            c.drawRect(e.x + inset, e.y + inset, e.x + e.scaledWidth() - inset,
                    e.y + e.scaledHeight() - inset, paint);
            paint.setStyle(Paint.Style.FILL);
            float handle = Math.min(3f / drawScale, Math.min(e.scaledWidth(), e.scaledHeight()) / 4f);
            float left = e.x + inset, right = e.x + e.scaledWidth() - inset;
            float top = e.y + inset, bottom = e.y + e.scaledHeight() - inset;
            c.drawRect(left, top, left + handle, top + handle, paint);
            c.drawRect(right - handle, top, right, top + handle, paint);
            c.drawRect(left, bottom - handle, left + handle, bottom, paint);
            c.drawRect(right - handle, bottom - handle, right, bottom, paint);
        }
        if (erasing && !pendingErasePath.isEmpty()) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f / drawScale);
            paint.setColor(accent | 0xff000000);
            c.drawPath(pendingErasePath, paint);
            paint.setStyle(Paint.Style.FILL);
        }
        drawPolygonGuide(c);
    }

    /** Render the same cached scene at a second scale only during active erasing. */
    private void drawEraseLens(Canvas c) {
        float density = getResources().getDisplayMetrics().density;
        float radius = Math.min(44f * density, Math.min(getWidth(), getHeight()) * .23f);
        if (radius < 4f) return;
        float fingerX = originX + pointerX * drawScale, fingerY = originY + pointerY * drawScale;
        float margin = 4f * density;
        float cx = Math.max(radius + margin, Math.min(getWidth() - radius - margin, fingerX));
        float cy = fingerY - radius - 24f * density;
        if (cy - radius < margin) cy = fingerY + radius + 24f * density;
        cy = Math.max(radius + margin, Math.min(getHeight() - radius - margin, cy));
        if (lensClip == null) lensClip = new Path();
        if (lensPaint == null) lensPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        lensClip.reset();
        lensClip.addCircle(cx, cy, radius, Path.Direction.CW);
        c.save();
        c.clipPath(lensClip);
        c.drawColor(0xff0a1018);
        c.translate(cx, cy);
        c.scale(drawScale * 2.5f, drawScale * 2.5f);
        c.translate(-pointerX, -pointerY);
        drawScene(c);
        c.restore();
        lensPaint.setStyle(Paint.Style.STROKE);
        lensPaint.setStrokeWidth(2f * density);
        lensPaint.setColor(Color.WHITE);
        c.drawCircle(cx, cy, radius, lensPaint);
        lensPaint.setStrokeWidth(density);
        lensPaint.setColor(Color.BLACK);
        c.drawLine(cx - 7*density, cy, cx + 7*density, cy, lensPaint);
        c.drawLine(cx, cy - 7*density, cx, cy + 7*density, lensPaint);
        lensPaint.setColor(Color.WHITE);
        c.drawLine(cx - 5*density, cy, cx + 5*density, cy, lensPaint);
        c.drawLine(cx, cy - 5*density, cx, cy + 5*density, lensPaint);
    }

    void setRecordingStatus(boolean recording) {
        if (statusRecording == recording) return;
        statusRecording = recording;
        if (layout != null && layout.elements[CustomOverlayLayout.RECORDING_STATUS].enabled) invalidate();
    }

    void setPreviewCharging(boolean value) {
        if (previewCharging == value) return;
        previewCharging = value;
        invalidate();
    }

    private void drawChargingStatus(Canvas canvas, CustomOverlayLayout.Element e) {
        String value = editor ? (previewCharging ? "Charging" : "Discharging")
                : readingAt(readings, OverlayMetricsStore.CHARGING_STATUS_INDEX);
        boolean known = !"--".equals(value);
        boolean charging = "Charging".equals(value) || "Full".equals(value);
        if (known && !charging && e.hideWhenIdle) return;
        int alpha = OverlayInteractionPolicy.compensateAlpha(e.opacity, windowOpacity);
        if (alpha == 0) return;
        if (chargingBitmap != null && known) {
            float factor = Math.min(e.width / (float) chargingBitmap.getWidth(), e.height / (float) chargingBitmap.getHeight());
            float w = chargingBitmap.getWidth() * factor, h = chargingBitmap.getHeight() * factor;
            float left = e.x + (e.width - w) / 2f, top = e.y + (e.height - h) / 2f;
            statusImageRect.set(left, top, left + w, top + h);
            statusImagePaint.setAlpha(alpha);
            statusImagePaint.setColorFilter(charging ? chargingTint : dischargingTint);
            canvas.drawBitmap(chargingBitmap, null, statusImageRect, statusImagePaint);
            return;
        }
        paint.setStyle(Paint.Style.FILL);
        paint.setColor((e.statusColor(charging) & 0xffffff) | (alpha << 24));
        paint.setTypeface(fonts[(e.bold ? 1 : 0) + (e.italic ? 2 : 0)]);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(e.size);
        float fit = Math.min(1f, Math.min(e.width / Math.max(1f, paint.measureText(value) + 1),
                e.height / Math.max(1f, paint.descent() - paint.ascent())));
        paint.setTextSize(e.size * fit);
        canvas.drawText(value, e.x + e.width / 2f,
                e.y + e.height / 2f - (paint.ascent() + paint.descent()) / 2f, paint);
    }

    private void drawRecordingStatus(Canvas canvas, CustomOverlayLayout.Element e) {
        int alpha = OverlayInteractionPolicy.compensateAlpha(e.opacity, windowOpacity);
        if (alpha == 0) return;
        if (statusBitmap == null) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor((e.statusColor(statusRecording) & 0xffffff) | (alpha << 24));
            canvas.drawCircle(e.x + e.width / 2f, e.y + e.height / 2f,
                    Math.min(e.width, e.height) / 2f, paint);
            return;
        }
        float factor = Math.min(e.width / (float) statusBitmap.getWidth(),
                e.height / (float) statusBitmap.getHeight());
        float w = statusBitmap.getWidth() * factor, h = statusBitmap.getHeight() * factor;
        float left = e.x + (e.width - w) / 2f, top = e.y + (e.height - h) / 2f;
        statusImageRect.set(left, top, left + w, top + h);
        statusImagePaint.setAlpha(alpha);
        statusImagePaint.setColorFilter(statusRecording ? statusRecordingTint : statusIdleTint);
        canvas.drawBitmap(statusBitmap, null, statusImageRect, statusImagePaint);
    }

    void setRecordingOutline(boolean recording) {
        if (layout == null || !layout.independentInteraction) return;
        int next = layout.outlineColor(recording);
        if (liveOutlineColor != next) {
            liveOutlineColor = next;
            invalidate();
        }
    }

    /** Initialize free mode from the already-rendered image, not a new preset. */
    void initializeFreeImageSize(CustomOverlayLayout.Element e) {
        if (layout == null || backgroundBitmap == null) {
            e.imageWidthScale = e.imageHeightScale = 100;
            return;
        }
        e.imageWidthScale = CustomOverlayImageGeometry.freeScale(backgroundImageRect.width(), e.scaledWidth());
        e.imageHeightScale = CustomOverlayImageGeometry.freeScale(backgroundImageRect.height(), e.scaledHeight());
    }

    private boolean freeImageResize() {
        return layout.elements[CustomOverlayLayout.BACKGROUND].imageFit == CustomOverlayLayout.IMAGE_FREE;
    }

    private void drawCropHandles(Canvas c) {
        drawResizeHandles(c, backgroundImageRect, freeImageResize() ? 8 : 4);
    }

    private void drawResizeHandles(Canvas c, android.graphics.RectF rect, int count) {
        float density = getResources().getDisplayMetrics().density;
        float left = originX + rect.left * drawScale;
        float top = originY + rect.top * drawScale;
        float right = originX + rect.right * drawScale;
        float bottom = originY + rect.bottom * drawScale;
        // White fixed crop frame; accent outline and circular handles for the image.
        cropPaint.setStyle(Paint.Style.STROKE);
        cropPaint.setStrokeWidth(1.5f * density);
        cropPaint.setColor(0xffffffff);
        CustomOverlayLayout.Element back = layout.elements[CustomOverlayLayout.BACKGROUND];
        float bx = isCropping() ? back.x : layout.touchX, by = isCropping() ? back.y : layout.touchY;
        float bw = isCropping() ? back.scaledWidth() : layout.width, bh = isCropping() ? back.scaledHeight() : layout.height;
        c.drawRect(originX + bx * drawScale, originY + by * drawScale,
                originX + (bx + bw) * drawScale, originY + (by + bh) * drawScale, cropPaint);
        cropPaint.setColor(accent | 0xff000000);
        c.drawRect(left, top, right, bottom, cropPaint);
        float radius = 6f * density;
        for (int corner = 0; corner < count; corner++) {
            float x = left + (right - left) * CustomOverlayImageGeometry.handleX(corner);
            float y = top + (bottom - top) * CustomOverlayImageGeometry.handleY(corner);
            cropPaint.setStyle(Paint.Style.FILL);
            cropPaint.setColor(Color.WHITE);
            c.drawCircle(x, y, radius, cropPaint);
            cropPaint.setStyle(Paint.Style.STROKE);
            cropPaint.setColor(accent | 0xff000000);
            c.drawCircle(x, y, radius, cropPaint);
        }
        cropPaint.setStyle(Paint.Style.FILL);
    }

    private int hitCropCorner(float x, float y) {
        return hitResizeHandle(x, y, backgroundImageRect, freeImageResize() ? 8 : 4);
    }

    private int hitResizeHandle(float x, float y, android.graphics.RectF rect, int count) {
        // Small frames must retain a usable interior drag target.
        float target = 24f * getResources().getDisplayMetrics().density;
        if (rect == frameClip || rect == solidRect)
            target = Math.min(target, Math.min(rect.width(), rect.height()) * drawScale / 3f);
        float best = target * target;
        int hit = -1;
        for (int corner = 0; corner < count; corner++) {
            float cx = originX + (rect.left + rect.width()
                    * CustomOverlayImageGeometry.handleX(corner)) * drawScale;
            float cy = originY + (rect.top + rect.height()
                    * CustomOverlayImageGeometry.handleY(corner)) * drawScale;
            float dx = x - cx, dy = y - cy;
            float dist = dx * dx + dy * dy;
            if (dist < best) { best = dist; hit = corner; }
        }
        return hit;
    }

    private void drawThermalIcon(Canvas c, CustomOverlayLayout.Element e) {
        // Same battery/flame resources and warning thresholds as Classic/Strip.
        int level = thermalLevel;
        boolean warning = level > 0;
        android.graphics.drawable.Drawable drawable = warning ? thermalFlame : thermalBattery;
        if (drawable == null) return;
        int color = warning ? (level == 1 ? 0xffff9800 : 0xfff44336) : e.color(accent, text);
        if (warning && color != thermalFlameColor) {
            drawable.setTint(color);
            thermalFlameColor = color;
        } else if (!warning && color != thermalBatteryColor) {
            drawable.setTint(color);
            thermalBatteryColor = color;
        }
        int side = Math.min(e.size, Math.min(e.width, e.height));
        c.translate(e.x + (e.width - side) / 2f, e.y + (e.height - side) / 2f);
        drawable.setBounds(0, 0, side, side);
        drawable.draw(c);
    }

    private void drawGraph(Canvas c, CustomOverlayLayout.Element e) {
        int n = editor ? PREVIEW_GRAPH.length : history == null ? 0
                : Math.min(history.size(), GRAPH_CAPACITY);
        if (n < 2) return;
        int capacity = editor ? PREVIEW_GRAPH.length : GRAPH_CAPACITY;
        int color = e.color(accent, text);
        float bottom = e.y + e.height;
        float range = e.graphRange;
        if (graphCache.changed(history, editor ? PREVIEW_GRAPH : null, n,
                e.x, e.y, e.width, e.height, range)) {
            float minY = bottom;
            for (int i = 0; i < n; i++) {
                float ms = editor ? PREVIEW_GRAPH[i] : GraphPathCache.valueAt(history, i);
                graphX[i] = e.x + CustomOverlayGraphGeometry.graphX(i, e.width, capacity);
                if (!GraphSegments.valid(ms)) {
                    graphY[i] = Float.NaN;
                    continue;
                }
                graphY[i] = bottom - Math.min(range, ms) / range * e.height;
                minY = Math.min(minY, graphY[i]);
            }
            GraphSegments.build(graph, graphFill, graphX, graphY, n, bottom, sharpGraph ? GraphSegments.STRAIGHT : GraphSegments.CUBIC);
            graphMinY = minY;
        }
        float minY = graphMinY;
        if (minY < bottom) {
            float glowEnd = range == 20f ? Math.min(bottom, minY + 16f) : bottom;
            int glowColor = (color & 0x00ffffff) | (range == 20f ? 0xaf000000 : 0x5a000000);
            if (cachedGraphGradient == null || glowColor != cachedGraphColor) {
                cachedGraphGradient = new android.graphics.LinearGradient(0, 0, 0, 1,
                        glowColor, color & 0x00ffffff,
                        android.graphics.Shader.TileMode.CLAMP);
                fillPaint.setShader(cachedGraphGradient);
                cachedGraphColor = glowColor;
                cachedGlowTop = Float.NaN;
                cachedGlowBottom = Float.NaN;
            }
            if (minY != cachedGlowTop || glowEnd != cachedGlowBottom) {
                graphGradientMatrix.setScale(1f, Math.max(0.001f, glowEnd - minY));
                graphGradientMatrix.postTranslate(0f, minY);
                cachedGraphGradient.setLocalMatrix(graphGradientMatrix);
                cachedGlowTop = minY;
                cachedGlowBottom = glowEnd;
            }
            c.drawPath(graphFill, fillPaint);
        }
        graphPaint.setColor(color);
        if (graphGuide) GraphSegments.guide(c, graphPaint, e.x, bottom, e.width, e.height, range);
        c.drawPath(graph, graphPaint);
        if (!editor) GraphSegments.markClipped(c, graphPaint, history, graphX, n, range, e.y);
    }

    /** Only called on permanently dismissed preview views, never on live detach. */
    void releasePreviewResources() {
        listener = null;
        syncScreenSelection = null;
        syncPreview = null;
        layout = null;
        backgroundBitmap = frameBitmap = statusBitmap = chargingBitmap = null;
        fittedMaskSource = null;
        sourceFrameMask = null;
        fittedFrameMask = null;
        java.util.Arrays.fill(imported, null);
        java.util.Arrays.fill(importedData, null);
        backgroundData = frameData = statusImageData = chargingImageData = null;
        invalidate();
    }

    private void updateFrameGeometry() {
        CustomOverlayLayout.Element frame = layout.elements[CustomOverlayLayout.CUSTOM_FRAME];
        if (!frame.enabled || frameBitmap == null) {
            frameMaskActive = false;
            fittedMaskSource = null;
            sourceFrameMask = null;
            return;
        }
        float w = frame.scaledWidth(), h = frame.scaledHeight();
        float drawW = w, drawH = h;
        if (frame.imageFit != CustomOverlayLayout.IMAGE_STRETCH && frame.imageFit != CustomOverlayLayout.IMAGE_FREE) {
            float sx = w / frameBitmap.getWidth(), sy = h / frameBitmap.getHeight();
            float scale = frame.imageFit == CustomOverlayLayout.IMAGE_FILL
                    ? Math.max(sx, sy) : Math.min(sx, sy);
            drawW = frameBitmap.getWidth() * scale;
            drawH = frameBitmap.getHeight() * scale;
        }
        float left = frame.x + (w - drawW) / 2f, top = frame.y + (h - drawH) / 2f;
        frameRect.set(left, top, left + drawW, top + drawH);
        frameClip.set(frame.x, frame.y, frame.x + w, frame.y + h);
        framePaint.setAlpha(OverlayInteractionPolicy.compensateAlpha(frame.opacity, windowOpacity));
        updateFittedFrameMask();
    }

    private void updateFittedFrameMask() {
        frameMaskActive = false;
        if (!layout.backgroundFollowsFrame() || frameBitmap == null) {
            fittedMaskSource = null;
            sourceFrameMask = null;
            return;
        }
        if (fittedMaskSource != frameBitmap) {
            fittedMaskSource = frameBitmap;
            sourceFrameMask = FrameInteriorMask.shared(frameBitmap);
        }
        if (sourceFrameMask == null || sourceFrameMask.isEmpty()) return;
        if (fittedFrameMask == null) fittedFrameMask = new Path();
        if (fittedMaskMatrix == null) fittedMaskMatrix = new android.graphics.Matrix();
        fittedMaskMatrix.setScale(frameRect.width() / frameBitmap.getWidth(), frameRect.height() / frameBitmap.getHeight());
        fittedMaskMatrix.postTranslate(frameRect.left, frameRect.top);
        sourceFrameMask.transform(fittedMaskMatrix, fittedFrameMask);
        frameMaskActive = true;
        updateBackgroundGeometry();
        updateEraseGeometry();
    }

    private void drawImportedFrame(Canvas canvas) {
        CustomOverlayLayout.Element frame = layout.elements[CustomOverlayLayout.CUSTOM_FRAME];
        if (!frame.enabled || frameBitmap == null || frame.opacity == 0) return;
        // Geometry and paint are cached; only crop-to-fill needs a clip.
        boolean crop = frame.imageFit == CustomOverlayLayout.IMAGE_FILL;
        if (crop) { canvas.save(); canvas.clipRect(frameClip); }
        canvas.drawBitmap(frameBitmap, null, frameRect, framePaint);
        if (crop) canvas.restore();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!editor || layout == null) return false;
        if (listener == null) return super.onTouchEvent(event);
        updateViewport();
        float x = (event.getX() - originX) / drawScale;
        float y = (event.getY() - originY) / drawScale;
        // Explicit pan takes precedence over every editing gesture.
        if (panMode || panning) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    panning = true;
                    lastTouchX = event.getX(); lastTouchY = event.getY();
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (panning) {
                        panX += event.getX() - lastTouchX; panY += event.getY() - lastTouchY;
                        lastTouchX = event.getX(); lastTouchY = event.getY();
                        updateViewport(); invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_POINTER_DOWN:
                    panning = false;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    return true;
                default: return true;
            }
        }
        // While selecting from the screen, tap only: never enter drag/erase/resize.
        // The explicit Pan tool above remains usable for reaching offscreen elements.
        if (syncScreenSelection != null) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    syncTap = syncHit(x, y);
                    syncDownX = event.getX(); syncDownY = event.getY();
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float slop = android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop();
                    if (Math.abs(event.getX() - syncDownX) > slop || Math.abs(event.getY() - syncDownY) > slop)
                        syncTap = -1;
                    return true;
                case MotionEvent.ACTION_UP:
                    int hit = syncTap;
                    syncTap = -1;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    if (hit >= 0 && hit == syncHit(x, y)) {
                        syncScreenSelection.accept(hit);
                        performClick();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_POINTER_DOWN:
                    syncTap = -1;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    return true;
                default: return true;
            }
        }
        if (eraseMode && eraseShape == BackgroundEraseMask.POLYGON) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    polygonPointer = true;
                    pointerX = x; pointerY = y;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (polygonPointer) {
                        pointerX = x; pointerY = y;
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (polygonPointer) {
                        polygonPointer = false;
                        addPolygonPoint(x, y);
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                        performClick();
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_POINTER_DOWN:
                    polygonPointer = false;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    invalidate();
                    return true;
                default: return true;
            }
        }
        if (eraseMode) {
            pointerX = x; pointerY = y;
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: return beginErase(x, y);
                case MotionEvent.ACTION_MOVE:
                    if (erasing) continueErase(x, y);
                    return true;
                case MotionEvent.ACTION_UP:
                    if (erasing) continueErase(x, y);
                    finishErase(true);
                    performClick();
                    return true;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_POINTER_DOWN:
                    finishErase(false);
                    return true;
                default: return true;
            }
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                panning = panMode && previewZoom > 1f;
                dragging = false;
                draggingBackground = draggingFrame = false;
                resizeCorner = -1;
                if (isFrameResizing()) {
                    android.graphics.RectF bounds = resizeBounds();
                    resizeCorner = hitResizeHandle(event.getX(), event.getY(), bounds, 8);
                    if (resizeCorner < 0 && !bounds.contains(x, y)) return false;
                    CustomOverlayLayout.Element frame = layout.elements[resizeElementId()];
                    draggingFrame = true;
                    dragX = x; dragY = y;
                    frameStartLeft = frame.x; frameStartTop = frame.y;
                    frameStartWidth = Math.max(1, Math.round(frame.scaledWidth()));
                    frameStartHeight = Math.max(1, Math.round(frame.scaledHeight()));
                    frameStartScale = frame.scalePercent;
                    startX = frame.width; startY = frame.height;
                    listener.beginDrag();
                    setParentInterceptDisallowed(true);
                    return true;
                }
                if (isCropping()) {
                    resizeCorner = hitCropCorner(event.getX(), event.getY());
                    if (resizeCorner < 0 && !backgroundImageRect.contains(x, y)
                            && !contains(layout.elements[CustomOverlayLayout.BACKGROUND], x, y)) return false;
                    draggingBackground = true;
                    CustomOverlayLayout.Element background = layout.elements[CustomOverlayLayout.BACKGROUND];
                    dragX = x; dragY = y;
                    startImageX = background.imageX; startImageY = background.imageY;
                    startImageScale = background.imageScale;
                    startImageWidthScale = background.imageWidthScale;
                    startImageHeightScale = background.imageHeightScale;
                    startImageLeft = backgroundImageRect.left - background.x;
                    startImageTop = backgroundImageRect.top - background.y;
                    startImageWidth = backgroundImageRect.width();
                    startImageHeight = backgroundImageRect.height();
                    listener.beginDrag();
                    setParentInterceptDisallowed(true);
                    return true;
                }
                if (!panning) {
                    int hit = -1;
                    if (selection >= 0 && selection != CustomOverlayLayout.BACKGROUND
                            && selection != CustomOverlayLayout.CUSTOM_FRAME && contains(layout.elements[selection], x, y)) hit = selection;
                    else for (int order = layout.elements.length - 1; order >= 0; order--) {
                        int i = order == 0 ? CustomOverlayLayout.GRAPH
                                : order <= CustomOverlayLayout.GRAPH ? order - 1 : order;
                        if (i != CustomOverlayLayout.BACKGROUND && i != CustomOverlayLayout.CUSTOM_FRAME
                                && contains(layout.elements[i], x, y)) { hit = i; break; }
                    }
                    if (hit < 0 && contains(layout.elements[CustomOverlayLayout.CUSTOM_FRAME], x, y))
                        hit = CustomOverlayLayout.CUSTOM_FRAME;
                    if (hit < 0) {
                        if (previewZoom <= 1f && contains(layout.elements[CustomOverlayLayout.BACKGROUND], x, y)) {
                            listener.changed(CustomOverlayLayout.BACKGROUND);
                            return true;
                        }
                        if (previewZoom <= 1f) return false;
                        panning = true; // Empty preview space can always be used to pan.
                    } else {
                        selection = hit;
                        dragX = x; dragY = y;
                        startX = layout.elements[hit].x; startY = layout.elements[hit].y;
                        groupStartX = layout.groupMember(syncElements, hit) ? layout.groupPositions(true) : null;
                        groupStartY = groupStartX == null ? null : layout.groupPositions(false);
                        dragging = true;
                        listener.beginDrag();
                        listener.changed(selection);
                    }
                }
                lastTouchX = event.getX(); lastTouchY = event.getY();
                setParentInterceptDisallowed(true);
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (draggingFrame) {
                    int id = resizeElementId();
                    CustomOverlayLayout.Element frame = layout.elements[id];
                    CustomOverlayImageGeometry.resizeFrame(layout.workspaceWidth(), layout.workspaceHeight(),
                            frameStartLeft, frameStartTop, frameStartWidth, frameStartHeight,
                            resizeCorner, x - dragX, y - dragY, snap, resizedImage);
                    frame.x = resizedImage[0]; frame.y = resizedImage[1];
                    if (resizeCorner >= 0 && (resizedImage[2] != frameStartWidth
                            || resizedImage[3] != frameStartHeight)) {
                        // Bake the old scale into the visible size when freely resizing.
                        frame.width = resizedImage[2]; frame.height = resizedImage[3];
                        frame.scalePercent = 100;
                    } else {
                        frame.width = startX; frame.height = startY;
                        frame.scalePercent = frameStartScale;
                    }
                    layout.constrain(frame);
                    if (id == CustomOverlayLayout.BACKGROUND) { updateBackgroundGeometry(); updateEraseGeometry(); }
                    else updateFrameGeometry();
                    listener.changed(id);
                    invalidate();
                    return true;
                }
                if (draggingBackground) {
                    CustomOverlayLayout.Element background = layout.elements[CustomOverlayLayout.BACKGROUND];
                    if (resizeCorner >= 0 && freeImageResize()) {
                        CustomOverlayImageGeometry.resizeFree(background.scaledWidth(), background.scaledHeight(),
                                startImageLeft, startImageTop, startImageWidth, startImageHeight,
                                startImageWidthScale, startImageHeightScale, startImageX, startImageY,
                                resizeCorner, x - dragX, y - dragY, resizedImage);
                        background.imageWidthScale = resizedImage[0];
                        background.imageHeightScale = resizedImage[1];
                        background.imageX = resizedImage[2];
                        background.imageY = resizedImage[3];
                    } else if (resizeCorner >= 0) {
                        CustomOverlayImageGeometry.resize(background.scaledWidth(), background.scaledHeight(),
                                startImageLeft, startImageTop, startImageWidth, startImageHeight,
                                startImageScale, startImageX, startImageY, resizeCorner,
                                x - dragX, y - dragY, resizedImage);
                        background.imageScale = resizedImage[0];
                        background.imageX = resizedImage[1];
                        background.imageY = resizedImage[2];
                    } else {
                        background.imageX = CustomOverlayImageGeometry.drag(startImageX, x - dragX,
                                background.scaledWidth() - startImageWidth);
                        background.imageY = CustomOverlayImageGeometry.drag(startImageY, y - dragY,
                                background.scaledHeight() - startImageHeight);
                    }
                    updateBackgroundGeometry();
                    listener.changed(CustomOverlayLayout.BACKGROUND);
                    invalidate();
                    return true;
                }
                if (panning) {
                    panX += event.getX() - lastTouchX;
                    panY += event.getY() - lastTouchY;
                    lastTouchX = event.getX(); lastTouchY = event.getY();
                    updateViewport();
                    invalidate();
                    return true;
                }
                if (!dragging || selection < 0) return false;
                CustomOverlayLayout.Element e = layout.elements[selection];
                int nextX = Math.round(startX + x - dragX), nextY = Math.round(startY + y - dragY);
                if (snap) { nextX = Math.round(nextX / 5f) * 5; nextY = Math.round(nextY / 5f) * 5; }
                if (groupStartX != null && layout.groupMember(syncElements, selection)) {
                    layout.moveGroup(syncElements, groupStartX, groupStartY, nextX - startX, nextY - startY);
                    updateFrameGeometry(); updateBackgroundGeometry(); updateEraseGeometry();
                } else { e.x = nextX; e.y = nextY; layout.constrain(e); }
                if (selection == CustomOverlayLayout.CUSTOM_FRAME) updateFrameGeometry();
                if (selection == CustomOverlayLayout.BACKGROUND) { updateBackgroundGeometry(); updateEraseGeometry(); }
                listener.changed(selection);
                invalidate();
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                // Do not let a second pointer jump the active element.
                if (dragging || draggingBackground || draggingFrame) listener.endDrag();
                dragging = draggingBackground = draggingFrame = false;
                resizeCorner = -1;
                panning = false;
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging || draggingBackground || draggingFrame) listener.endDrag();
                dragging = panning = draggingBackground = draggingFrame = false;
                resizeCorner = -1;
                invalidate();
                setParentInterceptDisallowed(false);
                if (event.getActionMasked() == MotionEvent.ACTION_UP) performClick();
                return true;
            default: return true;
        }
    }

    private void setParentInterceptDisallowed(boolean disallow) {
        android.view.ViewParent parent = getParent();
        if (parent != null) parent.requestDisallowInterceptTouchEvent(disallow);
    }

    @Override public boolean performClick() { super.performClick(); return true; }

    private static boolean contains(CustomOverlayLayout.Element e, float x, float y) {
        return e.enabled && x >= e.x && y >= e.y
                && x <= e.x + e.scaledWidth() && y <= e.y + e.scaledHeight();
    }
}
