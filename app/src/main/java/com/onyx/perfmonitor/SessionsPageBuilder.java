package com.onyx.perfmonitor;

import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.SimpleItemAnimator;

final class SessionsPageBuilder {
    private final MainActivity activity;
    private LinearLayout sessionsActions, dock, pinActions;
    private TextView clear;
    private ImageButton compare, group;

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

        sessionsActions = new LinearLayout(activity);
        sessionsActions.setOrientation(LinearLayout.HORIZONTAL);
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
                sessionsActions.addView(action, new LinearLayout.LayoutParams(-2, activity.dp(44)));
            }
            importText.setOnClickListener(v -> activity.importSession());
            moreText.setOnClickListener(v -> activity.showTopMenu(v));
        } else {
            ImageButton importButton = activity.headerIcon(R.drawable.ic_import, "Import CSV",
                    v -> activity.importSession());
            ImageButton moreButton = activity.headerIcon(R.drawable.ic_more_vert, "More options",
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
            sessionsActions.addView(importButton, importParams);
            sessionsActions.addView(moreButton, new LinearLayout.LayoutParams(actionSize, actionSize));
        }
        sessionsHeader.addView(sessionsActions);

        clear = activity.text("", 13, true, activity.getAppAccentColor());
        clear.setPadding(activity.dp(8), 0, activity.dp(8), 0);
        clear.setGravity(Gravity.CENTER);
        clear.setMinHeight(activity.dp(44));
        clear.setFocusable(true);
        clear.setOnClickListener(v -> activity.clearPins());
        sessionsHeader.addView(clear);
        activity.add(page, sessionsHeader, 0, 0);

        activity.sessionGroups.attach(page);
        page.setClipToPadding(false);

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
                "",
                material ? 15 : 13, false, material ? AppUiStyle.MUTED : Color.rgb(145, 160, 180));
        activity.sessionsEmpty.setLineSpacing(activity.dp(3), 1f);
        activity.sessionsEmpty.setPadding(activity.dp(material ? 20 : 14), activity.dp(material ? 28 : 16),
                activity.dp(material ? 20 : 14), activity.dp(material ? 28 : 16));
        if (material) activity.sessionsEmpty.setGravity(Gravity.CENTER);
        activity.sessionsEmpty.setBackground(activity.cardBg(14));
        activity.sessionsEmpty.setElevation(material || activity.isMinimalUi() ? 0 : activity.dp(3));
        activity.add(page, activity.sessionsEmpty, 0, 8);

        // Leave room for the list on short displays, even with a recovery notice.
        android.widget.ScrollView notices = new android.widget.ScrollView(activity) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                if (activity.sessionsList.getVisibility() == VISIBLE
                        && MeasureSpec.getMode(heightSpec) == MeasureSpec.AT_MOST) {
                    int available = MeasureSpec.getSize(heightSpec);
                    int reserve = Math.min(available / 2, activity.dp(144));
                    heightSpec = MeasureSpec.makeMeasureSpec(available - reserve, MeasureSpec.AT_MOST);
                }
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        notices.addView(page);
        root.addView(notices, new LinearLayout.LayoutParams(-1, -2));

        // The list
        if (activity.sessionsAdapter != null) activity.sessionsAdapter.close();
        activity.sessionsAdapter = new SessionsAdapter(activity, new SessionsAdapter.Host() {
            @Override public boolean selecting() { return activity.pins.size() > 0; }
            @Override public String pinBadge(String name) { return activity.pins.badge(name); }
            @Override public void onPin(String name) { activity.togglePin(name); }
            @Override public void onSection(String name) { activity.sessionGroups.toggleSection(name); }
            @Override public void onCardTap(String name) { activity.onSessionTapped(name); }
            @Override public void onMenu(View anchor, String name) {
                activity.showSessionMenu(anchor, name);
            }
        });

        activity.sessionsList = new RecyclerView(activity);
        activity.sessionsList.setLayoutManager(new LinearLayoutManager(activity));
        activity.sessionsList.setAdapter(activity.sessionsAdapter);
        activity.appAccentRefreshers.add(() -> {
            activity.sessionsAdapter.refreshAppearance();
            updatePins();
        });
        activity.sessionsList.setClipToPadding(false);
        activity.sessionsList.setPadding(activity.dp(8), 0, activity.dp(8), activity.dp(8));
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

        FrameLayout content = new FrameLayout(activity);
        content.addView(root, new FrameLayout.LayoutParams(-1, -1));
        dock = new LinearLayout(activity);
        dock.setOrientation(LinearLayout.VERTICAL);
        dock.setGravity(Gravity.CENTER_HORIZONTAL);
        dock.setClipChildren(false);
        pinActions = new LinearLayout(activity);
        pinActions.setGravity(Gravity.CENTER);
        pinActions.setClipChildren(false);
        compare = pinAction(R.drawable.ic_session_compare, "Compare", v -> activity.comparePins());
        group = pinAction(R.drawable.ic_session_group, "Group", v -> {
            if (activity.pins.size() > 0) activity.sessionGroups.choose(activity.pins.snapshot());
        });
        int target = activity.dp(48);
        LinearLayout.LayoutParams first = new LinearLayout.LayoutParams(target, target);
        first.setMarginEnd(activity.dp(2));
        pinActions.addView(compare, first);
        pinActions.addView(group, new LinearLayout.LayoutParams(target, target));
        LinearLayout.LayoutParams buttons = new LinearLayout.LayoutParams(-2, -2);
        buttons.gravity = Gravity.END;
        buttons.setMargins(activity.dp(12), 0, activity.dp(12), activity.dp(8));
        dock.addView(pinActions, buttons);
        content.addView(dock, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        dock.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int edge = activity.dp(8);
            activity.sessionsList.setPadding(edge, 0, edge, b - t + edge);
        });
        updatePins();
        return content;
    }

    void addUndoBar(View bar) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(activity.dp(16), 0, activity.dp(16), activity.dp(16));
        dock.addView(bar, lp);
    }

    private ImageButton pinAction(int icon, String label, View.OnClickListener listener) {
        ImageButton button = activity.headerIcon(icon, label, listener);
        button.setStateListAnimator(null);
        button.setBackgroundTintList(null);
        return button;
    }

    private void stylePinAction(ImageButton button, boolean primary) {
        int accent = activity.getAppAccentColor();
        int surface = activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity)
                : activity.isMaterialUi() ? AppUiStyle.CONTAINER : Color.rgb(25, 33, 45);
        int fill = primary ? (activity.isMaterialUi() ? AppUiStyle.actionColor(accent) : accent) : surface;
        int ink = primary ? (activity.isMaterialUi() ? Color.WHITE : activity.pageColor()) : accent;
        if (!button.isEnabled()) ink = GlassStyle.mix(surface, AppUiStyle.foreground(activity), .38f);

        // HYDRA-sized 40 dp circle inside a 48 dp touch target.
        int radius = activity.dp(20);
        android.graphics.drawable.GradientDrawable circle = AppUiStyle.solid(fill, radius);
        if (!primary) circle.setStroke(activity.dp(1), activity.isMinimalUi()
                ? AppUiStyle.minimalLine(activity) : GlassStyle.mix(surface, ink, .45f));
        android.graphics.drawable.RippleDrawable ripple = new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(
                        androidx.core.graphics.ColorUtils.setAlphaComponent(ink, 42)), circle, null);
        button.setBackground(new android.graphics.drawable.InsetDrawable(ripple, activity.dp(4)));
        int pad = activity.dp(12);
        button.setPadding(pad, pad, pad, pad);
        button.setColorFilter(ink);
        button.setElevation(activity.dp(button.isEnabled() ? 5 : 2));
    }

    void updatePins() {
        int count = activity.pins.size();
        boolean active = count > 0;
        int accent = activity.getAppAccentColor();
        sessionsActions.setVisibility(active ? View.GONE : View.VISIBLE);
        clear.setText("Clear (" + count + ")");
        clear.setTextColor(accent);
        clear.setVisibility(active ? View.VISIBLE : View.GONE);
        activity.sessionGroups.updateHint();
        pinActions.setVisibility(active ? View.VISIBLE : View.GONE);
        if (!active) return;
        boolean pair = activity.pins.canCompare();
        compare.setEnabled(pair);
        compare.setContentDescription(pair ? "Compare pinned sessions" : "Compare requires exactly two pins");
        compare.setTooltipText(pair ? "Compare" : "Pin exactly two sessions to compare");
        stylePinAction(compare, false);
        stylePinAction(group, true);
    }
}
