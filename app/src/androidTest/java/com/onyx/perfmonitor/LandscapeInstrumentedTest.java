package com.onyx.perfmonitor;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.Collections;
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

    @Test public void coverageValuesStayAtTheEndWhenRowsReflow() {
        java.util.concurrent.atomic.AtomicReference<Throwable> error = new java.util.concurrent.atomic.AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try {
                AnalysisContentBuilder builder = new AnalysisContentBuilder(context, null);
                for (LinearLayout row : new LinearLayout[]{
                        builder.coverageRow(SessionEfficiency.POWER_LABEL + ":", "100% of recorded time"),
                        builder.coverageRow(SessionEfficiency.PAIRED_LABEL + ":", "7% of recorded time")}) {
                    row.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                    TextView label = (TextView) row.getChildAt(0);
                    TextView value = (TextView) row.getChildAt(1);
                    int full = (int) Math.ceil(label.getPaint().measureText(label.getText().toString())
                            + value.getPaint().measureText(value.getText().toString())) + dp(32);
                    for (int width : new int[]{full, full / 2, full}) {
                        row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                        row.layout(0, 0, width, row.getMeasuredHeight());
                        assertEquals(width, value.getRight());
                        assertEquals(Gravity.END, value.getGravity() & Gravity.RELATIVE_HORIZONTAL_GRAVITY_MASK);
                        if (width == full) {
                            assertEquals(LinearLayout.HORIZONTAL, row.getOrientation());
                            assertTrue(label.getRight() <= value.getLeft());
                            assertEquals(1, value.getLineCount());
                        } else {
                            assertEquals(LinearLayout.VERTICAL, row.getOrientation());
                            assertTrue(label.getBottom() <= value.getTop());
                        }
                    }
                }
            } catch (Throwable t) { error.set(t); }
        });
        if (error.get() != null) throw new AssertionError(error.get());
    }

    @Test public void pinningKeepsSessionCardAndTitleBounds() {
        java.util.concurrent.atomic.AtomicReference<Throwable> error = new java.util.concurrent.atomic.AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            SessionPins pins = new SessionPins();
            SessionsAdapter adapter = new SessionsAdapter(context, new SessionsAdapter.Host() {
                public String pinBadge(String name) { return pins.badge(name); }
                public boolean selecting() { return pins.size() > 0; }
                public void onPin(String name) { pins.toggle(name); }
                public void onSection(String name) {}
                public void onCardTap(String name) {}
                public void onMenu(View anchor, String name) {}
            });
            try {
                SessionItem item = new SessionItem("layout-test.csv", 0, 0, "Device", true, "import.csv");
                adapter.submit(SessionRow.build(Collections.singletonList(item), Collections.emptyMap(),
                        false, Collections.emptySet()));
                LinearLayout parent = new LinearLayout(context);
                for (int width : new int[]{320, 720}) {
                    pins.clear();
                    int height = 0, titleWidth = 0;
                    // Normal, another session pinned, this session pinned, then cleared.
                    for (int state = 0; state < 4; state++) {
                        if (state == 1) pins.toggle("other.csv");
                        if (state == 2) pins.toggle(item.fileName);
                        if (state == 3) pins.clear();
                        SessionsAdapter.Holder holder = adapter.onCreateViewHolder(parent, adapter.getItemViewType(0));
                        adapter.onBindViewHolder(holder, 0);
                        holder.card.measure(View.MeasureSpec.makeMeasureSpec(dp(width), View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                        if (state == 0) {
                            height = holder.card.getMeasuredHeight();
                            titleWidth = holder.date.getMeasuredWidth();
                        }
                        assertEquals(height, holder.card.getMeasuredHeight());
                        assertEquals(titleWidth, holder.date.getMeasuredWidth());
                        assertEquals(state == 2, holder.badge.getVisibility() == View.VISIBLE);
                        assertEquals(state == 0 || state == 3, holder.menu.getVisibility() == View.VISIBLE);
                    }
                }

                // Reuse one card as its role changes, including a hidden pin from another group.
                int accent = AppColors.accent(context), comparison = AppColors.compareB(context);
                pins.toggle(item.fileName);
                SessionsAdapter.Holder card = adapter.onCreateViewHolder(parent, adapter.getItemViewType(0));
                assertPin(adapter, card, "A", accent);
                pins.toggle("other.csv");
                assertPin(adapter, card, "A", accent);
                pins.toggle("third.csv");
                assertPin(adapter, card, "1", comparison);
                pins.toggle("fourth.csv");
                assertPin(adapter, card, "1", comparison);
                pins.toggle("fourth.csv");
                pins.toggle("other.csv");
                assertPin(adapter, card, "A", accent);
                pins.toggle(item.fileName);
                pins.toggle(item.fileName);
                assertPin(adapter, card, "B", comparison);
                pins.toggle("other.csv");
                assertPin(adapter, card, "2", comparison);
                pins.toggle("third.csv");
                assertPin(adapter, card, "A", accent);
            } catch (Throwable t) { error.set(t); }
            finally { adapter.close(); }
        });
        if (error.get() != null) throw new AssertionError(error.get());
    }

    private void assertPin(SessionsAdapter adapter, SessionsAdapter.Holder card, String badge, int color) {
        adapter.onBindViewHolder(card, 0);
        assertEquals(badge, card.badge.getText().toString());
        if (AppUiStyle.MINIMAL.equals(AppUiStyle.selected(context))) {
            assertEquals(color, card.bg.getColor().getDefaultColor());
            assertEquals(color, card.badge.getCurrentTextColor());
        } else {
            GradientDrawable background = (GradientDrawable) card.badge.getBackground();
            assertEquals(color, background.getColor().getDefaultColor());
        }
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
