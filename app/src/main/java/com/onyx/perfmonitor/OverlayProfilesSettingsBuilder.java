package com.onyx.perfmonitor;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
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
        TextView add = action("+  Add app");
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

    private TextView action(String label) {
        TextView v = activity.text(label, 13, true, activity.getAppAccentColor());
        v.setGravity(Gravity.CENTER);
        v.setPadding(activity.dp(12), activity.dp(12), activity.dp(12), activity.dp(12));
        v.setBackground(activity.cardBg(10));
        v.setFocusable(true);
        return v;
    }

    private String appLabel(String pkg) {
        PackageManager pm = activity.getPackageManager();
        try {
            return pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException ignored) {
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
            LinearLayout row = column();
            row.setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10));
            row.setBackground(activity.cardBg(10));
            activity.add(row, activity.text(appLabel(pkg), 13, true, Color.WHITE), 0, 3);
            boolean hidden = OverlayProfileStore.resolve(activity, pkg).hidden;
            activity.add(row, activity.text((hidden ? "Hide overlay" : "Custom overlay")
                    + "  ·  " + pkg, 11, false, MUTED), 0, 0);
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
        search.setTextColor(Color.WHITE);
        search.setHintTextColor(MUTED);
        search.setHint("Search apps or package names");
        body.addView(search);
        AlertDialog.Builder picker = activity.darkDialogBuilder();
        ListView list = new ListView(picker.getContext());
        ArrayAdapter<AppEntry> adapter = new ArrayAdapter<>(picker.getContext(),
                android.R.layout.simple_list_item_1, new ArrayList<>(all));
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
        dialog.show();
    }

    private void manualPackage() {
        EditText input = new EditText(activity);
        input.setSingleLine(true);
        input.setTextColor(Color.WHITE);
        input.setHintTextColor(MUTED);
        input.setHint("com.example.app");
        AlertDialog d = activity.darkDialogBuilder().setTitle("App package name")
                .setView(input).setPositiveButton("Continue", null)
                .setNegativeButton("Cancel", null).create();
        d.show();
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
        activity.add(body, activity.text(pkg, 11, false, MUTED), 0, 8);
        RadioGroup behavior = new RadioGroup(activity);
        behavior.setOrientation(RadioGroup.VERTICAL);
        RadioButton show = radio("Show custom overlay");
        RadioButton hide = radio("Hide overlay");
        behavior.addView(show);
        behavior.addView(hide);
        behavior.check(original.hidden ? hide.getId() : show.getId());
        body.addView(behavior);
        LinearLayout controls = column();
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
        new OverlayStylePickerBuilder(activity).build(controls,
                (Integer) draft.get("overlay_style"), value -> draft.put("overlay_style", value), false);
        addSlider(controls, draft, "overlay_opacity", "Overlay opacity", 0, 100, 1);
        addSlider(controls, draft, "overlay_scale", "Overlay scale", 70, 130, 5);
        OverlayColorRowBuilder colors = new OverlayColorRowBuilder(activity);
        String[] labels = {"Overlay accent color", "Overlay text color", "Overlay background color"};
        for (int i = 0; i < labels.length; i++) {
            String key = OverlayProfileStore.INT_KEYS[i + 3];
            int def = OverlayProfileStore.INT_DEFAULTS[i + 3];
            String label = labels[i];
            activity.add(controls, activity.text(label, 12, false, Color.WHITE), 0, 4);
            colors.add(controls, def, label, 8, () -> (Integer) draft.get(key),
                    value -> draft.put(key, value), false);
        }
        body.addView(controls);
        controls.setVisibility(original.hidden ? View.GONE : View.VISIBLE);
        behavior.setOnCheckedChangeListener((g, id) ->
                controls.setVisibility(id == hide.getId() ? View.GONE : View.VISIBLE));
        ScrollView scroll = new ScrollView(activity);
        scroll.addView(body);
        AlertDialog.Builder builder = activity.darkDialogBuilder().setTitle(appLabel(pkg))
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
        builder.show();
    }

    private RadioButton radio(String label) {
        RadioButton b = new RadioButton(activity);
        b.setId(View.generateViewId());
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setButtonTintList(ColorStateList.valueOf(activity.getAppAccentColor()));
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
