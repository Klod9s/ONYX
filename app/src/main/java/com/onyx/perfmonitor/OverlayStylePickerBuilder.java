package com.onyx.perfmonitor;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

/** Builds the Classic/Strip overlay-style selector in Settings. */
final class OverlayStylePickerBuilder {
    private final MainActivity activity;

    OverlayStylePickerBuilder(MainActivity activity) {
        this.activity = activity;
    }

    void build(LinearLayout card) {
        build(card, activity.getPrefs().getInt("overlay_style", 0),
                value -> activity.getPrefs().edit().putInt("overlay_style", value).apply(), true);
    }

    void build(LinearLayout card, int saved, java.util.function.IntConsumer onChange,
               boolean registerAccent) {
        TextView label = new TextView(activity);
        label.setText("Overlay style");
        label.setTextColor(Color.WHITE);
        label.setTextSize(13);
        activity.add(card, label, 0, 2);

        RadioGroup group = new RadioGroup(activity);
        group.setOrientation(RadioGroup.HORIZONTAL);

        String[] names = {"Classic", "Strip", "Custom"};
        final int[] selected = {saved};
        TextView chosen = activity.text("", 12, true, activity.getAppAccentColor());
        chosen.setGravity(android.view.Gravity.CENTER);
        chosen.setPadding(activity.dp(8), activity.dp(8), activity.dp(8), activity.dp(8));
        Runnable refresh = () -> {
            chosen.setText("Choose layout · " + CustomOverlayStore.styleName(activity.getPrefs(),
                    CustomOverlayLayout.isCustom(selected[0]) ? selected[0] : CustomOverlayLayout.FIRST_STYLE));
            chosen.setTextColor(activity.getAppAccentColor());
            boolean custom = CustomOverlayLayout.isCustom(selected[0]);
            chosen.setVisibility(custom ? View.VISIBLE : View.GONE);
            // Classic/Strip switches are not consulted in custom mode.
            for (int i = 0; i < card.getChildCount(); i++) {
                View child = card.getChildAt(i);
                if (child instanceof android.widget.CheckBox) child.setEnabled(!custom);
            }
        };
        if (registerAccent) activity.appAccentRefreshers.add(refresh);
        ColorStateList tint = ColorStateList.valueOf(activity.getAppAccentColor());

        for (int i = 0; i < names.length; i++) {
            RadioButton button = new RadioButton(activity);
            button.setId(View.generateViewId());
            button.setText(names[i]);
            button.setTextColor(Color.WHITE);
            button.setButtonTintList(tint);
            if (registerAccent) activity.appAccentRadioButtons.add(button);
            group.addView(button, new RadioGroup.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (i == (CustomOverlayLayout.isCustom(saved) ? 2 : saved)) button.setChecked(true);
        }

        group.setOnCheckedChangeListener((radioGroup, checkedId) -> {
            int index = radioGroup.indexOfChild(
                    radioGroup.findViewById(checkedId));
            if (index < 0) return;
            selected[0] = index == 2
                    ? (CustomOverlayLayout.isCustom(selected[0]) ? selected[0] : CustomOverlayLayout.FIRST_STYLE)
                    : index;
            onChange.accept(selected[0]);
            refresh.run();
        });

        activity.add(card, group, 0, 2);
        chosen.setOnClickListener(v -> chooseCustom(activity, selected[0], style -> {
            selected[0] = style;
            onChange.accept(style);
            refresh.run();
        }));
        activity.add(card, chosen, 0, 2);
        if (registerAccent) {
            TextView editor = activity.text("Open Overlay Builder", 13, true, activity.getAppAccentColor());
            editor.setGravity(android.view.Gravity.CENTER);
            editor.setPadding(activity.dp(8), activity.dp(12), activity.dp(8), activity.dp(12));
            Runnable styleEditor = () -> {
                int accent = activity.getAppAccentColor();
                android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
                bg.setColor((accent & 0x00ffffff) | 0x14000000);
                bg.setCornerRadius(activity.dp(12));
                bg.setStroke(activity.dp(1), accent);
                editor.setBackground(new android.graphics.drawable.RippleDrawable(
                        ColorStateList.valueOf((accent & 0x00ffffff) | 0x28000000), bg, null));
                editor.setTextColor(accent);
            };
            activity.appAccentRefreshers.add(styleEditor);
            styleEditor.run();
            editor.setOnClickListener(v -> CustomOverlayEditor.choose(activity, refresh));
            editor.setFocusable(true);
            activity.add(card, editor, 0, 8);
            activity.add(card, activity.text("Custom layouts use their own element visibility; the switches above apply to Classic and Strip.",
                    11, false, 0xff919eaf), 0, 6);
        }
        refresh.run();
    }
    static void chooseCustom(MainActivity activity, int current, java.util.function.IntConsumer onChange) {
        String[] names = new String[CustomOverlayLayout.SLOT_COUNT];
        for (int i = 0; i < names.length; i++) names[i] = (i + 1) + ". " +
                CustomOverlayStore.styleName(activity.getPrefs(), CustomOverlayLayout.FIRST_STYLE + i);
        new DialogStyleManager(activity).show(activity.darkDialogBuilder()
                .setTitle("Choose custom layout")
                .setSingleChoiceItems(names, CustomOverlayLayout.isCustom(current)
                        ? current - CustomOverlayLayout.FIRST_STYLE : -1, (d, which) -> {
                    onChange.accept(CustomOverlayLayout.FIRST_STYLE + which);
                    d.dismiss();
                }).setNegativeButton("Cancel", null), false);
    }
}
