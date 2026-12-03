package com.onyx.perfmonitor;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.text.TextUtils;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Settings group and transactional per-app editor. Cancel never changes a profile. */
final class OverlayProfilesSettingsBuilder {
    private final MainActivity activity;
    private LinearLayout rows;
    private static final int MUTED = Color.rgb(145, 158, 175);

    OverlayProfilesSettingsBuilder(MainActivity activity) {
        this.activity = activity;
    }

    View build() {
        LinearLayout card = column();
        activity.add(card, activity.text(
                "Customize or automatically hide the floating overlay for individual apps. "
                        + "Requires Root or Shizuku. Other apps use your default settings.",
                12, false, MUTED), 0, 10);
        LinearLayout add = action(R.drawable.ic_profile_add, "Add app");
        add.setOnClickListener(v -> pickApp());
        activity.add(card, add, 0, 10);
        rows = column();
        card.addView(rows);
        refresh();
        return card;
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private GradientDrawable surface(int color, int stroke, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(activity.dp(radius));
        bg.setStroke(activity.dp(1), stroke);
        return bg;
    }

    private int tint(int alpha) {
        int accent = activity.getAppAccentColor();
        return Color.argb(alpha, Color.red(accent), Color.green(accent), Color.blue(accent));
    }

    private Drawable actionBackground(boolean highlighted) {
        int accent = activity.getAppAccentColor();
        return new RippleDrawable(ColorStateList.valueOf(tint(40)),
                surface(highlighted ? tint(20) : Color.rgb(25, 33, 45),
                        highlighted ? accent : Color.rgb(43, 52, 65), 12),
                surface(Color.WHITE, Color.WHITE, 12));
    }

    private LinearLayout action(int iconRes, String label) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER);
        row.setMinimumHeight(activity.dp(44));
        row.setPadding(activity.dp(14), 0, activity.dp(14), 0);
        row.setFocusable(true);
        ImageView icon = new ImageView(activity);
        icon.setImageResource(iconRes);
        row.addView(icon, new LinearLayout.LayoutParams(activity.dp(18), activity.dp(18)));
        TextView text = activity.text(label, 13, true, activity.getAppAccentColor());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginStart(activity.dp(8));
        row.addView(text, lp);
        Runnable refreshAccent = () -> {
            int accent = activity.getAppAccentColor();
            row.setBackground(actionBackground(true));
            icon.setColorFilter(accent);
            text.setTextColor(accent);
        };
        activity.appAccentRefreshers.add(refreshAccent);
        refreshAccent.run();
        return row;
    }

    private Drawable appIcon(String pkg) {
        PackageManager pm = activity.getPackageManager();
        try {
            return pm.getApplicationIcon(pkg);
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            return pm.getDefaultActivityIcon();
        }
    }

    /** App labels and icons are shared by picker, saved rows and editor header. */
    private final class AppRow extends FrameLayout {
        final ImageView icon;
        final TextView title;
        final TextView subtitle;
        final ImageView trailing;
        final LinearLayout labels;

        AppRow(Context context) {
            super(context);
            setMinimumHeight(activity.dp(60));
            setPadding(activity.dp(12), activity.dp(9), activity.dp(12), activity.dp(9));

            icon = new ImageView(context);
            icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(icon, new FrameLayout.LayoutParams(
                    activity.dp(38), activity.dp(38), Gravity.START | Gravity.CENTER_VERTICAL));

            labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            title = activity.text("", 13, true, Color.WHITE);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            subtitle = activity.text("", 11, false, MUTED);
            subtitle.setMaxLines(2);
            subtitle.setEllipsize(TextUtils.TruncateAt.END);
            labels.addView(title);
            labels.addView(subtitle);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.START | Gravity.CENTER_VERTICAL);
            lp.setMarginStart(activity.dp(48)); // icon width + label gap
            lp.setMarginEnd(activity.dp(26));   // chevron width + trailing gap
            addView(labels, lp);

            // Position is relative to the row's end, never to the measured label width.
            trailing = new ImageView(context);
            trailing.setColorFilter(MUTED);
            trailing.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(trailing, new FrameLayout.LayoutParams(
                    activity.dp(18), activity.dp(18), Gravity.END | Gravity.CENTER_VERTICAL));
        }

        @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            // ListView may remeasure adapter rows with AT_MOST after its initial
            // layout. Always occupy the available width, not the text width.
            if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.AT_MOST) {
                widthMeasureSpec = MeasureSpec.makeMeasureSpec(
                        MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY);
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        }

        void bind(String pkg, String name, String detail, int trailingRes) {
            icon.setImageDrawable(appIcon(pkg));
            title.setText(name);
            subtitle.setText(detail);
            trailing.setVisibility(trailingRes == 0 ? GONE : VISIBLE);
            if (trailingRes != 0) trailing.setImageResource(trailingRes);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) labels.getLayoutParams();
            int margin = trailingRes == 0 ? 0 : activity.dp(26);
            if (lp.getMarginEnd() != margin) {
                lp.setMarginEnd(margin);
                labels.setLayoutParams(lp);
            }
        }
    }

    private void showDialog(AlertDialog dialog) {
        new DialogStyleManager(activity).show(dialog, false);
        android.widget.Button positive = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        if (positive != null) {
            positive.setBackground(actionBackground(true));
            positive.setTextColor(activity.getAppAccentColor());
        }
    }

    private void styleSearch(EditText input) {
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(MUTED);
        input.setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10));
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},
                surface(Color.rgb(20, 29, 41), activity.getAppAccentColor(), 10));
        states.addState(new int[]{}, surface(Color.rgb(20, 29, 41),
                Color.rgb(55, 70, 88), 10));
        input.setBackground(states);
    }

    private String appLabel(String pkg) {
        PackageManager pm = activity.getPackageManager();
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) {
            return pkg;
        }
    }

    private void refresh() {
        rows.removeAllViews();
        List<String> packages = OverlayProfileStore.packages(activity);
        if (packages.isEmpty()) {
            activity.add(rows, activity.text("No app profiles yet.", 12, false, MUTED), 0, 0);
            return;
        }
        packages.sort(Comparator.comparing(this::appLabel, String.CASE_INSENSITIVE_ORDER));
        for (String pkg : packages) {
            AppRow row = new AppRow(activity);
            row.setBackground(actionBackground(false));
            boolean hidden = OverlayProfileStore.resolve(activity, pkg).hidden;
            row.bind(pkg, appLabel(pkg), (hidden ? "Hide overlay" : "Custom overlay")
                    + "\n" + pkg, hidden ? R.drawable.ic_profile_hide : R.drawable.ic_profile_edit);
            row.setOnClickListener(v -> edit(pkg));
            row.setFocusable(true);
            activity.add(rows, row, 0, 6);
        }
    }

    private static final class AppEntry {
        final String pkg;
        final String label;
        AppEntry(String pkg, String label) { this.pkg = pkg; this.label = label; }
        @Override public String toString() { return label + "\n" + pkg; }
    }

    private void pickApp() {
        PackageManager pm = activity.getPackageManager();
        Intent launch = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Map<String, AppEntry> unique = new HashMap<>();
        for (ResolveInfo info : pm.queryIntentActivities(launch, 0)) {
            if (info.activityInfo == null) continue;
            String pkg = info.activityInfo.packageName;
            unique.put(pkg, new AppEntry(pkg, info.loadLabel(pm).toString()));
        }
        List<AppEntry> all = new ArrayList<>(unique.values());
        all.sort(Comparator.comparing((AppEntry a) -> a.label, String.CASE_INSENSITIVE_ORDER));
        LinearLayout body = column();
        body.setPadding(activity.dp(16), 0, activity.dp(16), 0);
        EditText search = new EditText(activity);
        search.setSingleLine(true);
        styleSearch(search);
        search.setHint("Search apps or package names");
        activity.add(body, search, 0, 8);
        AlertDialog.Builder picker = activity.darkDialogBuilder();
        ListView list = new ListView(picker.getContext());
        ArrayAdapter<AppEntry> adapter = new ArrayAdapter<AppEntry>(picker.getContext(),
                android.R.layout.simple_list_item_1, new ArrayList<>(all)) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                AppRow row = convertView instanceof AppRow
                        ? (AppRow) convertView : new AppRow(getContext());
                // ListView otherwise defaults to WRAP_CONTENT rows, which can
                // place the chevron immediately after short labels.
                row.setLayoutParams(new android.widget.AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
                AppEntry app = getItem(position);
                if (app != null) {
                    row.bind(app.pkg, app.label, app.pkg, R.drawable.ic_profile_edit);
                }
                return row;
            }
        };
        list.setDivider(surface(Color.rgb(43, 52, 65), Color.rgb(43, 52, 65), 0));
        list.setDividerHeight(activity.dp(1));
        list.setSelector(new RippleDrawable(ColorStateList.valueOf(tint(45)),
                null, surface(Color.WHITE, Color.WHITE, 10)));
        list.setAdapter(adapter);
        body.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, activity.dp(300)));
        AlertDialog dialog = picker.setTitle("Select app")
                .setView(body).setNegativeButton("Cancel", null)
                .setNeutralButton("Enter package", (d, w) -> manualPackage()).create();
        list.setOnItemClickListener((p, v, position, id) -> {
            AppEntry selected = adapter.getItem(position);
            if (selected != null) {
                dialog.dismiss();
                edit(selected.pkg);
            }
        });
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                String q = s.toString().trim().toLowerCase(Locale.ROOT);
                adapter.setNotifyOnChange(false);
                adapter.clear();
                for (AppEntry app : all) {
                    if (app.toString().toLowerCase(Locale.ROOT).contains(q)) adapter.add(app);
                }
                adapter.notifyDataSetChanged();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        showDialog(dialog);
    }

    private void manualPackage() {
        EditText input = new EditText(activity);
        input.setSingleLine(true);
        styleSearch(input);
        input.setHint("com.example.app");
        LinearLayout body = column();
        body.setPadding(activity.dp(16), 0, activity.dp(16), activity.dp(8));
        body.addView(input);
        AlertDialog d = activity.darkDialogBuilder().setTitle("App package name")
                .setView(body).setPositiveButton("Continue", null)
                .setNegativeButton("Cancel", null).create();
        showDialog(d);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String pkg = input.getText().toString().trim();
            if (!OverlayProfileStore.validPackage(pkg)) {
                input.setError("Enter a valid package name");
                return;
            }
            d.dismiss();
            edit(pkg);
        });
    }

    private void edit(String pkg) {
        boolean existing = OverlayProfileStore.prefs(activity).contains(pkg);
        OverlayProfileStore.Config original = OverlayProfileStore.resolve(activity, pkg);
        Map<String, Object> draft = original.copySettings();
        LinearLayout body = column();
        body.setPadding(activity.dp(16), 0, activity.dp(16), activity.dp(12));
        AppRow appHeader = new AppRow(activity);
        appHeader.bind(pkg, appLabel(pkg), pkg, 0);
        appHeader.setBackground(actionBackground(false));
        activity.add(body, appHeader, 0, 12);
        activity.add(body, activity.text("OVERLAY BEHAVIOR", 11, true, MUTED), 0, 6);
        RadioGroup behavior = new RadioGroup(activity);
        behavior.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton show = radio("Show overlay", R.drawable.ic_profile_show);
        RadioButton hide = radio("Hide overlay", R.drawable.ic_profile_hide);
        addChoice(behavior, show, true);
        addChoice(behavior, hide, false);
        behavior.check(original.hidden ? hide.getId() : show.getId());
        activity.add(body, behavior, 0, 12);
        LinearLayout controls = column();
        // Keep interaction controls separate from the legacy metric switches.
        LinearLayout interaction = column();
        activity.add(interaction, activity.text("REMEMBER OVERLAY STATUS & POSITION", 11, true, MUTED), 0, 4);
        CheckBox lock = new CheckBox(activity);
        lock.setText("Locked (touch-through)");
        lock.setTextColor(Color.WHITE);
        lock.setButtonTintList(ColorStateList.valueOf(activity.getAppAccentColor()));
        lock.setChecked(existing && original.getBoolean(OverlayProfileStore.LOCKED, false));
        lock.setOnCheckedChangeListener((v, value) -> draft.put(OverlayProfileStore.LOCKED, value));
        activity.add(interaction, lock, 0, 2);
        activity.add(interaction, activity.text("New profiles start unlocked. ONYX remembers the last lock state and position automatically. Drag to set separate portrait and landscape positions; use the notification to lock or unlock.", 11, false, MUTED), 0, 6);
        TextView resetPosition = activity.text("Reset position", 13, true, activity.getAppAccentColor());
        resetPosition.setPadding(activity.dp(10), activity.dp(10), activity.dp(10), activity.dp(10));
        resetPosition.setBackground(actionBackground(false));
        resetPosition.setOnClickListener(v -> {
            draft.put(OverlayProfileStore.RESET_POSITION, true);
            resetPosition.setText("Position will reset on save");
        });
        activity.add(interaction, resetPosition, 0, 12);
        controls.addView(interaction);
        activity.add(controls, activity.text("OVERLAY METRICS", 11, true, MUTED), 0, 4);
        for (int i = 0; i < OverlayProfileStore.BOOLEAN_KEYS.length; i++) {
            String key = OverlayProfileStore.BOOLEAN_KEYS[i];
            CheckBox box = new CheckBox(activity);
            box.setText(OverlayProfileStore.LABELS[i]);
            box.setTextColor(Color.WHITE);
            box.setButtonTintList(ColorStateList.valueOf(activity.getAppAccentColor()));
            box.setChecked(Boolean.TRUE.equals(draft.get(key)));
            box.setOnCheckedChangeListener((v, value) -> draft.put(key, value));
            activity.add(controls, box, 0, 2);
        }
        LinearLayout legacyOpacity = column();
        LinearLayout legacyColors = column();
        TextView customHint = activity.text("Edit custom layout colors and opacity in Overlay Builder.",
                11, false, MUTED);
        Runnable refreshAppearance = () -> {
            boolean custom = CustomOverlayLayout.isCustom((Integer) draft.get("overlay_style"));
            SettingsContentBuilder.setControlsEnabled(legacyOpacity, !custom);
            SettingsContentBuilder.setControlsEnabled(legacyColors, !custom);
            customHint.setVisibility(custom ? View.VISIBLE : View.GONE);
        };
        new OverlayStylePickerBuilder(activity).build(controls,
                (Integer) draft.get("overlay_style"), value -> {
                    draft.put("overlay_style", value);
                    refreshAppearance.run();
                }, false);
        OverlayFontPicker.add(activity, controls, (String) draft.get(OverlayProfileStore.FONT),
                value -> draft.put(OverlayProfileStore.FONT, value));
        addSlider(legacyOpacity, draft, "overlay_opacity", "Overlay opacity", 0, 100, 1);
        controls.addView(legacyOpacity);
        addSlider(controls, draft, "overlay_scale", "Overlay scale", 70, 130, 5);
        OverlayColorRowBuilder colors = new OverlayColorRowBuilder(activity);
        String[] labels = {"Overlay accent color", "Overlay text color", "Overlay background color"};
        for (int i = 0; i < labels.length; i++) {
            String key = OverlayProfileStore.INT_KEYS[i + 3];
            int def = OverlayProfileStore.INT_DEFAULTS[i + 3];
            String label = labels[i];
            activity.add(legacyColors, activity.text(label, 12, false, Color.WHITE), 0, 4);
            colors.add(legacyColors, def, label, 8, () -> (Integer) draft.get(key),
                    value -> draft.put(key, value), false);
        }
        controls.addView(legacyColors);
        activity.add(controls, customHint, 0, 6);
        refreshAppearance.run();
        body.addView(controls);
        controls.setVisibility(original.hidden ? View.GONE : View.VISIBLE);
        behavior.setOnCheckedChangeListener((g, id) ->
                controls.setVisibility(id == hide.getId() ? View.GONE : View.VISIBLE));
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(body);
        AlertDialog.Builder builder = activity.darkDialogBuilder().setTitle("Overlay profile")
                .setView(scroll)
                .setPositiveButton("Save", (d, w) -> {
                    OverlayProfileStore.save(activity, pkg, behavior.getCheckedRadioButtonId()
                            == hide.getId(), draft);
                    refresh();
                })
                .setNegativeButton("Cancel", null);
        if (existing) builder.setNeutralButton("Use default", (d, w) -> {
            OverlayProfileStore.remove(activity, pkg);
            refresh();
        });
        showDialog(builder.create());
    }

    private void addChoice(RadioGroup group, RadioButton button, boolean first) {
        RadioGroup.LayoutParams lp = new RadioGroup.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (first) lp.setMarginEnd(activity.dp(4));
        else lp.setMarginStart(activity.dp(4));
        group.addView(button, lp);
    }

    private RadioButton radio(String label, int iconRes) {
        RadioButton b = new RadioButton(activity);
        b.setId(View.generateViewId());
        b.setText(label);
        b.setTextSize(12);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(activity.dp(64));
        b.setPadding(activity.dp(6), activity.dp(8), activity.dp(6), activity.dp(8));
        b.setButtonDrawable((Drawable) null);
        int accent = activity.getAppAccentColor();
        int[][] states = {{android.R.attr.state_checked}, {}};
        ColorStateList colors = new ColorStateList(states, new int[]{accent, MUTED});
        b.setTextColor(colors);
        Drawable icon = activity.getDrawable(iconRes);
        if (icon != null) {
            icon = icon.mutate();
            icon.setBounds(0, 0, activity.dp(20), activity.dp(20));
            b.setCompoundDrawables(null, icon, null, null);
            b.setCompoundDrawableTintList(colors);
            b.setCompoundDrawablePadding(activity.dp(4));
        }
        StateListDrawable bg = new StateListDrawable();
        bg.addState(states[0], surface(GlassStyle.mix(Color.rgb(25, 33, 45), accent, 0.14f),
                accent, 12));
        bg.addState(states[1], surface(Color.rgb(25, 33, 45), Color.rgb(55, 70, 88), 12));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(tint(40)),
                bg, surface(Color.WHITE, Color.WHITE, 12)));
        return b;
    }

    private void addSlider(LinearLayout parent, Map<String, Object> draft, String key,
                           String title, int min, int max, int step) {
        int saved = (Integer) draft.get(key);
        TextView label = activity.text(title + ": " + saved + "%", 13, false, Color.WHITE);
        SeekBar slider = new SeekBar(activity);
        slider.setMax((max - min) / step);
        slider.setProgress((saved - min) / step);
        ColorStateList tint = ColorStateList.valueOf(activity.getAppAccentColor());
        slider.setProgressTintList(tint);
        slider.setThumbTintList(tint);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                int value = min + progress * step;
                label.setText(title + ": " + value + "%");
                if (fromUser) draft.put(key, value);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        activity.add(parent, label, 0, 2);
        activity.add(parent, slider, 0, 4);
    }
}
