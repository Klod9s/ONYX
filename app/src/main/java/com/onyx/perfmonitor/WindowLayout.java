package com.onyx.perfmonitor;

import android.graphics.Rect;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Build;
import android.view.WindowManager.LayoutParams;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.PopupWindow;
import android.widget.ScrollView;

import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

/** Window-local sizing for rotating phones, split screen and external displays. */
final class WindowLayout {
    private WindowLayout() {}

    static boolean sideBySide(int width, int height, float density, int minWidthDp) {
        return width > height && width >= Math.round(minWidthDp * density);
    }

    static int canvasHeight(int available, float density, boolean expanded) {
        // Includes the heading and toolbar. Leave 200dp for editing, or half
        // of the available space when the stacked window is shorter than 400dp.
        int preferred = Math.round((expanded ? 396 : 296) * density);
        return Math.min(preferred, Math.max(available / 2, available - Math.round(200 * density)));
    }

    private static int safeTypes() {
        return WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout();
    }

    static void inset(View root) {
        int left = root.getPaddingLeft(), top = root.getPaddingTop();
        int right = root.getPaddingRight(), bottom = root.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets safe = insets.getInsets(safeTypes() | WindowInsetsCompat.Type.ime());
            v.setPadding(left + safe.left, top + safe.top, right + safe.right, bottom + safe.bottom);
            return insets;
        });
        ViewCompat.requestApplyInsets(root);
    }

    static void prepareEditor(Window window, int background, boolean light) {
        if (window == null) return;
        window.setBackgroundDrawable(new ColorDrawable(background));
        window.clearFlags(LayoutParams.FLAG_DIM_BEHIND);
        window.setLayout(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        window.setSoftInputMode(LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (Build.VERSION.SDK_INT >= 28) {
            LayoutParams params = window.getAttributes();
            params.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30
                    ? LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    : LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            window.setAttributes(params);
        }
        WindowCompat.setDecorFitsSystemWindows(window, false);
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= 29) {
            window.setStatusBarContrastEnforced(false);
            window.setNavigationBarContrastEnforced(false);
        }
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(window, window.getDecorView());
        bars.setAppearanceLightStatusBars(light);
        bars.setAppearanceLightNavigationBars(light);
    }

    // Use the activity bounds, not the current size of the floating dialog itself.
    static void sizeDetail(MainActivity activity, Window window, int maxHeight) {
        View root = activity.getWindow().getDecorView();
        Runnable resize = () -> {
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
            Insets safe = insets == null ? Insets.NONE : insets.getInsets(safeTypes());
            int width = root.getWidth() - safe.left - safe.right - activity.dp(20);
            int height = root.getHeight() - safe.top - safe.bottom - activity.dp(24);
            if (width > 0 && height > 0)
                window.setLayout(Math.min(width, activity.dp(640)), Math.min(height, maxHeight));
        };
        View.OnLayoutChangeListener listener = (v,l,t,r,b,ol,ot,or,ob) -> resize.run();
        root.addOnLayoutChangeListener(listener);
        window.getDecorView().addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) {
                root.removeOnLayoutChangeListener(listener);
                v.removeOnAttachStateChangeListener(this);
            }
        });
        resize.run();
    }

    static ScrollView scroll(View content) {
        ScrollView scroll = new ScrollView(content.getContext());
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        return scroll;
    }

    // Dismiss transient menus when their anchor window changes size. Keep the
    // caller's dismiss handler (chevrons, pending preview, etc.) intact.
    static void dismissOnResize(PopupWindow popup, View anchor) {
        View root = anchor.getRootView();
        View.OnLayoutChangeListener listener = (v,l,t,r,b,ol,ot,or,ob) -> {
            if (r-l != or-ol || b-t != ob-ot) popup.dismiss();
        };
        root.addOnLayoutChangeListener(listener);
        popup.getContentView().addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) {
                root.removeOnLayoutChangeListener(listener);
                v.removeOnAttachStateChangeListener(this);
            }
        });
    }

    static void showMenu(PopupWindow popup, View anchor, int gap) {
        Rect frame = new Rect();
        anchor.getWindowVisibleDisplayFrame(frame);
        int margin = Math.round(8 * anchor.getResources().getDisplayMetrics().density);
        int width = Math.min(popup.getWidth(), Math.max(1, frame.width() - 2 * margin));
        int limit = Math.max(1, frame.height() - 2 * margin);
        View menu = popup.getContentView();
        menu.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int height = menu.getMeasuredHeight();
        if (height > limit) {
            popup.setContentView(scroll(menu));
            height = limit;
        }
        popup.setWidth(width);
        popup.setHeight(height);
        dismissOnResize(popup, anchor);
        int[] pos = new int[2];
        anchor.getLocationOnScreen(pos);
        int above = pos[1] - frame.top, below = frame.bottom - pos[1] - anchor.getHeight();
        if (Math.max(above, below) < height + gap)
            popup.showAtLocation(anchor, Gravity.CENTER, 0, 0);
        else
            popup.showAsDropDown(anchor, 0, gap, Gravity.END);
    }
}
