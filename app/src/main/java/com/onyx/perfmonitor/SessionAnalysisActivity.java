package com.onyx.perfmonitor;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Single-session analysis screen.
 * CSV parsing runs off the UI thread; layout lives in AnalysisContentBuilder.
 */
public class SessionAnalysisActivity extends Activity {

    private static final int REQUEST_EXPORT_IMAGE = 4102;

    private final ExecutorService loadExecutor =
            Executors.newSingleThreadExecutor(r -> {
                Thread thread = new Thread(r, "onyx-session-analysis");
                thread.setDaemon(true);
                return thread;
            });

    private ScrollView analysisScroll;
    private SessionData currentData;
    private AnalysisContentBuilder.PrecomputedSummary currentSummary;

    private boolean material, minimal;

    private int pageBackground() {
        return minimal ? AppUiStyle.minimalBg(this) : material ? AppUiStyle.BACKGROUND : Color.rgb(13, 18, 26);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String style = AppUiStyle.selected(this);
        material = AppUiStyle.MATERIAL.equals(style);
        minimal = AppUiStyle.MINIMAL.equals(style);
        AppUiStyle.applySystemBars(this);

        String filename = getIntent().getStringExtra("session_filename");

        if (!SessionFileManager.isSafeSessionFilename(filename)) {
            showError("Invalid session file.");
            return;
        }

        // Display the screen immediately instead of blocking startup while
        // the complete CSV is read and parsed.
        showLoading();

        File file = getFileStreamPath(filename);
        loadExecutor.execute(() -> {
            SessionData data = SessionData.load(this, file);
            AnalysisContentBuilder.PrecomputedSummary summary = data != null
                    ? AnalysisContentBuilder.PrecomputedSummary.compute(data, this) : null;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;

                if (data == null) {
                    showError("Could not read this session. The file may be damaged "
                            + "or too large for this device.");
                } else {
                    showAnalysis(data, summary);
                }
            });
        });
    }

    private void showLoading() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(pageBackground());

        ProgressBar progress = new ProgressBar(this);
        root.addView(progress, new LinearLayout.LayoutParams(dp(36), dp(36)));

        TextView label = new TextView(this);
        label.setText("Loading session…");
        label.setTextSize(13);
        label.setTextColor(minimal ? AppUiStyle.minimalMuted(this) : material ? AppUiStyle.MUTED : Color.rgb(180, 194, 210));
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(14);
        root.addView(label, labelParams);

        setContentView(root);
    }

    private void showAnalysis(SessionData data,
                              AnalysisContentBuilder.PrecomputedSummary summary) {
        this.currentData = data;
        this.currentSummary = summary;
        int accent = AppColors.accent(this);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(pageBackground());

        // ---- header: back arrow, title, export action ----
        float hs = ChartZoomControl.headerScale(this);
        int actionHeight = ChartZoomControl.headerDp(this, 30);

        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(
                ChartZoomControl.headerDp(this, 4),
                ChartZoomControl.headerDp(this, 6),
                ChartZoomControl.headerDp(this, 10),
                ChartZoomControl.headerDp(this, 6));
        header.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(21, 29, 41), Color.rgb(14, 20, 29)}));
        if (minimal) header.setBackgroundColor(AppUiStyle.minimalBg(this));
        else if (material) header.setBackgroundColor(AppUiStyle.SURFACE);
        header.setElevation(material || minimal ? 0 : dp(6));

        TextView back = new TextView(this);
        back.setText(minimal ? "Back" : material ? "‹" : "✕");
        back.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, (minimal ? 11f : 18f) * hs);
        back.setTextColor(AppUiStyle.foreground(this));
        back.setGravity(Gravity.CENTER);
        back.setContentDescription("Back");
        back.setOnClickListener(v -> finish());
        header.addView(back, new LinearLayout.LayoutParams(
                ChartZoomControl.headerDp(this, 40),
                ChartZoomControl.headerDp(this, 38)));

        TextView title = new TextView(this);
        title.setText(minimal ? "Analysis" : material ? "Session analysis" : "SESSION ANALYSIS");
        ChartZoomControl.styleHeaderTitle(title, this);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        titleParams.rightMargin = ChartZoomControl.headerDp(this, 8);
        if (minimal) header.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        else header.addView(title, titleParams);

        View zoomBtn = ChartZoomControl.createButton(
                this, accent, (percent, settled) ->
                        AnalysisContentBuilder.applyContentScale(analysisScroll, percent, settled));
        LinearLayout.LayoutParams zoomParams = new LinearLayout.LayoutParams(
                minimal ? ChartZoomControl.headerDp(this, 44) : actionHeight, actionHeight);
        zoomParams.rightMargin = ChartZoomControl.headerDp(this, 6);
        header.addView(zoomBtn, zoomParams);

        TextView export = new TextView(this);
        export.setText(minimal ? "Export" : material ? "Export PNG" : "EXPORT PNG");
        export.setTextSize(android.util.TypedValue.COMPLEX_UNIT_DIP, 9.5f * hs);
        export.setTypeface(null, android.graphics.Typeface.BOLD);
        export.setLetterSpacing(material ? 0f : 0.05f);
        export.setTextColor(AppUiStyle.foreground(this));
        export.setGravity(Gravity.CENTER);
        export.setSingleLine(true);
        int exportPadX = ChartZoomControl.headerDp(this, 10);
        export.setPadding(exportPadX, 0, exportPadX, 0);
        GradientDrawable exportBackground = new GradientDrawable();
        exportBackground.setColor(Color.rgb(31, 48, 65));
        exportBackground.setCornerRadius(ChartZoomControl.headerDp(this, 8));
        exportBackground.setStroke(dp(1), accent);
        export.setBackground(minimal ? AppUiStyle.minimalAction(this, accent, false, dp(6), dp(1)) : material
                ? AppUiStyle.solid(AppUiStyle.actionColor(accent), actionHeight / 2f)
                : exportBackground);
        export.setContentDescription("Export full session analysis as PNG");
        export.setOnClickListener(v -> requestImageExport());
        header.addView(export, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, actionHeight));

        root.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        // ---- glowing accent line under the header ----
        View line = new View(this);
        int r = Color.red(accent), g = Color.green(accent), b = Color.blue(accent);
        line.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{
                        Color.argb(0, r, g, b),
                        Color.argb(210, r, g, b),
                        Color.argb(0, r, g, b)}));
        if (minimal) line.setBackgroundColor(AppUiStyle.minimalLine(this));
        else if (material) line.setBackgroundColor(AppUiStyle.OUTLINE);
        root.addView(line, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(1)));

        // ---- content ----
        analysisScroll = new ScrollView(this);
        analysisScroll.setFillViewport(true);
        analysisScroll.setBackgroundColor(pageBackground());
        analysisScroll.addView(new AnalysisContentBuilder(this, data)
                .showHeader(false)
                .precomputedSummary(summary)
                .build());

        root.addView(analysisScroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(
                root, (v, insets) -> {
                    androidx.core.graphics.Insets bars =
                            insets.getInsets(
                                    androidx.core.view.WindowInsetsCompat.Type.systemBars()
                            );

                    v.setPadding(0, bars.top, 0, bars.bottom);
                    return insets;
                });
    }

    private void requestImageExport() {
        String timestamp = new SimpleDateFormat(
                "yyyyMMdd_HHmmss", Locale.US).format(new Date());
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/png");
        intent.putExtra(Intent.EXTRA_TITLE,
                "ONYX_Session_Analysis_" + timestamp + ".png");

        try {
            startActivityForResult(intent, REQUEST_EXPORT_IMAGE);
        } catch (Exception e) {
            Toast.makeText(this, "Unable to open save location",
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode != REQUEST_EXPORT_IMAGE || resultCode != RESULT_OK
                || data == null || data.getData() == null) {
            return;
        }

        exportAnalysisImage(data.getData());
    }

    private void exportAnalysisImage(Uri destination) {
        if (analysisScroll == null || analysisScroll.getChildCount() == 0) {
            Toast.makeText(this, "Analysis is not ready to export",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        View content = analysisScroll.getChildAt(0);
        int width = content.getWidth();
        int height = content.getHeight();

        SessionImageExportSizing.Dimensions dimensions =
                SessionImageExportSizing.calculate(width, height);
        if (dimensions == null) {
            Toast.makeText(this, "Could not measure session analysis",
                    Toast.LENGTH_LONG).show();
            return;
        }

        double scale = dimensions.scale;
        int bitmapWidth = dimensions.width;
        int bitmapHeight = dimensions.height;

        Bitmap created = null;
        try {
            created = Bitmap.createBitmap(
                    bitmapWidth, bitmapHeight, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(created);
            canvas.drawColor(pageBackground());
            canvas.scale((float) scale, (float) scale);
            content.draw(canvas);
        } catch (OutOfMemoryError | RuntimeException e) {
            if (created != null && !created.isRecycled()) {
                created.recycle();
            }
            Toast.makeText(this, "Not enough memory to export this image",
                    Toast.LENGTH_LONG).show();
            return;
        }
        final Bitmap bitmap = created;

        Toast.makeText(this, "Exporting full session analysis…",
                Toast.LENGTH_SHORT).show();

        try {
            loadExecutor.execute(() -> {
                boolean saved = false;
                try (OutputStream output = getContentResolver()
                        .openOutputStream(destination, "w")) {
                    if (output != null) {
                        saved = bitmap.compress(Bitmap.CompressFormat.PNG, 100, output);
                        output.flush();
                    }
                } catch (Exception ignored) {
                    saved = false;
                } finally {
                    if (!bitmap.isRecycled()) {
                        bitmap.recycle();
                    }
                }

                final boolean result = saved;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    Toast.makeText(this,
                            result ? "Session analysis PNG saved"
                                    : "Failed to save session analysis",
                            Toast.LENGTH_LONG).show();
                });
            });
        } catch (java.util.concurrent.RejectedExecutionException ignored) {
            if (!bitmap.isRecycled()) {
                bitmap.recycle();
            }
            Toast.makeText(this, "Failed to save session analysis",
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onDestroy() {
        loadExecutor.shutdownNow();
        super.onDestroy();
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void showError(String message) {
        TextView view = new TextView(this);
        view.setText(message);
        view.setTextSize(17);
        view.setTextColor(AppUiStyle.foreground(this));
        view.setPadding(24, 32, 24, 24);
        view.setBackgroundColor(minimal ? AppUiStyle.minimalBg(this) : material ? AppUiStyle.BACKGROUND : Color.rgb(18, 18, 18));
        setContentView(view);
    }
}
