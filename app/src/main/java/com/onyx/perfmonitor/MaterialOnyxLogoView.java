package com.onyx.perfmonitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LightingColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.View;

/** Crisp Material wordmark, with a clipped crystal sweep and staggered facet reflections. */
final class MaterialOnyxLogoView extends View {
    // Coordinates of the existing vector, not an approximated replacement logo.
    private static final float ART_W = 1222f, ART_H = 343f;
    private static final float BAND_W = ART_W * .28f;
    private static final float BAND_SKEW = -.32f;
    // Actual closed contours from the tonal vector trace, in left-to-right order.
    private static final int[][] FACET_DATA = {
            {16, 13, 104, 97, 78, 69, 56, 38},
            {123, 241, 146, 243, 150, 266, 160, 265, 230, 232, 237, 232, 280, 213, 284, 209, 185, 209, 165, 214},
            {399, 79, 397, 78, 368, 108, 326, 103, 311, 160, 388, 111, 393, 105},
            {520, 71, 465, 92, 414, 143},
            {589, 176, 581, 211, 613, 249, 624, 258},
            {907, 91, 818, 120, 787, 157, 813, 145, 820, 138, 829, 136},
            {1104, 157, 1102, 156, 1059, 200, 1102, 206, 1104, 204}
    };

    private final Drawable artwork;
    private final Path[] facets = new Path[FACET_DATA.length];
    private final Paint sweepPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint facetPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix sweepMatrix = new Matrix();
    private LinearGradient sweepShader;
    private float artScale, artLeft, artTop;
    private boolean animationsEnabled = true;
    private boolean foreground, running;
    private long cycleStartMs, phaseMs;
    private final Runnable tick = this::advance;

    MaterialOnyxLogoView(Context context) {
        super(context);
        artwork = context.getDrawable(R.drawable.onyx_logo_material_vector).mutate();
        for (int i = 0; i < facets.length; i++) {
            int[] points = FACET_DATA[i];
            Path path = new Path();
            path.moveTo(points[0], points[1]);
            for (int point = 2; point < points.length; point += 2) {
                path.lineTo(points[point], points[point + 1]);
            }
            path.close();
            facets[i] = path;
        }
        PorterDuffXfermode clip = new PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP);
        sweepPaint.setXfermode(clip);
        facetPaint.setXfermode(clip);
        setContentDescription("ONYX Performance Monitor");
        refreshAccentColor(AppColors.accent(context));
    }

    void refreshAccentColor(int accent) {
        // Identical base tint to the previous static vector ImageView.
        artwork.setColorFilter(new LightingColorFilter(
                GlassStyle.mix(accent, Color.WHITE, .35f), 0));
        int light = GlassStyle.mix(accent, Color.WHITE, .82f);
        facetPaint.setColor(light);
        sweepShader = new LinearGradient(0, 0, BAND_W, 0,
                new int[]{light & 0x00ffffff, (light & 0x00ffffff) | 0x28000000,
                        (light & 0x00ffffff) | 0xA6000000,
                        (light & 0x00ffffff) | 0x28000000, light & 0x00ffffff},
                new float[]{0f, .28f, .5f, .72f, 1f}, Shader.TileMode.CLAMP);
        sweepPaint.setShader(sweepShader);
        invalidate();
    }

    void setAnimationsEnabled(boolean enabled) {
        animationsEnabled = enabled;
        updateRunning();
    }

    void startShine() {
        foreground = true;
        updateRunning();
    }

    void stopShine() {
        foreground = false;
        updateRunning();
    }

    private void updateRunning() {
        boolean shouldRun = animationsEnabled && foreground
                && isAttachedToWindow() && getWindowVisibility() == VISIBLE && isShown();
        if (shouldRun == running) return;
        running = shouldRun;
        removeCallbacks(tick);
        if (running) {
            // Resume at the previous phase; never count time spent in background.
            cycleStartMs = SystemClock.uptimeMillis() - phaseMs;
            advance();
        } else {
            phaseMs = MaterialLogoMotion.phase(SystemClock.uptimeMillis() - cycleStartMs);
            // Render the unchanged static mark while stopped.
            invalidate();
        }
    }

    private void advance() {
        if (!running) return;
        long previous = phaseMs;
        phaseMs = MaterialLogoMotion.phase(SystemClock.uptimeMillis() - cycleStartMs);
        if (MaterialLogoMotion.active(phaseMs)) {
            invalidate();
            postOnAnimation(tick);
        } else {
            // One final static redraw, then sleep until the next sweep.
            if (MaterialLogoMotion.active(previous)) invalidate();
            postDelayed(tick, MaterialLogoMotion.idleDelay(phaseMs));
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        updateRunning();
    }

    @Override protected void onDetachedFromWindow() {
        stopShine();
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updateRunning();
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        updateRunning();
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        // Match the old FIT_CENTER layout exactly, including aspect ratio.
        artScale = Math.min(w / ART_W, h / ART_H);
        int drawW = Math.round(ART_W * artScale), drawH = Math.round(ART_H * artScale);
        int left = (w - drawW) / 2, top = (h - drawH) / 2;
        artwork.setBounds(left, top, left + drawW, top + drawH);
        artLeft = left;
        artTop = top;
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!running || !MaterialLogoMotion.active(phaseMs) || artScale <= 0f) {
            artwork.draw(canvas);
            return;
        }
        // The layer confines both effects to the existing opaque vector artwork.
        int layer = canvas.saveLayer(0, 0, getWidth(), getHeight(), null);
        artwork.draw(canvas);
        int scaled = canvas.save();
        canvas.translate(artLeft, artTop);
        canvas.scale(artScale, artScale);
        for (int i = 0; i < facets.length; i++) {
            float amount = MaterialLogoMotion.facetAmount(phaseMs, i);
            if (amount <= 0f) continue;
            facetPaint.setAlpha(Math.round(92f * amount));
            canvas.drawPath(facets[i], facetPaint);
        }
        if (phaseMs < MaterialLogoMotion.SWEEP_MS) {
            float progress = phaseMs / (float) MaterialLogoMotion.SWEEP_MS;
            float margin = ART_H * Math.abs(BAND_SKEW);
            float x = -BAND_W - margin + progress * (ART_W + BAND_W + 2 * margin);
            sweepMatrix.setSkew(BAND_SKEW, 0f, 0f, ART_H / 2f);
            sweepMatrix.postTranslate(x, 0f);
            sweepShader.setLocalMatrix(sweepMatrix);
            canvas.drawRect(0, 0, ART_W, ART_H, sweepPaint);
        }
        canvas.restoreToCount(scaled);
        canvas.restoreToCount(layer);
    }
}
