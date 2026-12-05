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
            {146, 67, 147, 69, 301, 70, 311, 67, 317, 70, 317, 78, 321, 83, 321, 96, 331, 98, 398, 73, 368, 34, 361, 37, 360, 32, 189, 33},
            {123, 240, 137, 247, 146, 246, 149, 268, 168, 261, 174, 262, 163, 271, 299, 271, 293, 267, 252, 257, 247, 253, 214, 252, 211, 258, 183, 264, 178, 259, 201, 247, 208, 248, 215, 241, 231, 233, 238, 233, 265, 219, 283, 213, 285, 209, 176, 210, 163, 215},
            {436, 36, 409, 133, 408, 146, 453, 128, 467, 119, 485, 114, 564, 157, 582, 164, 571, 137, 533, 67, 521, 69, 464, 91},
            {686, 31, 628, 31, 626, 33, 593, 159, 593, 165, 599, 164, 633, 142, 635, 144, 633, 258, 637, 252, 688, 43, 655, 104, 651, 100, 643, 55},
            {826, 109, 907, 47, 957, 37, 968, 37, 983, 48, 976, 55, 985, 66, 990, 78, 1001, 93, 1004, 104, 1011, 110, 1017, 122, 1020, 122, 1023, 90, 1022, 66, 1024, 64, 1049, 85, 1064, 93, 1036, 45, 1025, 33, 920, 31, 919, 33, 894, 33},
            {1208, 36, 1196, 33, 1137, 34, 1078, 94, 1078, 97, 1082, 99, 1068, 104, 1028, 137, 907, 254, 1000, 187, 1010, 177, 1016, 176, 1034, 164, 1039, 164, 1041, 172, 1051, 178, 1052, 190, 1055, 192, 1057, 190, 1056, 177, 1044, 167, 1043, 163, 1046, 160, 1057, 159, 1055, 153, 1059, 154, 1076, 148, 1095, 126, 1117, 92, 1141, 90, 1167, 84, 1208, 39}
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
        facetPaint.setColor(GlassStyle.mix(accent, Color.WHITE, .96f));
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
            facetPaint.setAlpha(Math.round(215f * amount));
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
