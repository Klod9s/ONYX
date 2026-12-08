package com.onyx.perfmonitor;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.widget.Switch;

/** Shared, native right-aligned switch for persistent settings in either app theme. */
final class SettingsToggle extends Switch {
    private final MainActivity activity;

    SettingsToggle(MainActivity activity) {
        super(activity);
        this.activity = activity;
        setTextColor(AppUiStyle.foreground(activity));
        setTextSize(13);
        setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        setShowText(false);
        setSplitTrack(false);
        // Use explicit drawable dimensions rather than scaling the entire row.
        // Native Switch retains checked state, drag handling and accessibility.
        GradientDrawable track = AppUiStyle.solid(Color.WHITE, activity.dp(10));
        track.setSize(activity.dp(36), activity.dp(20));
        setTrackDrawable(track);
        GradientDrawable thumb = AppUiStyle.solid(Color.WHITE, activity.dp(8));
        thumb.setSize(activity.dp(16), activity.dp(16));
        setThumbDrawable(new InsetDrawable(thumb, activity.dp(2)));
        setSwitchMinWidth(activity.dp(36));
        setSwitchPadding(activity.dp(8));
        setBackground(new RippleDrawable(ColorStateList.valueOf(0x18ffffff), null,
                AppUiStyle.solid(Color.WHITE, activity.dp(8))));
        setMinHeight(activity.dp(36));
        setMinimumHeight(activity.dp(36));
        setPadding(0, activity.dp(1), activity.dp(2), activity.dp(1));
        setSingleLine(false);
        refreshAccent();
    }

    void refreshAccent() {
        int accent = activity.getAppAccentColor();
        boolean material = activity.isMaterialUi();
        int neutral = activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : material ? AppUiStyle.OUTLINE : 0xff374658;
        int muted = activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : material ? AppUiStyle.MUTED : 0xff9baec2;
        int[][] states = {{android.R.attr.state_checked}, {}};
        setThumbTintList(new ColorStateList(states, new int[]{accent, muted}));
        setTrackTintList(new ColorStateList(states, new int[]{
                GlassStyle.mix(activity.isMinimalUi() ? AppUiStyle.minimalBg(activity) : material ? AppUiStyle.BACKGROUND : 0xff19212d, accent, .48f),
                neutral}));
    }
}
