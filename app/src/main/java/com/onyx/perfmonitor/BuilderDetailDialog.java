package com.onyx.perfmonitor;

import android.app.Dialog;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.IntConsumer;

/** Editor-only, categorized choice sheets and readable metric-guide cards. */
final class BuilderDetailDialog {
    private final int SURFACE, CARD, BORDER, MUTED;
    static final class Item {
        final int id, icon, color;
        final String group, filter, title, description, sample;
        final boolean swatch;
        final Typeface sampleTypeface;
        Item(int id, String group, String filter, String title, String description,
             String sample, int icon, int color, boolean swatch) {
            this(id, group, filter, title, description, sample, icon, color, swatch, null);
        }
        Item(int id, String group, String filter, String title, String description,
             String sample, int icon, int color, boolean swatch, Typeface sampleTypeface) {
            this.sampleTypeface = sampleTypeface;
            this.id = id; this.group = group; this.filter = filter; this.title = title;
            this.description = description; this.sample = sample;
            this.icon = icon; this.color = color; this.swatch = swatch;
        }
    }

    private final MainActivity activity;
    private final Dialog dialog;
    private final LinearLayout shell, header, body, footer;
    private final ScrollView scroll;
    private final int accent;
    private final boolean large;
    private String query = "", filter = "All";
    private final List<TextView> chips = new ArrayList<>();

    private BuilderDetailDialog(MainActivity activity, String title, boolean large, boolean guide) {
        this.activity = activity; this.large = large;
        SURFACE = activity.isMinimalUi() ? AppUiStyle.minimalBg(activity) : activity.isMaterialUi() ? AppUiStyle.SURFACE : 0xff19212d;
        CARD = activity.isMinimalUi() ? AppUiStyle.minimalSurfaceColor(activity) : activity.isMaterialUi() ? AppUiStyle.CONTAINER : 0xff202a38;
        BORDER = activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : activity.isMaterialUi() ? AppUiStyle.OUTLINE : 0xff374658;
        MUTED = activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : activity.isMaterialUi() ? AppUiStyle.MUTED : 0xffa6b2c1;
        accent = activity.getAppAccentColor();
        dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        shell = column();
        shell.setFocusableInTouchMode(true);
        shell.setBackground(shape(SURFACE, activity.isMaterialUi() ? 0 : BORDER, activity.isMinimalUi() ? 6 : activity.isMaterialUi() ? 28 : 18));
        shell.setClipToOutline(true);
        header = column();
        header.setPadding(dp(16), dp(12), dp(16), dp(12));
        if (!guide && large) {
            View handle = new View(activity);
            handle.setBackground(shape(activity.isMinimalUi() ? BORDER : activity.isMaterialUi() ? AppUiStyle.OUTLINE : 0xff4b5969, 0, 4));
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(32), dp(4));
            hp.gravity = Gravity.CENTER_HORIZONTAL; hp.bottomMargin = dp(10);
            header.addView(handle, hp);
        }
        LinearLayout titleRow = row();
        if (guide && !activity.isMinimalUi()) {
            TextView info = text("ⓘ", 22, accent, true);
            titleRow.addView(info);
            info.setPadding(0, 0, dp(8), 0);
        }
        titleRow.addView(text(title, 20, Color.WHITE, true), new LinearLayout.LayoutParams(0, -2, 1));
        TextView close = text("×", 25, MUTED, false);
        close.setGravity(Gravity.CENTER);
        close.setContentDescription("Close");
        close.setBackground(activity.isMinimalUi() ? AppUiStyle.minimalAction(activity, accent, false, dp(6), dp(1)) : ripple(activity.isMaterialUi() ? CARD : 0xff283343, 0, 20));
        titleRow.addView(close, new LinearLayout.LayoutParams(dp(36), dp(36)));
        close.setOnClickListener(v -> dialog.dismiss());
        header.addView(titleRow);
        shell.addView(header);
        divider(shell);
        scroll = new ScrollView(activity);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(true);
        body = column();
        body.setPadding(dp(16), dp(12), dp(16), dp(12));
        scroll.addView(body);
        shell.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        divider(shell);
        footer = row();
        footer.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        footer.setPadding(dp(16), dp(10), dp(16), dp(12));
        TextView action = text(guide ? "Close" : "Cancel", 14, Color.WHITE, true);
        action.setGravity(Gravity.CENTER);
        action.setPadding(dp(18), 0, dp(18), 0);
        action.setBackground(activity.isMinimalUi() ? AppUiStyle.minimalAction(activity, accent, false, dp(6), dp(1)) : activity.isMaterialUi() ? ripple(guide ? AppUiStyle.actionColor(accent) : CARD, 0, 24)
                : ripple(guide ? accent : SURFACE, guide ? 0 : BORDER, 10));
        footer.addView(action, new LinearLayout.LayoutParams(-2, dp(40)));
        action.setOnClickListener(v -> dialog.dismiss());
        shell.addView(footer);
        dialog.setContentView(shell);
    }

    static void choose(MainActivity activity, String title, List<Item> items, boolean searchable,
                       IntConsumer onChoose) {
        BuilderDetailDialog ui = new BuilderDetailDialog(activity, title, searchable, false);
        if (searchable) ui.addSearch(items, onChoose);
        ui.renderChoices(items, onChoose);
        ui.show(searchable ? 0 : Math.min(440, 145 + items.size() * 76));
    }

    /** Reuse the same dialog chrome, scrolling and fixed footer for multi-select controls. */
    static Runnable selection(MainActivity activity, String title, View content, View apply, int heightDp) {
        BuilderDetailDialog ui = new BuilderDetailDialog(activity, title, false, false);
        ui.body.addView(content, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, ui.dp(40));
        p.setMarginStart(ui.dp(8));
        ui.footer.addView(apply, p);
        ui.show(heightDp);
        return ui.dialog::dismiss;
    }

    static void guide(MainActivity activity, List<Item> items) {
        guide(activity, "Metric Calculation Guide", items);
    }

    static void guide(MainActivity activity, String title, List<Item> items) {
        BuilderDetailDialog ui = new BuilderDetailDialog(activity, title, true, true);
        for (Item item : items) ui.addGuideCard(item);
        ui.show(0);
    }

    private void show(int compactHeightDp) {
        dialog.show();
        Window window = dialog.getWindow();
        if (window == null) return;
        window.setBackgroundDrawableResource(android.R.color.transparent);
        android.graphics.Rect available = new android.graphics.Rect();
        activity.getWindow().getDecorView().getWindowVisibleDisplayFrame(available);
        int screenW = activity.getResources().getDisplayMetrics().widthPixels;
        int screenH = available.height() > 0 ? available.height()
                : activity.getResources().getDisplayMetrics().heightPixels;
        int height = Math.max(dp(120), screenH - dp(24));
        if (!large && compactHeightDp > 0) height = Math.min(height, dp(compactHeightDp));
        window.setLayout(Math.max(dp(120), screenW - dp(20)), height);
        window.setGravity(Gravity.CENTER);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        shell.requestFocus();
    }

    private void addSearch(List<Item> items, IntConsumer callback) {
        EditText search = new EditText(activity);
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setHint("Search elements…");
        search.setContentDescription("Search choices");
        search.setHintTextColor(MUTED); search.setTextColor(AppUiStyle.foreground(activity));
        search.setPadding(dp(12), 0, dp(12), 0);
        search.setBackground(shape(CARD, BORDER, activity.isMinimalUi() ? 6 : activity.isMaterialUi() ? 22 : 10));
        android.graphics.drawable.Drawable icon = activity.getDrawable(R.drawable.ic_builder_search);
        if (icon != null) {
            icon = icon.mutate(); icon.setTint(MUTED); icon.setBounds(0, 0, dp(18), dp(18));
            search.setCompoundDrawablesRelative(icon, null, null, null);
            search.setCompoundDrawablePadding(dp(8));
        }
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, dp(44));
        sp.topMargin = dp(12); header.addView(search, sp);
        HorizontalScrollView filters = new HorizontalScrollView(activity);
        filters.setHorizontalScrollBarEnabled(false);
        LinearLayout options = row();
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        names.add("All"); for (Item item : items) names.add(item.filter);
        for (String name : names) {
            TextView chip = text(name, 12, MUTED, false);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(13), 0, dp(13), 0);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, dp(34));
            cp.setMarginEnd(dp(7));
            options.addView(chip, cp); chips.add(chip);
            chip.setOnClickListener(v -> {
                filter = name; refreshChips(); renderChoices(items, callback);
            });
        }
        filters.addView(options);
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(-1, -2);
        fp.topMargin = dp(12); header.addView(filters, fp);
        refreshChips();
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int before, int count) {
                query = s.toString().trim().toLowerCase(Locale.ROOT);
                renderChoices(items, callback);
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
    }

    private void refreshChips() {
        for (TextView chip : chips) {
            boolean active = filter.contentEquals(chip.getText());
            chip.setTextColor(active ? AppUiStyle.foreground(activity) : MUTED);
            chip.setBackground(activity.isMinimalUi() ? AppUiStyle.minimalAction(activity, accent, active, dp(6), dp(1)) : activity.isMaterialUi() ? ripple(active ? AppUiStyle.accentContainer(accent) : CARD, 0, 18)
                    : ripple(active ? blend(accent, SURFACE, .25f) : SURFACE,
                    active ? accent : BORDER, 18));
            chip.setSelected(active);
        }
    }

    private void renderChoices(List<Item> items, IntConsumer callback) {
        body.removeAllViews();
        Map<String, List<Item>> groups = new LinkedHashMap<>();
        for (Item item : items) {
            if (!"All".equals(filter) && !item.filter.equals(filter)) continue;
            if (!(item.title + " " + item.description + " " + item.group + " " + item.sample)
                    .toLowerCase(Locale.ROOT).contains(query)) continue;
            groups.computeIfAbsent(item.group, k -> new ArrayList<>()).add(item);
        }
        for (Map.Entry<String, List<Item>> group : groups.entrySet()) {
            if (!group.getKey().isEmpty()) {
                TextView heading = text(group.getKey().toUpperCase(Locale.ROOT), 12, MUTED, true);
                heading.setPadding(0, dp(4), 0, dp(8)); body.addView(heading);
            }
            LinearLayout card = column();
            card.setBackground(shape(CARD, 0, activity.isMinimalUi() ? 6 : activity.isMaterialUi() ? 20 : 12));
            card.setClipToOutline(true);
            for (Item item : group.getValue()) {
                if (card.getChildCount() > 0) divider(card);
                LinearLayout line = row();
                line.setMinimumHeight(dp(50));
                line.setPadding(dp(12), dp(9), dp(12), dp(9));
                line.setBackground(ripple(Color.TRANSPARENT, 0, 0));
                if (!activity.isMinimalUi() || item.swatch || item.icon != 0) line.addView(badge(item), new LinearLayout.LayoutParams(dp(30), dp(30)));
                LinearLayout copy = column();
                copy.setPadding(dp(11), 0, dp(6), 0);
                copy.addView(text(item.title, 14, Color.WHITE, true));
                if (!item.description.isEmpty()) copy.addView(text(item.description, 11, MUTED, false));
                line.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
                if (item.id == CustomOverlayLayout.GRAPH && item.icon == R.drawable.ic_compare_charts
                        && "Graphics & system".equals(item.group)) {
                    ImageView sample = new ImageView(activity);
                    sample.setImageResource(R.drawable.ic_builder_frametime_sample);
                    sample.setColorFilter(MUTED);
                    sample.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    line.addView(sample, new LinearLayout.LayoutParams(dp(44), dp(20)));
                } else if (!item.sample.isEmpty()) {
                    TextView sample = text(item.sample, 11, MUTED, false);
                    if (item.sampleTypeface != null) {
                        sample.setTypeface(item.sampleTypeface);
                        sample.setTextSize(14);
                    }
                    sample.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
                    sample.setMaxWidth(dp(82));
                    line.addView(sample, new LinearLayout.LayoutParams(-2, -2));
                }
                TextView arrow = text("›", 23, MUTED, false);
                arrow.setPadding(dp(8), 0, 0, 0); line.addView(arrow);
                line.setFocusable(true);
                line.setOnClickListener(v -> {
                    dialog.dismiss(); callback.accept(item.id);
                });
                card.addView(line, new LinearLayout.LayoutParams(-1, -2));
            }
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
            cp.bottomMargin = dp(12); body.addView(card, cp);
        }
        if (groups.isEmpty()) {
            TextView empty = text("No matching choices", 14, MUTED, false);
            empty.setGravity(Gravity.CENTER); empty.setPadding(0, dp(24), 0, dp(24)); body.addView(empty);
        }
        scroll.scrollTo(0, 0);
    }

    private void addGuideCard(Item item) {
        LinearLayout card = row();
        int fill = !activity.isMinimalUi() && item.swatch ? blend(item.color, CARD, .12f) : CARD;
        card.setBackground(shape(fill, !activity.isMinimalUi() && item.swatch ? blend(item.color, BORDER, .4f) : BORDER,
                activity.isMinimalUi() ? 6 : activity.isMaterialUi() ? 20 : 10));
        card.setClipToOutline(true);
        View stripe = new View(activity);
        stripe.setBackgroundColor(item.color);
        if (!activity.isMinimalUi()) card.addView(stripe, new LinearLayout.LayoutParams(dp(4), -1));
        LinearLayout content = row();
        content.setPadding(dp(12), dp(12), dp(12), dp(12));
        if (!activity.isMinimalUi()) content.addView(badge(new Item(item.id, "", "", item.title, "", "",
                item.icon, item.color, false)), new LinearLayout.LayoutParams(dp(30), dp(30)));
        LinearLayout copy = column();
        copy.setPadding(dp(activity.isMinimalUi() ? 0 : 10), 0, 0, 0);
        copy.addView(text(item.title, 14, Color.WHITE, true));
        TextView desc = text(item.description, 12, 0xffc9d3df, false);
        desc.setPadding(0, dp(4), 0, 0); copy.addView(desc);
        content.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(content, new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-1, -2);
        cp.bottomMargin = dp(8); body.addView(card, cp);
    }

    private View badge(Item item) {
        FrameLayout box = new FrameLayout(activity);
        box.setBackground(shape(item.swatch ? item.color : activity.isMinimalUi() ? CARD : blend(item.color, CARD, .20f),
                item.swatch || activity.isMinimalUi() ? BORDER : 0, activity.isMinimalUi() ? 6 : 18));
        if (item.icon != 0) {
            ImageView icon = new ImageView(activity);
            icon.setImageResource(item.icon);
            icon.setColorFilter(activity.isMinimalUi() && !item.swatch ? AppUiStyle.foreground(activity) : item.color);
            box.addView(icon, new FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER));
        }
        return box;
    }

    private int dp(int n) { return activity.dp(n); }
    private LinearLayout column() {
        LinearLayout l = new LinearLayout(activity); l.setOrientation(LinearLayout.VERTICAL); return l;
    }
    private LinearLayout row() {
        LinearLayout l = new LinearLayout(activity); l.setGravity(Gravity.CENTER_VERTICAL); return l;
    }
    private TextView text(String s, int sp, int color, boolean bold) {
        TextView v = new TextView(activity); v.setText(s); v.setTextSize(sp); v.setTextColor(AppUiStyle.textColor(activity, color));
        if (bold) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return v;
    }
    private void divider(LinearLayout parent) {
        View line = new View(activity); line.setBackgroundColor(BORDER);
        parent.addView(line, new LinearLayout.LayoutParams(-1, dp(1)));
    }
    private GradientDrawable shape(int color, int stroke, int radius) {
        GradientDrawable d = new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(radius));
        if (stroke != 0) d.setStroke(dp(1), stroke); return d;
    }
    private RippleDrawable ripple(int color, int stroke, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(activity.isMinimalLightUi() ? 0x18000000 : 0x22ffffff), shape(color, stroke, radius),
                shape(Color.WHITE, 0, radius));
    }
    private static int blend(int foreground, int background, float fraction) {
        return androidx.core.graphics.ColorUtils.blendARGB(background, foreground, fraction);
    }
}
