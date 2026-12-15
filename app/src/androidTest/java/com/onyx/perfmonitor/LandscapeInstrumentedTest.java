package com.onyx.perfmonitor;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class LandscapeInstrumentedTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();

    @Test public void mergedManifestAllowsUserRotationWithoutRecreatingScreens() throws Exception {
        for (Class<?> screen : new Class<?>[]{MainActivity.class, SessionAnalysisActivity.class,
                SessionCompareActivity.class}) {
            ActivityInfo info = context.getPackageManager().getActivityInfo(new ComponentName(context, screen), 0);
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, info.screenOrientation);
            int flags = ActivityInfo.CONFIG_ORIENTATION | ActivityInfo.CONFIG_SCREEN_SIZE;
            assertEquals(flags, info.configChanges & flags);
        }
    }

    @Test public void liveWorkspaceReflowsAndKeepsScrollAndContent() {
        java.util.concurrent.atomic.AtomicReference<Throwable> error = new java.util.concurrent.atomic.AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try {
                BuilderWorkspace workspace = new BuilderWorkspace(context);
                View preview = workspace.canvas;
                TextView draft = new TextView(context);
                draft.setText("Unsaved draft");
                draft.setMinimumHeight(dp(1800));
                ScrollView inspector = WindowLayout.scroll(draft);
                workspace.inspector.addView(inspector, new android.widget.FrameLayout.LayoutParams(-1, -1));
                workspace.setPadding(dp(16), dp(8), dp(16), dp(8));
                resize(workspace, 390, 800);
                inspector.scrollTo(0, dp(64));
                for (int[] size : new int[][]{{800, 320}, {560, 300}, {720, 360}, {390, 800}}) {
                    resize(workspace, size[0], size[1]);
                    boolean split = size[0] >= 720;
                    assertEquals(split ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL, workspace.getOrientation());
                    assertTrue(preview.getHeight() >= dp(120));
                    assertTrue(inspector.getHeight() >= dp(120));
                    assertTrue(workspace.inspector.getBottom() <= workspace.getHeight() - dp(8));
                    assertTrue(workspace.inspector.getRight() <= workspace.getWidth() - dp(16));
                    assertTrue(split ? preview.getRight() <= workspace.inspector.getLeft()
                            : preview.getBottom() <= workspace.inspector.getTop());
                    assertEquals(dp(64), inspector.getScrollY());
                    assertSame(draft, inspector.getChildAt(0));
                }
            } catch (Throwable t) { error.set(t); }
        });
        if (error.get() != null) throw new AssertionError(error.get());
    }

    @Test public void comparisonPanesReflowWithoutReplacingSessionViews() {
        java.util.concurrent.atomic.AtomicReference<Throwable> error = new java.util.concurrent.atomic.AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try {
                android.content.res.Configuration config =
                        new android.content.res.Configuration(context.getResources().getConfiguration());
                config.orientation = android.content.res.Configuration.ORIENTATION_LANDSCAPE;
                Context landscape = context.createConfigurationContext(config);
                View a = new View(landscape), b = new View(landscape), divider = new View(landscape);
                SessionCompareActivity.ComparisonPanes panes =
                        new SessionCompareActivity.ComparisonPanes(landscape, a, divider, b);
                for (int width : new int[]{800, 479, 480, 560, 400, 720}) {
                    resize(panes, width, 300);
                    boolean split = width >= 480;
                    assertEquals(split ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL, panes.getOrientation());
                    assertSame(a, panes.getChildAt(0));
                    assertSame(b, panes.getChildAt(2));
                    if (split) {
                        assertEquals(a.getRight(), divider.getLeft());
                        assertEquals(divider.getRight(), b.getLeft());
                        assertTrue(Math.abs(a.getWidth() - b.getWidth()) <= 1);
                        assertEquals(panes.getHeight(), a.getHeight());
                        assertEquals(panes.getHeight(), b.getHeight());
                    } else {
                        assertEquals(a.getBottom(), divider.getTop());
                        assertEquals(divider.getBottom(), b.getTop());
                        assertTrue(Math.abs(a.getHeight() - b.getHeight()) <= 1);
                    }
                }
                config.orientation = android.content.res.Configuration.ORIENTATION_PORTRAIT;
                Context portrait = context.createConfigurationContext(config);
                SessionCompareActivity.ComparisonPanes stacked =
                        new SessionCompareActivity.ComparisonPanes(portrait,
                                new View(portrait), new View(portrait), new View(portrait));
                // Toolbar-reduced content can be wider than tall even in portrait.
                resize(stacked, 600, 550);
                assertEquals(LinearLayout.VERTICAL, stacked.getOrientation());
            } catch (Throwable t) { error.set(t); }
        });
        if (error.get() != null) throw new AssertionError(error.get());
    }

    private void resize(View view, int width, int height) {
        view.measure(View.MeasureSpec.makeMeasureSpec(dp(width), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(dp(height), View.MeasureSpec.EXACTLY));
        view.layout(0, 0, dp(width), dp(height));
    }

    private int dp(int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
