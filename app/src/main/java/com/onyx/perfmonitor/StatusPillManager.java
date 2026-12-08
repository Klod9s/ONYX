package com.onyx.perfmonitor;

import android.graphics.Color;

/** Owns the monitor status pill text and indicator color. */
final class StatusPillManager {
    private final MainActivity activity;

    StatusPillManager(MainActivity activity) {
        this.activity = activity;
    }

    void setStatus(String text, boolean error) {
        if (activity.status == null) return;
        activity.status.setText(activity.isMinimalUi() ? text.replace("RECORDING", "REC") : text);
        if (activity.isMinimalUi()) activity.status.setTextColor(error ? AppUiStyle.textColor(activity, 0xfff0687a) : AppUiStyle.foreground(activity));
        if (activity.statusDotBg != null) {
            int dotColor;
            if (error) {
                dotColor = Color.rgb(240, 104, 122); // disconnected
            } else if (activity.running) {
                dotColor = AppColors.compareB(activity);
            } else {
                dotColor = activity.getAppAccentColor();
            }
            activity.statusDotBg.setColor(dotColor);
        }
    }

    void setMonitoringStatus(String actualMode, boolean recording) {
        boolean connecting = android.os.Build.VERSION.SDK_INT >= 30
                && WirelessAdbBackend.selectedForDisplay(activity)
                && !"WADB".equals(actualMode);
        if (connecting) {
            String state = WirelessAdbBackend.shortStatus(activity);
            setStatus(state, !"WADB · READY".equals(state));
        } else if (actualMode == null || actualMode.isEmpty()) {
            setStatus("CHECKING…", false);
        } else {
            setStatus(actualMode + (recording ? " · RECORDING" : " · READY"), false);
        }
    }

    void refresh() {
        setMonitoringStatus(activity.cachedMonitoringMode, activity.running);
    }
}
