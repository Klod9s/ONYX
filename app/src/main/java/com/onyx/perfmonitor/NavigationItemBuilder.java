package com.onyx.perfmonitor;

import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

final class NavigationItemBuilder {
    private final MainActivity activity;

    NavigationItemBuilder(MainActivity activity) {
        this.activity = activity;
    }

        void addNavigationItem(LinearLayout bottomNavigation, String label, int tab) {
            LinearLayout item = new LinearLayout(activity);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            item.setPadding(activity.dp(2), activity.dp(activity.isMaterialUi() ? 8 : 4),
                    activity.dp(2), activity.dp(activity.isMaterialUi() ? 8 : 4));
    
            if (activity.isMinimalUi()) {
                TextView text = activity.text(label, 12, true, android.graphics.Color.WHITE);
                text.setGravity(Gravity.CENTER);
                text.setSingleLine(true);
                item.addView(text, new LinearLayout.LayoutParams(-1, -2));
                View indicator = new View(activity);
                LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(activity.dp(28), activity.dp(2));
                line.topMargin = activity.dp(4);
                item.addView(indicator, line);
                if (tab == 1) {
                    TextView notice = activity.text("Recover", 9, false, 0xffffbe50);
                    notice.setVisibility(View.GONE);
                    item.addView(notice);
                    activity.sessionsNavBadge = notice;
                }
                activity.registerNavigationViews(tab, null, text, indicator);
                item.setContentDescription(label);
                item.setFocusable(true);
                item.setOnClickListener(v -> activity.showTab(tab));
                bottomNavigation.addView(item, new LinearLayout.LayoutParams(0, -1, 1f));
                return;
            }
            android.widget.ImageView icon = new android.widget.ImageView(activity);
    
            int[] iconResources = {
                    R.drawable.ic_nav_monitor,
                    R.drawable.ic_nav_sessions,
                    R.drawable.ic_nav_settings,
                    R.drawable.ic_nav_about
            };
    
            icon.setImageResource(iconResources[tab]);
            icon.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);

            android.widget.FrameLayout iconHolder = new android.widget.FrameLayout(activity);
            iconHolder.addView(icon, new android.widget.FrameLayout.LayoutParams(
                    activity.dp(24), activity.dp(24), Gravity.CENTER));

            if (tab == 1) {
                View badge = new View(activity);
                android.graphics.drawable.GradientDrawable dot =
                        new android.graphics.drawable.GradientDrawable();
                dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
                dot.setColor(android.graphics.Color.rgb(245, 158, 11));
                badge.setBackground(dot);
                badge.setVisibility(View.GONE);
                android.widget.FrameLayout.LayoutParams badgeParams =
                        new android.widget.FrameLayout.LayoutParams(
                                activity.dp(7), activity.dp(7),
                                Gravity.TOP | Gravity.END);
                iconHolder.addView(badge, badgeParams);
                activity.sessionsNavBadge = badge;
            }

            item.addView(iconHolder, new LinearLayout.LayoutParams(
                    activity.dp(activity.isMaterialUi() ? 64 : 40), activity.dp(activity.isMaterialUi() ? 32 : 24)));
    
            TextView text = new TextView(activity);
            text.setText(label);
            text.setTextSize(activity.isMaterialUi() ? 12 : 10);
            text.setGravity(Gravity.CENTER);
            if (activity.isMaterialUi()) {
                text.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
                text.setSingleLine(true);
            } else text.setTypeface(null, android.graphics.Typeface.BOLD);
    
            LinearLayout.LayoutParams textParams =
                    new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                    );
            textParams.topMargin = activity.dp(activity.isMaterialUi() ? 4 : 2);
            item.addView(text, textParams);
    
            View indicator = new View(activity);
            LinearLayout.LayoutParams indicatorParams =
                    new LinearLayout.LayoutParams(activity.dp(32), activity.dp(2));
            indicatorParams.topMargin = activity.dp(3);
            if (!activity.isMaterialUi()) item.addView(indicator, indicatorParams);
            activity.registerNavigationViews(tab, icon, text,
                    activity.isMaterialUi() ? iconHolder : indicator);
    
            if (activity.isMaterialUi()) {
                item.setContentDescription(label);
                item.setFocusable(true);
                iconHolder.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
                text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            }
            item.setOnClickListener(v -> activity.showTab(tab));
    
            bottomNavigation.addView(item, new LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    1f
            ));
        }
    
}
