package com.onyx.perfmonitor;

import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;

final class SessionsPageBuilder {
    private final MainActivity activity;

    SessionsPageBuilder(MainActivity activity) {
        this.activity = activity;
    }

    View build() {
        LinearLayout page = new LinearLayout(activity);
        page.setOrientation(LinearLayout.VERTICAL);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setClipToPadding(false);
        root.setBackgroundColor(activity.pageColor());
        root.setPadding(activity.dp(18), activity.dp(8), activity.dp(18), 0);

        boolean material = activity.isMaterialUi();
        LinearLayout sessionsHeader = activity.tabHeader(R.drawable.ic_nav_sessions, "SESSIONS");

        // count pill, same style as the status pill on Monitor
        LinearLayout countPill = new LinearLayout(activity);
        countPill.setGravity(Gravity.CENTER_VERTICAL);
        countPill.setPadding(activity.dp(12), activity.dp(7), activity.dp(12), activity.dp(7));

        android.graphics.drawable.GradientDrawable countBg =
                new android.graphics.drawable.GradientDrawable();
        countBg.setColor(material ? AppUiStyle.SURFACE : Color.rgb(25, 33, 45));
        countBg.setCornerRadius(activity.dp(50));
        if (!material) countBg.setStroke(activity.dp(1), Color.rgb(43, 52, 65));
        countPill.setBackground(countBg);

        activity.sessionsCount = activity.text(material ? "0 saved" : "0 SAVED",
                material ? 12 : 10, true, material ? AppUiStyle.MUTED : Color.rgb(205, 214, 225));
        activity.sessionsCount.setLetterSpacing(material ? 0f : 0.08f);
        activity.sessionsCount.setSingleLine(true);
        countPill.addView(activity.sessionsCount);
        if (material) {
            Runnable refreshCount = () -> {
                int accent = activity.getAppAccentColor();
                countBg.setColor(GlassStyle.mix(AppUiStyle.SURFACE, accent, .12f));
                activity.sessionsCount.setTextColor(GlassStyle.mix(AppUiStyle.MUTED, accent, .30f));
            };
            activity.appAccentRefreshers.add(refreshCount);
            refreshCount.run();
        }

        LinearLayout.LayoutParams countParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        countParams.rightMargin = activity.dp(4);
        if (!material && !activity.isMinimalUi()) sessionsHeader.addView(countPill, countParams);

        activity.sessionsActions = new LinearLayout(activity);
        activity.sessionsActions.setOrientation(LinearLayout.HORIZONTAL);
        if (activity.isMinimalUi()) {
            TextView importText = activity.text("Import", 12, true, activity.getAppAccentColor());
            TextView moreText = activity.text("More", 12, true, activity.getAppAccentColor());
            for (TextView action : new TextView[]{importText, moreText}) {
                action.setGravity(Gravity.CENTER);
                action.setMinWidth(activity.dp(52));
                action.setFocusable(true);
                action.setBackground(AppUiStyle.actionRipple(Color.TRANSPARENT, activity.dp(6)));
                activity.appAccentTextViews.add(action);
                // Match tabHeader's 44 dp height so the title shares the other tabs' baseline.
                activity.sessionsActions.addView(action, new LinearLayout.LayoutParams(-2, activity.dp(44)));
            }
            importText.setOnClickListener(v -> activity.importSession());
            moreText.setOnClickListener(v -> activity.showTopMenu(v));
        } else {
        android.widget.ImageButton importButton = activity.headerIcon(R.drawable.ic_import, "Import CSV",
                v -> activity.importSession());
        android.widget.ImageButton moreButton = activity.headerIcon(R.drawable.ic_more_vert, "More options",
                v -> activity.showTopMenu(v));
        if (material) {
            importButton.setColorFilter(Color.WHITE);
            moreButton.setColorFilter(AppUiStyle.MUTED);
            // Rebuild the tonal ripple whenever the app accent changes.
            Runnable refreshImport = () -> importButton.setBackground(AppUiStyle.actionRipple(
                    AppUiStyle.actionColor(activity.getAppAccentColor()), activity.dp(24)));
            activity.appAccentRefreshers.add(refreshImport);
            refreshImport.run();
            moreButton.setBackground(AppUiStyle.solid(AppUiStyle.SURFACE, activity.dp(24)));
        }
        int actionSize = activity.dp(material ? 48 : 44);
        LinearLayout.LayoutParams importParams = new LinearLayout.LayoutParams(actionSize, actionSize);
        if (material) importParams.rightMargin = activity.dp(8);
        activity.sessionsActions.addView(importButton, importParams);
        activity.sessionsActions.addView(moreButton, new LinearLayout.LayoutParams(actionSize, actionSize));
        }
        sessionsHeader.addView(activity.sessionsActions);

        activity.sessionsCancel = activity.text("CANCEL", 13, true, activity.getAppAccentColor());
        activity.sessionsCancel.setPadding(activity.dp(12), activity.dp(10), activity.dp(4), activity.dp(10));

        activity.add(page, sessionsHeader, 0, material || activity.isMinimalUi() ? 8 : 12);
        LinearLayout status = new LinearLayout(activity);
        status.setOrientation(LinearLayout.VERTICAL);
        if (activity.isMinimalUi()) {
            activity.sessionsCount.setTextColor(AppUiStyle.minimalMuted(activity));
            activity.add(status, activity.text("Tap to open · Swipe for actions", 11, false, AppUiStyle.minimalMuted(activity)), 0, 4);
            countPill.removeView(activity.sessionsCount);
            activity.add(status, activity.sessionsCount, 0, 8);
        }
        if (material) {
            LinearLayout statusRow = new LinearLayout(activity);
            statusRow.setGravity(Gravity.CENTER_VERTICAL);
            statusRow.addView(countPill, countParams);
            TextView hint = activity.text("Tap to open · Swipe to compare or delete", 11, false, AppUiStyle.MUTED);
            hint.setPadding(activity.dp(4), 0, 0, 0);
            statusRow.addView(hint, new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
            activity.add(status, statusRow, 0, 16);
        }
        activity.sessionGroups.attach(status);
        if (status.getChildCount() > 0) page.addView(status, new LinearLayout.LayoutParams(-1, -2));
        page.setClipToPadding(false);

        activity.pinBanner = new LinearLayout(activity);
        activity.pinBanner.setOrientation(LinearLayout.HORIZONTAL);
        activity.pinBanner.setGravity(Gravity.CENTER_VERTICAL);
        activity.pinBanner.setPadding(activity.dp(12), 0, activity.dp(4), 0);
        activity.pinBanner.setVisibility(View.GONE);

        activity.pinBannerBg = new android.graphics.drawable.GradientDrawable();
        activity.pinBannerBg.setCornerRadius(activity.dp(material ? 20 : 10));
        activity.pinBanner.setBackground(activity.pinBannerBg);

        activity.pinBannerText = activity.text("Pinned as A · swipe or tap another to compare",
                13, false, material ? Color.WHITE : activity.getAppAccentColor());
        activity.pinBanner.addView(activity.pinBannerText, new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        activity.pinBannerCancel = activity.text("Cancel", 13, true, Color.WHITE);
        activity.pinBannerCancel.setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10));
        activity.pinBannerCancel.setOnClickListener(v -> {
            activity.pinnedFile = null;
            activity.updatePinUi(true);
        });
        activity.pinBanner.addView(activity.pinBannerCancel);

        LinearLayout.LayoutParams bannerParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        activity.pinBanner.setMinimumHeight(activity.dp(material ? 48 : 40));
        bannerParams.bottomMargin = activity.dp(12);
        page.addView(activity.pinBanner, bannerParams);

        // Interrupted overlay recording recovery banner
        activity.recoveryBanner = new LinearLayout(activity);
        activity.recoveryBanner.setOrientation(LinearLayout.HORIZONTAL);
        activity.recoveryBanner.setGravity(Gravity.CENTER_VERTICAL);
        activity.recoveryBanner.setPadding(
                activity.dp(12), activity.dp(8), activity.dp(6), activity.dp(8));
        activity.recoveryBanner.setVisibility(View.GONE);

        android.graphics.drawable.GradientDrawable recoveryBg =
                new android.graphics.drawable.GradientDrawable();
        recoveryBg.setColor(material ? GlassStyle.mix(AppUiStyle.CONTAINER, 0xfff59e0b, .16f)
                : Color.argb(30, 245, 158, 11));
        recoveryBg.setCornerRadius(activity.dp(material ? 20 : 10));
        if (!material) recoveryBg.setStroke(activity.dp(1), Color.argb(110, 245, 158, 11));
        activity.recoveryBanner.setBackground(recoveryBg);

        activity.recoveryBannerText = activity.text(
                "", 12, true, Color.rgb(252, 211, 77));
        activity.recoveryBanner.addView(
                activity.recoveryBannerText,
                new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        activity.recoveryBannerRecover = activity.text(
                "Recover", 12, true, Color.WHITE);
        activity.recoveryBannerRecover.setPadding(
                activity.dp(10), activity.dp(6), activity.dp(10), activity.dp(6));
        activity.recoveryBannerRecover.setOnClickListener(
                v -> activity.recoverPendingRecordings());
        activity.recoveryBanner.addView(activity.recoveryBannerRecover);

        activity.recoveryBannerDelete = activity.text(
                "Delete", 12, true, Color.rgb(240, 104, 122));
        activity.recoveryBannerDelete.setPadding(
                activity.dp(8), activity.dp(6), activity.dp(10), activity.dp(6));
        activity.recoveryBannerDelete.setOnClickListener(
                v -> activity.confirmDeleteRecoveryRecordings());
        activity.recoveryBanner.addView(activity.recoveryBannerDelete);

        LinearLayout.LayoutParams recoveryParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        recoveryParams.bottomMargin = activity.dp(12);
        page.addView(activity.recoveryBanner, recoveryParams);

        // Empty-state card
        activity.sessionsEmpty = activity.text(
                "No saved sessions yet.\nStart a session on the Monitor tab and it will show up here.",
                material ? 15 : 13, false, material ? AppUiStyle.MUTED : Color.rgb(145, 160, 180));
        activity.sessionsEmpty.setLineSpacing(activity.dp(3), 1f);
        activity.sessionsEmpty.setPadding(activity.dp(material ? 20 : 14), activity.dp(material ? 28 : 16),
                activity.dp(material ? 20 : 14), activity.dp(material ? 28 : 16));
        if (material) activity.sessionsEmpty.setGravity(Gravity.CENTER);
        activity.sessionsEmpty.setBackground(activity.cardBg(14));
        activity.sessionsEmpty.setElevation(material || activity.isMinimalUi() ? 0 : activity.dp(3));
        activity.add(page, activity.sessionsEmpty, 0, 8);

        // Pin/recovery notices must never squeeze the RecyclerView to zero.
        // Only the header scrolls on overflow, so swipe gestures stay on the list.
        android.widget.ScrollView notices = new android.widget.ScrollView(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                if (activity.sessionsList.getVisibility() == VISIBLE
                        && MeasureSpec.getMode(heightSpec) == MeasureSpec.AT_MOST) {
                    int available = MeasureSpec.getSize(heightSpec);
                    // The comparison hint replaces the normal instructions on short windows.
                    boolean pinned = activity.pinBanner.getVisibility() == VISIBLE;
                    status.setVisibility(pinned && available < activity.dp(360) ? GONE : VISIBLE);
                    int reserve = pinned ? Math.min(available / 3, activity.dp(96))
                            : Math.min(available / 2, activity.dp(144));
                    heightSpec = MeasureSpec.makeMeasureSpec(available - reserve, MeasureSpec.AT_MOST);
                } else {
                    status.setVisibility(VISIBLE);
                }
                super.onMeasure(widthSpec, heightSpec);
            }

            @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
                super.onLayout(changed, l, t, r, b);
                // At very large font sizes bring Cancel into view once per pin or resize.
                boolean pinned = activity.pinBanner.getVisibility() == VISIBLE;
                if (pinned && (!wasPinned || changed)) {
                    scrollTo(0, Math.max(0, activity.pinBanner.getBottom() + activity.dp(8) - getHeight()));
                } else if (!pinned && wasPinned) {
                    scrollTo(0, 0);
                }
                wasPinned = pinned;
            }

            private boolean wasPinned;
        };
        notices.addView(page);
        root.addView(notices, new LinearLayout.LayoutParams(-1, -2));

        // The list
        if (activity.sessionsAdapter != null) activity.sessionsAdapter.close();
        activity.sessionsAdapter = new SessionsAdapter(activity, new SessionsAdapter.Host() {
            @Override public boolean isPinned(String name) {
                return name.equals(activity.pinnedFile);
            }
            @Override public void onCardTap(String name) { activity.onSessionTapped(name); }
            @Override public void onMenu(View anchor, String name) {
                activity.showSessionMenu(anchor, name);
            }
        });

        activity.sessionsList = new RecyclerView(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int edge = activity.dp(8);
                int bottom = MeasureSpec.getSize(heightSpec) < activity.dp(240) ? edge : activity.dp(90);
                if (getPaddingBottom() != bottom) setPadding(edge, 0, edge, bottom);
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        activity.sessionsList.setLayoutManager(new LinearLayoutManager(activity));
        activity.sessionsList.setAdapter(activity.sessionsAdapter);
        activity.appAccentRefreshers.add(() -> {
            activity.sessionsAdapter.refreshAccent();
            activity.sessionsCancel.setTextColor(activity.getAppAccentColor());
            activity.updatePinUi(false);
        });
        activity.sessionsList.setClipToPadding(false);
        activity.sessionsList.setPadding(activity.dp(8), 0, activity.dp(8), activity.dp(90));
        activity.sessionsList.setOverScrollMode(View.OVER_SCROLL_NEVER);

        if (activity.sessionsList.getItemAnimator() instanceof SimpleItemAnimator) {
            ((SimpleItemAnimator) activity.sessionsList.getItemAnimator())
                    .setSupportsChangeAnimations(false);
        }
        new ItemTouchHelper(activity.createSessionsSwipeCallback()).attachToRecyclerView(activity.sessionsList);

        LinearLayout.LayoutParams listParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        listParams.setMargins(-activity.dp(8), 0, -activity.dp(8), 0);
        root.addView(activity.sessionsList, listParams);

        return root;
    }
}
