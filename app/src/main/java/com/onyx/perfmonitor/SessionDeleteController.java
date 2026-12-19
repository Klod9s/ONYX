package com.onyx.perfmonitor;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.RippleDrawable;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/** Owns pending session deletions and the undo window/UI. */
final class SessionDeleteController {
    private static final int UNDO_MS = 10_000;

    private final MainActivity activity;
    private final LinkedHashSet<String> pendingDeletes = new LinkedHashSet<>();
    private boolean historyFileDeleteRequested;
    private LinearLayout undoBar;
    private TextView undoText;
    private TextView undoAction;
    private final Runnable finalizeRunnable = this::finalizePendingDeletes;

    SessionDeleteController(MainActivity activity) {
        this.activity = activity;
    }

    Set<String> getPendingDeletes() {
        return pendingDeletes;
    }

    /** Hides sessions immediately; files are removed when the undo window ends. */
    void queueDelete(Collection<String> names, boolean alsoHistoryFile) {
        if (names.isEmpty()) return;

        pendingDeletes.addAll(names);
        if (alsoHistoryFile) historyFileDeleteRequested = true;
        if (activity.pinnedFile != null && names.contains(activity.pinnedFile)) {
            activity.pinnedFile = null;
            activity.updatePinUi(false);
        }
        activity.loadHistory();
        showUndoBar();
    }

    private void showUndoBar() {
        if (undoBar == null) {
            undoBar = new LinearLayout(activity);
            undoBar.setOrientation(LinearLayout.HORIZONTAL);
            undoBar.setGravity(Gravity.CENTER_VERTICAL);
            undoBar.setPaddingRelative(activity.dp(16), activity.dp(8), activity.dp(8), activity.dp(8));
            undoBar.setElevation(activity.dp(12));
            // Consume taps on the banner so they cannot open a session underneath.
            undoBar.setClickable(true);
            undoBar.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

            undoText = activity.text("", 14, true, Color.WHITE);
            undoText.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            undoText.setPaddingRelative(0, 0, activity.dp(8), 0);
            undoBar.addView(undoText, new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

            Button action = new Button(activity);
            action.setAllCaps(false);
            action.setText("Undo");
            action.setTextSize(15);
            action.setLetterSpacing(0f);
            action.setMinHeight(activity.dp(48));
            action.setMinWidth(activity.dp(84));
            action.setGravity(Gravity.CENTER);
            action.setStateListAnimator(null);
            action.setBackgroundTintList(null);
            action.setPaddingRelative(activity.dp(16), activity.dp(8), activity.dp(16), activity.dp(8));
            action.setOnClickListener(v -> undoDeletes());
            undoAction = action;
            undoBar.addView(action);
        }

        // Invert the page surface in every theme, including Minimal light and dark.
        boolean lightPage = activity.isMinimalLightUi();
        int surface = lightPage ? 0xff172235 : 0xfff3f7ff;
        int ink = lightPage ? Color.WHITE : 0xff111c2d;
        GradientDrawable panel = new GradientDrawable();
        panel.setColor(surface);
        panel.setCornerRadius(activity.dp(18));
        undoBar.setBackground(panel);
        undoText.setTextColor(ink);
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(lightPage ? 0xffbadeff : 0xff094f95);
        pill.setCornerRadius(activity.dp(32));
        undoAction.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33000000), pill, null));
        undoAction.setTextColor(lightPage ? 0xff09294a : Color.WHITE);

        if (undoBar.getParent() == null) {
            android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                    android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                    android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
            lp.setMargins(activity.dp(16), 0, activity.dp(16), activity.dp(28));
            activity.pageContainer.addView(undoBar, lp);
        }
        int count = pendingDeletes.size();
        undoText.setText(count == 1 ? "Session deleted" : count + " sessions deleted");
        undoAction.setContentDescription(count == 1 ? "Undo session deletion" : "Undo deletion of " + count + " sessions");

        // A second swipe adds to the same batch and gives it a fresh undo window.
        activity.handler.removeCallbacks(finalizeRunnable);
        activity.handler.postDelayed(finalizeRunnable, undoTimeout());
    }

    private int undoTimeout() {
        AccessibilityManager manager = activity.getSystemService(AccessibilityManager.class);
        if (manager == null) return UNDO_MS;
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            return Math.max(UNDO_MS, manager.getRecommendedTimeoutMillis(UNDO_MS,
                    AccessibilityManager.FLAG_CONTENT_TEXT | AccessibilityManager.FLAG_CONTENT_CONTROLS));
        }
        return manager.isTouchExplorationEnabled() ? 30_000 : UNDO_MS;
    }

    private void hideUndoBar() {
        if (undoBar != null && undoBar.getParent() != null) {
            activity.pageContainer.removeView(undoBar);
        }
    }

    private void undoDeletes() {
        activity.handler.removeCallbacks(finalizeRunnable);
        pendingDeletes.clear();
        historyFileDeleteRequested = false;
        hideUndoBar();
        // Scroll only after the restored items have been submitted to the adapter.
        activity.loadHistory(true);
    }

    /** Permanently deletes all pending files. Safe to call at any time. */
    void finalizePendingDeletes() {
        activity.handler.removeCallbacks(finalizeRunnable);

        // Snapshot UI-owned state, then perform filesystem deletion on the
        // shared file worker so tab changes never block the main thread.
        Set<String> deleting = new LinkedHashSet<>(pendingDeletes);
        boolean deleteHistory = historyFileDeleteRequested;
        pendingDeletes.clear();
        historyFileDeleteRequested = false;
        hideUndoBar();

        activity.executeFileTask(() -> SessionFileManager.finalizePendingDeletes(
                activity.getFilesDir(),
                activity.getSharedPreferences("session_meta", MainActivity.MODE_PRIVATE),
                deleting,
                deleteHistory));
    }
}
