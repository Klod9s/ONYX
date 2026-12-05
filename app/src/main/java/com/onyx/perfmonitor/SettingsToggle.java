package com.onyx.perfmonitor;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.Gravity;
import android.widget.Switch;

/** Shared, native right-aligned switch for persistent settings in either app theme. */
final class SettingsToggle extends Switch {
    private final MainActivity activity;

    SettingsToggle(MainActivity activity) {
        super(activity);
        this.activity = activity;
        setTextColor(Color.WHITE);
        setTextSize(13);
        setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        setShowText(false);
        setSplitTrack(false);
        setSwitchPadding(activity.dp(12));
        setMinHeight(activity.dp(44));
        setMinimumHeight(activity.dp(44));
        setPadding(0, activity.dp(3), activity.dp(2), activity.dp(3));
        setSingleLine(false);
        refreshAccent();
    }

    void refreshAccent() {
        int accent = activity.getAppAccentColor();
        boolean material = activity.isMaterialUi();
        int neutral = material ? AppUiStyle.OUTLINE : 0xff374658;
        int muted = material ? AppUiStyle.MUTED : 0xff9baec2;
        int[][] states = {{android.R.attr.state_checked}, {}};
        setThumbTintList(new ColorStateList(states, new int[]{accent, muted}));
        setTrackTintList(new ColorStateList(states, new int[]{
                GlassStyle.mix(material ? AppUiStyle.BACKGROUND : 0xff19212d, accent, .48f),
                neutral}));
    }
}
