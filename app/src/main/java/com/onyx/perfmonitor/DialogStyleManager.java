package com.onyx.perfmonitor;

import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.widget.Button;
import android.widget.TextView;
import android.app.AlertDialog;

/** Applies ONYX's shared dark styling to standard alert dialogs. */
final class DialogStyleManager {
    private final MainActivity activity;

    DialogStyleManager(MainActivity activity) {
        this.activity = activity;
    }

    void show(AlertDialog.Builder builder, boolean destructive) {
        show(builder.create(), destructive);
    }

    void show(AlertDialog dialog, boolean destructive) {
        dialog.setOnShowListener(ignored -> {
            GradientDrawable background = new GradientDrawable();
            background.setColor(activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : activity.isMaterialUi() ? AppUiStyle.CONTAINER : Color.rgb(25, 33, 45));
            background.setCornerRadius(activity.dp(activity.isMinimalUi() ? 6 : activity.isMaterialUi() ? 28 : 16));
            if (!activity.isMaterialUi()) background.setStroke(activity.dp(1), activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : Color.rgb(55, 70, 88));

            if (dialog.getWindow() != null) {
                dialog.getWindow().setBackgroundDrawable(background);
            }

            int titleId = activity.getResources()
                    .getIdentifier("alertTitle", "id", "android");
            TextView title = dialog.findViewById(titleId);
            if (title != null) {
                title.setTextColor(AppUiStyle.foreground(activity));
                if (activity.isMaterialUi()) title.setTextSize(22);
            }

            TextView message = dialog.findViewById(android.R.id.message);
            if (message != null) {
                message.setTextColor(AppUiStyle.textColor(activity, Color.rgb(210, 220, 232)));
            }

            int accent = activity.getAppAccentColor();
            int positiveColor = destructive
                    ? Color.rgb(240, 135, 135) : accent;

            Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            Button negative = dialog.getButton(AlertDialog.BUTTON_NEGATIVE);
            Button neutral = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);

            if (positive != null) positive.setTextColor(positiveColor);
            if (negative != null) {
                negative.setTextColor(Color.rgb(145, 158, 175));
            }
            if (neutral != null) {
                neutral.setTextColor(Color.rgb(145, 158, 175));
            }
            if (activity.isMinimalUi()) {
                for (Button button : new Button[]{positive, negative, neutral}) {
                    if (button == null) continue;
                    button.setAllCaps(false);
                    button.setBackgroundTintList(null);
                    button.setStateListAnimator(null);
                    button.setBackground(AppUiStyle.actionRipple(Color.TRANSPARENT, activity.dp(6)));
                    button.setElevation(0f);
                    button.setTextColor(button == positive && destructive ? AppUiStyle.textColor(activity, positiveColor) : accent);
                }
            } else if (activity.isMaterialUi()) {
                styleMaterialButton(positive, positiveColor, true);
                styleMaterialButton(negative, AppUiStyle.MUTED, false);
                styleMaterialButton(neutral, accent, false);
            }
        });

        dialog.show();
    }

    private void styleMaterialButton(Button button, int color, boolean filled) {
        if (button == null) return;
        int radius = activity.dp(24);
        button.setBackgroundTintList(null);
        button.setStateListAnimator(null);
        button.setElevation(0f);
        button.setAllCaps(false);
        button.setTextColor(filled ? Color.WHITE : color);
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff),
                filled ? AppUiStyle.solid(AppUiStyle.actionColor(color), radius) : null,
                AppUiStyle.solid(Color.WHITE, radius)));
    }
}
