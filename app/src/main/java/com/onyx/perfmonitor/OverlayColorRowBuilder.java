package com.onyx.perfmonitor;

import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.SweepGradient;
import android.graphics.Canvas;
import android.graphics.Rect;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Builds the ONYX/CUSTOM color selector rows used by overlay settings. */
final class OverlayColorRowBuilder {
    private final MainActivity activity;

    OverlayColorRowBuilder(MainActivity activity) {
        this.activity = activity;
    }

    private Drawable createRainbowDrawable(
            java.util.function.BooleanSupplier customSelected) {

        Drawable drawable = new Drawable() {
            private final Paint paint =
                    new Paint(Paint.ANTI_ALIAS_FLAG);
            private final int[] colors = {
                    Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
                    Color.BLUE, Color.MAGENTA, Color.RED
            };

            @Override
            public void draw(Canvas canvas) {
                Rect bounds = getBounds();
                float stroke = activity.dp(4);

                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(stroke);
                paint.setShader(new SweepGradient(
                        bounds.exactCenterX(), bounds.exactCenterY(),
                        colors, null));

                float inset = stroke / 2f;
                canvas.drawOval(bounds.left + inset, bounds.top + inset,
                        bounds.right - inset, bounds.bottom - inset, paint);

                if (customSelected.getAsBoolean()) {
                    paint.setShader(null);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(activity.isMinimalUi() ? AppUiStyle.foreground(activity) : Color.WHITE);
                    paint.setTextSize(activity.dp(12));
                    paint.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText("✓", bounds.exactCenterX(),
                            bounds.exactCenterY() + activity.dp(4), paint);
                }
            }

            @Override public int getIntrinsicWidth() { return activity.dp(20); }
            @Override public int getIntrinsicHeight() { return activity.dp(20); }
            @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
            @Override public void setColorFilter(
                    android.graphics.ColorFilter filter) {
                paint.setColorFilter(filter);
            }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };

        drawable.setBounds(0, 0, activity.dp(20), activity.dp(20));
        return drawable;
    }

    void add(LinearLayout card, String prefKey, int onyxColor,
             String dialogTitle, int bottomMargin) {
        add(card, onyxColor, dialogTitle, bottomMargin,
                () -> activity.getPrefs().getInt(prefKey, onyxColor),
                value -> activity.getPrefs().edit().putInt(prefKey, value).apply(), true);
    }

    void add(LinearLayout card, int onyxColor, String dialogTitle, int bottomMargin,
             java.util.function.IntSupplier getColor, java.util.function.IntConsumer setColor,
             boolean registerAccent) {
        add(card, onyxColor, dialogTitle, bottomMargin, getColor, setColor, registerAccent, false);
    }

    void add(LinearLayout card, int onyxColor, String dialogTitle, int bottomMargin,
             java.util.function.IntSupplier getColor, java.util.function.IntConsumer setColor,
             boolean registerAccent, boolean compact) {
        final Runnable[] refreshRow = {() -> {}};
        final boolean appearance = registerAccent && !compact;
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout onyx = new LinearLayout(activity);
        onyx.setOrientation(LinearLayout.HORIZONTAL);
        onyx.setGravity(Gravity.CENTER);
        onyx.setPadding(activity.dp(compact ? 2 : 9), activity.dp(5),
                activity.dp(compact ? 2 : 9), activity.dp(5));

        android.graphics.drawable.GradientDrawable onyxBg =
                new android.graphics.drawable.GradientDrawable();
        onyxBg.setColor(Color.rgb(30, 38, 49));
        onyxBg.setCornerRadius(activity.dp(activity.isMinimalUi() ? 6 : appearance ? 14 : 50));
        if (appearance) onyx.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x22ffffff), onyxBg, null));
        else if (!compact) onyx.setBackground(onyxBg);
        onyx.setFocusable(true);

        android.widget.FrameLayout swatch = createSwatchWithCheck(onyxColor);
        TextView check = (TextView) swatch.getChildAt(1);
        onyx.addView(swatch, new LinearLayout.LayoutParams(
                activity.dp(22), activity.dp(22)));

        TextView name = activity.text(appearance ? "ONYX" : (compact ? "Onyx" : "ONYX"), appearance ? 12 : (compact ? 11 : 9), !compact, Color.WHITE);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        nameParams.setMargins(activity.dp(5), 0, 0, 0);
        onyx.addView(name, nameParams);

        onyx.setOnClickListener(v -> {
            setColor.accept(onyxColor);
            refreshRow[0].run();
        });

        LinearLayout.LayoutParams onyxParams = new LinearLayout.LayoutParams(
                0, activity.dp(appearance ? 46 : 36), 1f);
        onyxParams.setMargins(0, 0, activity.dp(4), 0);
        row.addView(onyx, onyxParams);

        LinearLayout custom = new LinearLayout(activity);
        custom.setOrientation(LinearLayout.HORIZONTAL);
        custom.setGravity(Gravity.CENTER);
        custom.setPadding(activity.dp(compact ? 2 : 9), activity.dp(5),
                activity.dp(compact ? 2 : 9), activity.dp(5));

        android.graphics.drawable.GradientDrawable customBg =
                new android.graphics.drawable.GradientDrawable();
        customBg.setColor(Color.rgb(30, 38, 49));
        customBg.setCornerRadius(activity.dp(activity.isMinimalUi() ? 6 : appearance ? 14 : 50));
        if (appearance) custom.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x22ffffff), customBg, null));
        else if (!compact) custom.setBackground(customBg);
        custom.setFocusable(true);

        Drawable rainbow = createRainbowDrawable(
                () -> getColor.getAsInt() != onyxColor);
        android.widget.ImageView rainbowView = new android.widget.ImageView(activity);
        rainbowView.setImageDrawable(rainbow);
        custom.addView(rainbowView, new LinearLayout.LayoutParams(
                activity.dp(20), activity.dp(20)));

        TextView customName = activity.text(appearance ? "Custom" : (compact ? "Custom" : "CUSTOM"), appearance ? 12 : (compact ? 11 : 9), !compact, Color.WHITE);
        LinearLayout.LayoutParams customNameParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        customNameParams.setMargins(activity.dp(6), 0, 0, 0);
        custom.addView(customName, customNameParams);

        custom.setOnClickListener(v -> activity.showCustomColorPicker(
                dialogTitle,
                getColor.getAsInt(),
                color -> {
                    setColor.accept(color);
                    refreshRow[0].run();
                }));

        LinearLayout.LayoutParams customParams = new LinearLayout.LayoutParams(
                0, activity.dp(appearance ? 46 : 36), 1f);
        customParams.setMargins(activity.dp(4), 0, 0, 0);
        row.addView(custom, customParams);

        Runnable refresh = () -> {
            boolean customSelected =
                    getColor.getAsInt() != onyxColor;
            int accent = activity.getAppAccentColor();
            int idle = activity.isMaterialUi() && appearance ? 0xff39353f : Color.rgb(55, 65, 80);
            if (appearance) {
                int base = activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : activity.isMaterialUi() ? 0xff1e1c23 : 0xff19212d;
                onyxBg.setColor(customSelected ? base : GlassStyle.mix(base, accent, .13f));
                customBg.setColor(customSelected ? GlassStyle.mix(base, accent, .13f) : base);
            }

            if (activity.isMinimalUi()) {
                onyx.setBackground(minimalChoice(accent, !customSelected));
                custom.setBackground(minimalChoice(accent, customSelected));
                name.setTextColor(AppUiStyle.foreground(activity));
                customName.setTextColor(AppUiStyle.foreground(activity));
            }
            onyxBg.setStroke(activity.dp(1), customSelected ? idle : accent);
            check.setVisibility(customSelected ? View.GONE : View.VISIBLE);
            customBg.setStroke(activity.dp(1), customSelected ? accent : idle);

            onyx.setSelected(!customSelected);
            custom.setSelected(customSelected);
            onyx.setContentDescription(dialogTitle + ": Onyx" + (!customSelected ? ", selected" : ""));
            custom.setContentDescription(dialogTitle + ": Custom" + (customSelected ? ", selected" : ""));
            onyx.invalidate();
            custom.invalidate();
            rainbow.invalidateSelf();
        };
        refreshRow[0] = refresh;
        if (registerAccent) activity.overlayColorRefreshers.add(refresh);
        refresh.run();

        activity.add(card, row, 0, bottomMargin);
    }

    /** Compact global Appearance selector; per-app rows retain their existing controls. */
    void addDropdown(LinearLayout parent, String label, String prefKey, int defaultColor, String dialogTitle) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(activity.dp(46));
        TextView title = activity.text(label, 13, false, Color.WHITE);
        row.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout picker = new LinearLayout(activity);
        picker.setGravity(Gravity.CENTER_VERTICAL);
        picker.setPadding(activity.dp(9), 0, activity.dp(8), 0);
        picker.setFocusable(true);
        View swatch = new View(activity);
        picker.addView(swatch, new LinearLayout.LayoutParams(activity.dp(20), activity.dp(20)));
        TextView value = activity.text("", 12, true, Color.WHITE);
        value.setSingleLine(true);
        value.setGravity(Gravity.CENTER);
        picker.addView(value, new LinearLayout.LayoutParams(0, -2, 1f));
        android.widget.ImageView arrow = new android.widget.ImageView(activity);
        arrow.setImageResource(R.drawable.ic_overlay_dropdown);
        arrow.setColorFilter(activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity)
                : activity.isMaterialUi() ? AppUiStyle.MUTED : 0xff919eaf);
        picker.addView(arrow, new LinearLayout.LayoutParams(activity.dp(16), activity.dp(16)));
        LinearLayout.LayoutParams pickerParams = new LinearLayout.LayoutParams(0, activity.dp(34), .87f);
        pickerParams.setMarginStart(activity.dp(8));
        row.addView(picker, pickerParams);

        Runnable refresh = () -> {
            int color = activity.getPrefs().getInt(prefKey, defaultColor);
            int accent = activity.getAppAccentColor();
            android.graphics.drawable.GradientDrawable dot = AppUiStyle.solid(color, activity.dp(10));
            dot.setStroke(activity.dp(1), activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : 0x44ffffff);
            swatch.setBackground(dot);
            value.setText(color == defaultColor ? "ONYX" : "Custom");
            int base = activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : activity.isMaterialUi() ? 0xff211f26 : 0xff19212d;
            if (activity.isMinimalUi()) {
                picker.setBackground(AppUiStyle.minimalAction(activity, accent, false,
                        activity.dp(6), activity.dp(1)));
                value.setTextColor(AppUiStyle.foreground(activity));
            } else {
                android.graphics.drawable.GradientDrawable bg =
                        AppUiStyle.solid(GlassStyle.mix(base, accent, .10f), activity.dp(18));
                bg.setStroke(activity.dp(1), accent);
                picker.setBackground(new android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(0x22ffffff), bg, null));
            }
            picker.setContentDescription(label + ": " + value.getText() + ", "
                    + String.format(java.util.Locale.US, "#%06X", color & 0xffffff));
        };
        picker.setOnClickListener(v -> {
            int current = activity.getPrefs().getInt(prefKey, defaultColor);
            showColorMenu(picker, current, defaultColor, choice -> {
                if (choice == 0) {
                    activity.getPrefs().edit().putInt(prefKey, defaultColor).apply();
                    refresh.run();
                } else {
                    activity.showCustomColorPicker(dialogTitle, current, color -> {
                        activity.getPrefs().edit().putInt(prefKey, color).apply();
                        refresh.run();
                    });
                }
            });
        });
        activity.overlayColorRefreshers.add(refresh);
        refresh.run();
        parent.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    /** Only the selected option has a persistent surface in Minimal. */
    private Drawable minimalChoice(int accent, boolean selected) {
        int radius = activity.dp(6);
        if (selected) return AppUiStyle.minimalAction(activity, accent, true, radius, activity.dp(1));
        return new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(activity.isMinimalLightUi() ? 0x18000000 : 0x22ffffff),
                null, AppUiStyle.solid(Color.WHITE, radius));
    }

    /** Match the anchored Overlay Style menu rather than the platform's light PopupMenu. */
    private void showColorMenu(View anchor, int current, int defaultColor,
                               java.util.function.IntConsumer onChoice) {
        boolean material = activity.isMaterialUi();
        int accent = activity.getAppAccentColor();
        android.graphics.drawable.GradientDrawable background = AppUiStyle.solid(
                activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : material ? AppUiStyle.CONTAINER : 0xff293440, activity.dp(activity.isMinimalUi() ? 6 : material ? 24 : 16));
        background.setStroke(activity.dp(1), activity.isMinimalUi() ? AppUiStyle.minimalLine(activity)
                : material ? AppUiStyle.OUTLINE : accent);

        android.graphics.Rect frame = new android.graphics.Rect();
        anchor.getWindowVisibleDisplayFrame(frame);
        int availableWidth = frame.width() > 0 ? frame.width()
                : activity.getResources().getDisplayMetrics().widthPixels;
        int width = Math.min(Math.max(anchor.getWidth(), activity.dp(144)),
                Math.max(1, availableWidth - activity.dp(16)));
        LinearLayout menu = new LinearLayout(activity);
        menu.setOrientation(LinearLayout.VERTICAL);
        menu.setPadding(activity.dp(5), activity.dp(6), activity.dp(5), activity.dp(6));
        android.widget.PopupWindow popup = new android.widget.PopupWindow(menu, width,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popup.setBackgroundDrawable(background);
        popup.setOutsideTouchable(true);
        popup.setElevation(activity.dp(activity.isMinimalUi() ? 0 : 8));
        popup.setInputMethodMode(android.widget.PopupWindow.INPUT_METHOD_NOT_NEEDED);

        String[] labels = {"ONYX", "Custom"};
        for (int i = 0; i < labels.length; i++) {
            final int choice = i;
            boolean selected = i == (current == defaultColor ? 0 : 1);
            LinearLayout item = new LinearLayout(activity);
            item.setGravity(Gravity.CENTER_VERTICAL);
            item.setPadding(activity.dp(10), activity.dp(6), activity.dp(8), activity.dp(6));
            item.setMinimumHeight(activity.dp(44));
            if (activity.isMinimalUi()) {
                item.setBackground(minimalChoice(accent, selected));
            } else {
                android.graphics.drawable.GradientDrawable mask =
                        AppUiStyle.solid(Color.WHITE, activity.dp(12));
                item.setBackground(new android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf((accent & 0x00ffffff) | 0x33000000),
                        selected ? AppUiStyle.solid(material ? AppUiStyle.accentContainer(accent)
                                : GlassStyle.mix(0xff293440, accent, .16f), activity.dp(12)) : null,
                        mask));
            }

            View dot = new View(activity);
            android.graphics.drawable.GradientDrawable swatch = AppUiStyle.solid(
                    i == 0 ? defaultColor : current, activity.dp(9));
            swatch.setStroke(activity.dp(1), activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : 0x44ffffff);
            if (i == 1 && current == defaultColor) {
                android.widget.ImageView rainbow = new android.widget.ImageView(activity);
                rainbow.setImageDrawable(createRainbowDrawable(() -> false));
                dot = rainbow;
            } else {
                dot.setBackground(swatch);
            }
            LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(activity.dp(18), activity.dp(18));
            dotParams.setMarginEnd(activity.dp(8));
            item.addView(dot, dotParams);
            TextView title = activity.text(labels[i], 13, selected, Color.WHITE);
            if (activity.isMinimalUi()) title.setTextColor(AppUiStyle.foreground(activity));
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.END);
            item.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView check = activity.text(selected ? "✓" : "", 14, true, accent);
            if (activity.isMinimalUi()) check.setTextColor(AppUiStyle.foreground(activity));
            check.setGravity(Gravity.CENTER);
            item.addView(check, new LinearLayout.LayoutParams(activity.dp(20), -2));
            item.setContentDescription(labels[i] + (selected ? ", selected" : ""));
            item.setSelected(selected);
            item.setFocusable(true);
            item.setOnClickListener(v -> {
                popup.dismiss();
                onChoice.accept(choice);
            });
            menu.addView(item, new LinearLayout.LayoutParams(-1, -2));
        }

        popup.showAsDropDown(anchor, 0, activity.dp(4), Gravity.END);
    }

    private android.widget.FrameLayout createSwatchWithCheck(int color) {
        android.widget.FrameLayout frame = new android.widget.FrameLayout(activity);

        View circle = new View(activity);
        android.graphics.drawable.GradientDrawable circleBg =
                new android.graphics.drawable.GradientDrawable();
        circleBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        circleBg.setColor(color);
        circle.setBackground(circleBg);

        frame.addView(circle, new android.widget.FrameLayout.LayoutParams(
                activity.dp(22), activity.dp(22)));

        TextView check = new TextView(activity);
        check.setText("✓");
        check.setTextSize(12);
        check.setTypeface(android.graphics.Typeface.DEFAULT,
                android.graphics.Typeface.BOLD);
        check.setIncludeFontPadding(false);
        check.setGravity(Gravity.CENTER);
        check.setTextColor(
                androidx.core.graphics.ColorUtils.calculateLuminance(color) > 0.6
                        ? Color.BLACK : Color.WHITE);
        check.setVisibility(View.GONE);

        frame.addView(check, new android.widget.FrameLayout.LayoutParams(
                activity.dp(22), activity.dp(22)));
        return frame;
    }
}
