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
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.RadioGroup;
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
    private final int MUTED;

    OverlayProfilesSettingsBuilder(MainActivity activity) {
        this.activity = activity;
        MUTED = activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : activity.isMaterialUi() ? AppUiStyle.MUTED : Color.rgb(145, 158, 175);
    }

    View build() {
        LinearLayout card = column();
        AppAppearanceSettingsBuilder appearance = new AppAppearanceSettingsBuilder(activity);
        LinearLayout intro = appearance.panel();
        activity.add(intro, appearance.sectionHeading("App-specific overlays", R.drawable.ic_profile_classic), 0, 6);
        activity.add(intro, activity.text(
                "Start, customize or hide the overlay for individual apps. "
                        + "Requires Root, Shizuku, or WADB. Other apps use your default settings.",
                12, false, MUTED), 0, 10);
        LinearLayout add = action(R.drawable.ic_profile_add, "Add app");
        add.setOnClickListener(v -> pickApp());
        activity.add(intro, add, 0, 0);
        activity.add(card, intro, 0, 10);
        LinearLayout profilesPanel = appearance.panel();
        activity.add(profilesPanel, appearance.sectionHeading("Configured apps", R.drawable.ic_profile_edit), 0, 8);
        rows = column();
        profilesPanel.addView(rows);
        card.addView(profilesPanel);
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
        if (stroke != 0) bg.setStroke(activity.dp(1), stroke);
        return bg;
    }

    private int tint(int alpha) {
        int accent = activity.getAppAccentColor();
        return Color.argb(alpha, Color.red(accent), Color.green(accent), Color.blue(accent));
    }

    private Drawable actionBackground(boolean highlighted) {
        int accent = activity.getAppAccentColor();
        if (activity.isMinimalUi()) return AppUiStyle.minimalAction(activity, accent, highlighted, activity.dp(6), activity.dp(1));
        if (activity.isMaterialUi()) {
            int radius = highlighted ? 24 : 18;
            return new RippleDrawable(ColorStateList.valueOf(tint(40)),
                    surface(highlighted ? AppUiStyle.accentContainer(accent) : AppUiStyle.SURFACE, 0, radius),
                    surface(Color.WHITE, 0, radius));
        }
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
        if (positive != null && !activity.isMaterialUi()) {
            positive.setBackground(actionBackground(true));
            positive.setTextColor(activity.getAppAccentColor());
        }
    }

    private void styleSearch(EditText input) {
        input.setTextColor(AppUiStyle.foreground(activity));
        input.setHintTextColor(MUTED);
        input.setPadding(activity.dp(12), activity.dp(10), activity.dp(12), activity.dp(10));
        StateListDrawable states = new StateListDrawable();
        boolean material = activity.isMaterialUi();
        boolean minimal = activity.isMinimalUi();
        int fill = minimal ? AppUiStyle.minimalSurfaceColor(activity) : material ? AppUiStyle.SURFACE : Color.rgb(20, 29, 41);
        int radius = minimal ? 6 : material ? 22 : 10;
        states.addState(new int[]{android.R.attr.state_focused},
                surface(fill, activity.getAppAccentColor(), radius));
        states.addState(new int[]{}, surface(fill,
                minimal ? AppUiStyle.minimalLine(activity) : material ? AppUiStyle.OUTLINE : Color.rgb(55, 70, 88), radius));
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
            OverlayProfileStore.Config profile = OverlayProfileStore.resolve(activity, pkg);
            boolean hidden = profile.hidden;
            String description = hidden ? "Hide overlay" : !profile.getBoolean(OverlayProfileStore.AUTO, false)
                    ? "Custom overlay" : profile.getBoolean(OverlayProfileStore.KEEP, false)
                    ? "Auto-start · Keep running" : "Auto-start";
            row.bind(pkg, appLabel(pkg), description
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
        int dividerColor = activity.isMaterialUi() ? AppUiStyle.OUTLINE : Color.rgb(43, 52, 65);
        list.setDivider(surface(dividerColor, dividerColor, 0));
        list.setDividerHeight(activity.dp(1));
        list.setSelector(new RippleDrawable(ColorStateList.valueOf(tint(45)),
                null, surface(Color.WHITE, Color.WHITE, 10)));
        list.setAdapter(adapter);
        body.addView(list, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, activity.dp(300), 1f));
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
        int accent = activity.getAppAccentColor();
        LinearLayout shell = column();
        shell.setPadding(activity.dp(14), activity.dp(14), activity.dp(14), activity.dp(10));
        activity.add(shell, activity.text("Overlay profile", activity.isMaterialUi() ? 22 : 20,
                activity.isMaterialUi(), Color.WHITE), 0, 8);

        LinearLayout body = column();
        AppRow appHeader = new AppRow(activity);
        appHeader.bind(pkg, appLabel(pkg), pkg, 0);
        appHeader.setBackground(actionBackground(false));
        activity.add(body, appHeader, 0, 10);
        LinearLayout behaviorPanel = profilePanel(body, "Overlay behavior", R.drawable.ic_profile_show);
        RadioGroup behavior = new RadioGroup(activity);
        behavior.setOrientation(RadioGroup.HORIZONTAL);
        RadioButton show = radio("Show overlay", R.drawable.ic_profile_show);
        RadioButton hide = radio("Hide overlay", R.drawable.ic_profile_hide);
        addChoice(behavior, show, true);
        addChoice(behavior, hide, false);
        behavior.check(original.hidden ? hide.getId() : show.getId());
        activity.add(behaviorPanel, behavior, 0, 0);
        SettingsToggle auto = profileCheck("Auto-start overlay");
        SettingsToggle keep = profileCheck("Keep running");
        auto.setChecked(Boolean.TRUE.equals(draft.get(OverlayProfileStore.AUTO)));
        keep.setChecked(Boolean.TRUE.equals(draft.get(OverlayProfileStore.KEEP)));
        activity.add(behaviorPanel, auto, 0, 0);
        activity.add(behaviorPanel, keep, 0, 0);
        TextView autoHint = activity.text("", 11, false, MUTED);
        activity.add(behaviorPanel, autoHint, 0, 4);
        Runnable refreshAuto = () -> {
            boolean supported = android.os.Build.VERSION.SDK_INT >= 31;
            android.content.SharedPreferences settings = activity.getSharedPreferences("app_settings", 0);
            boolean tasks = settings.getBoolean(StructuredForegroundQuery.PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED)
                    && settings.getBoolean(StructuredForegroundQuery.EVENT_PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED)
                    && settings.getBoolean(StructuredForegroundQuery.EAGER_PREF, ExperimentalLatencyTransport.DEFAULT_ENABLED);
            boolean allowed = supported && behavior.getCheckedRadioButtonId() == show.getId();
            auto.setEnabled(allowed);
            auto.setAlpha(allowed ? 1f : .45f);
            keep.setEnabled(allowed && auto.isChecked());
            keep.setAlpha(keep.isEnabled() ? 1f : .45f);
            autoHint.setText(!supported ? "Auto-start requires Android 12 or newer."
                    : !tasks ? "Enable structured foreground lookup, task change listener and eager foreground refresh in Advanced."
                    : auto.isChecked() && allowed
                    ? "Watches app switches using Root, Shizuku or Wireless ADB. Keep running leaves the overlay on after you switch apps."
                    : "Requires a connected task listener and overlay permission.");
        };
        auto.setOnCheckedChangeListener((v, checked) -> refreshAuto.run());
        refreshAuto.run();

        LinearLayout controls = column();
        LinearLayout positionPanel = profilePanel(controls, "Status & position", R.drawable.ic_profile_edit);
        final String opacityKey = OverlayInteractionPolicy.FULL_OPACITY;
        activity.add(positionPanel, activity.text("Interaction mode", 13, true, Color.WHITE), 0, 4);
        RadioGroup interaction = new RadioGroup(activity);
        interaction.setOrientation(RadioGroup.VERTICAL);
        String[] modeLabels = {"Full opacity", "Custom interaction area"};
        int[] modeIds = new int[2];
        for (int i = 0; i < modeLabels.length; i++) {
            RadioButton choice = new RadioButton(activity);
            choice.setId(View.generateViewId());
            modeIds[i] = choice.getId();
            choice.setText(modeLabels[i]);
            choice.setTextColor(AppUiStyle.foreground(activity));
            choice.setTextSize(12);
            choice.setButtonTintList(ColorStateList.valueOf(accent));
            choice.setMinHeight(activity.dp(36));
            interaction.addView(choice, new RadioGroup.LayoutParams(-1, -2));
        }
        boolean savedMode = original.getBoolean(opacityKey, false);
        draft.put(opacityKey, savedMode);
        interaction.check(modeIds[savedMode ? 0 : 1]);
        activity.add(positionPanel, interaction, 0, 4);
        SettingsToggle lock = profileCheck("Locked (touch-through)");
        final boolean originalLock = existing && original.getBoolean(OverlayProfileStore.LOCKED, false);
        activity.add(positionPanel, lock, 0, 0);
        TextView lockHint = activity.text("", 11, false, MUTED);
        activity.add(positionPanel, lockHint, 0, 6);
        boolean[] updatingLock = {false};
        Runnable refreshLock = () -> {
            int mode = interaction.getCheckedRadioButtonId();
            boolean full = mode == modeIds[0];
            boolean enabled = behavior.getCheckedRadioButtonId() != hide.getId() && !full;
            updatingLock[0] = true;
            boolean savedLock = draft.containsKey(OverlayProfileStore.LOCKED)
                    ? Boolean.TRUE.equals(draft.get(OverlayProfileStore.LOCKED)) : originalLock;
            lock.setChecked(!full && savedLock);
            lock.setEnabled(enabled);
            lock.setAlpha(enabled ? 1f : .45f);
            updatingLock[0] = false;
            lockHint.setText(full ? "Full opacity uses the entire overlay as its touch area. Saved lock state is retained."
                    : "Supports custom touch areas and locking. Position and lock state are remembered per app.");
        };
        lock.setOnCheckedChangeListener((v, value) -> {
            if (!updatingLock[0]) draft.put(OverlayProfileStore.LOCKED, value);
        });
        interaction.setOnCheckedChangeListener((group, id) -> {
            draft.put(opacityKey, id == modeIds[0]);
            refreshLock.run();
        });
        refreshLock.run();
        TextView resetPosition = activity.text("Reset position", 13, true, accent);
        resetPosition.setGravity(Gravity.CENTER);
        resetPosition.setMinHeight(activity.dp(40));
        resetPosition.setBackground(actionBackground(true));
        resetPosition.setFocusable(true);
        resetPosition.setOnClickListener(v -> {
            draft.put(OverlayProfileStore.RESET_POSITION, true);
            resetPosition.setText("Position will reset on save");
        });
        activity.add(positionPanel, resetPosition, 0, 0);

        LinearLayout metricsPanel = profilePanel(controls, "Overlay metrics", R.drawable.ic_metric_fps);
        LinearLayout metrics = column();
        // The stored key order is preserved; only the visual ordering changes.
        int[][] order = {{0, 1}, {3, 4}, {5, 6}, {7, 2}};
        for (int[] pair : order) {
            for (int index : pair) {
                String key = OverlayProfileStore.BOOLEAN_KEYS[index];
                if ("show_frame_time_graph".equals(key)) {
                    metrics.addView(new RamFormatRow(activity, 12,
                            Boolean.TRUE.equals(draft.get(key)),
                            Boolean.TRUE.equals(draft.get(OverlayProfileStore.SHARP)),
                            value -> draft.put(key, value),
                            value -> draft.put(OverlayProfileStore.SHARP, value), true),
                            new LinearLayout.LayoutParams(-1, -2));
                    continue;
                }
                if ("show_ram".equals(key)) {
                    metrics.addView(new RamFormatRow(activity, 12,
                            Boolean.TRUE.equals(draft.get(key)),
                            Boolean.TRUE.equals(draft.get(OverlayProfileStore.RAM_GB)),
                            value -> draft.put(key, value),
                            value -> draft.put(OverlayProfileStore.RAM_GB, value)),
                            new LinearLayout.LayoutParams(-1, -2));
                    continue;
                }
                SettingsToggle box = profileCheck(OverlayProfileStore.LABELS[index]);
                box.setChecked(Boolean.TRUE.equals(draft.get(key)));
                box.setOnCheckedChangeListener((v, value) -> draft.put(key, value));
                metrics.addView(box, new LinearLayout.LayoutParams(-1, -2));
            }
        }
        activity.add(metricsPanel, metrics, 0, 0);
        TextView metricHint = activity.text("Custom layouts manage visible metrics in Overlay Builder.",
                11, false, MUTED);
        addProfileHint(metricsPanel, metricHint);

        LinearLayout legacyOpacity = column();
        LinearLayout legacyColors = column();
        TextView customHint = activity.text("Colors are managed in Overlay Builder for custom layouts.",
                11, false, MUTED);
        SettingsToggle useLayoutOpacity = profileCheck("Use layout opacity");
        useLayoutOpacity.setChecked(!Boolean.TRUE.equals(draft.get(OverlayProfileStore.CUSTOM_OPACITY_OVERRIDE)));
        Runnable refreshAppearance = () -> {
            boolean enabled = behavior.getCheckedRadioButtonId() != hide.getId();
            boolean custom = CustomOverlayLayout.isCustom((Integer) draft.get("overlay_style"));
            SettingsContentBuilder.setControlsEnabled(controls, enabled);
            refreshLock.run();
            // Custom layouts own metric visibility, but still use the format preference.
            for (int i = 0; i < metrics.getChildCount(); i++) {
                View child = metrics.getChildAt(i);
                if (child instanceof RamFormatRow)
                    ((RamFormatRow) child).setAvailability(enabled && !custom, enabled);
                else SettingsContentBuilder.setControlsEnabled(child, enabled && !custom);
            }
            useLayoutOpacity.setVisibility(custom ? View.VISIBLE : View.GONE);
            SettingsContentBuilder.setControlsEnabled(legacyOpacity, enabled && (!custom || !useLayoutOpacity.isChecked()));
            SettingsContentBuilder.setControlsEnabled(legacyColors, enabled && !custom);
            metricHint.setVisibility(custom ? View.VISIBLE : View.GONE);
            customHint.setVisibility(custom ? View.VISIBLE : View.GONE);
        };

        useLayoutOpacity.setOnCheckedChangeListener((button, checked) -> {
            draft.put(OverlayProfileStore.CUSTOM_OPACITY_OVERRIDE, !checked);
            refreshAppearance.run();
        });
        LinearLayout layoutPanel = profilePanel(controls, "Layout & size", R.drawable.ic_profile_classic);
        LinearLayout pickers = new LinearLayout(activity);
        pickers.setBaselineAligned(false);
        pickers.setGravity(Gravity.TOP);
        LinearLayout styleColumn = column(), fontColumn = column();
        LinearLayout.LayoutParams styleLp = new LinearLayout.LayoutParams(0, -2, 1f);
        styleLp.setMarginEnd(activity.dp(4));
        pickers.addView(styleColumn, styleLp);
        LinearLayout.LayoutParams fontLp = new LinearLayout.LayoutParams(0, -2, 1f);
        fontLp.setMarginStart(activity.dp(4));
        pickers.addView(fontColumn, fontLp);
        new OverlayStylePickerBuilder(activity).build(styleColumn,
                (Integer) draft.get("overlay_style"), value -> {
                    draft.put("overlay_style", value);
                    refreshAppearance.run();
                }, false, true);
        OverlayFontPicker.add(activity, fontColumn, (String) draft.get(OverlayProfileStore.FONT),
                value -> draft.put(OverlayProfileStore.FONT, value), true);
        activity.add(layoutPanel, pickers, 0, 8);
        addSlider(legacyOpacity, draft, "overlay_opacity", "Overlay opacity", 0, 100, 1);
        divider(layoutPanel);
        activity.add(layoutPanel, useLayoutOpacity, 0, 0);
        layoutPanel.addView(legacyOpacity);
        addSlider(layoutPanel, draft, "overlay_scale", "Overlay scale", 50, 150, 5);

        LinearLayout colorPanel = profilePanel(controls, "Color presets", R.drawable.ic_builder_palette);
        OverlayColorRowBuilder colors = new OverlayColorRowBuilder(activity);
        String[] labels = {"Accent", "Text", "Background"};
        for (int i = 0; i < labels.length; i++) {
            String key = OverlayProfileStore.INT_KEYS[i + 3];
            int def = OverlayProfileStore.INT_DEFAULTS[i + 3];
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(activity.text(labels[i], 12, false, Color.WHITE),
                    new LinearLayout.LayoutParams(0, -2, 0.8f));
            LinearLayout choices = column();
            colors.add(choices, def, "Overlay " + labels[i].toLowerCase(Locale.ROOT) + " color", 0,
                    () -> (Integer) draft.get(key), value -> draft.put(key, value), false, true);
            row.addView(choices, new LinearLayout.LayoutParams(0, -2, 2f));
            legacyColors.addView(row, new LinearLayout.LayoutParams(-1, -2));
            if (i + 1 < labels.length) divider(legacyColors);
        }
        colorPanel.addView(legacyColors);
        addProfileHint(colorPanel, customHint);
        body.addView(controls);
        behavior.setOnCheckedChangeListener((g, id) -> { refreshAppearance.run(); refreshAuto.run(); });
        refreshAppearance.run();

        // Measure the real heading and actions first. Only the scrolling body
        // gives up height when the window shrinks or the keyboard opens.
        LinearLayout.LayoutParams viewport = new LinearLayout.LayoutParams(-1, -2, 1f);
        viewport.bottomMargin = activity.dp(8);
        shell.addView(WindowLayout.scroll(body), viewport);
        divider(shell);
        LinearLayout footer = new LinearLayout(activity);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(0, activity.dp(8), 0, 0);
        TextView useDefault = footerAction("Use default", accent, false);
        useDefault.setEnabled(existing);
        useDefault.setAlpha(existing ? 1f : .4f);
        footer.addView(useDefault, new LinearLayout.LayoutParams(-2, activity.dp(40)));
        footer.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1f));
        TextView cancel = footerAction("Cancel", MUTED, false);
        footer.addView(cancel, new LinearLayout.LayoutParams(-2, activity.dp(40)));
        int saveText = activity.isMinimalUi() ? activity.getAppAccentColor() : activity.isMaterialUi() ? Color.WHITE : androidx.core.graphics.ColorUtils.calculateLuminance(accent) > .45
                ? 0xff10151e : Color.WHITE;
        TextView save = footerAction("Save", saveText, true);
        LinearLayout.LayoutParams saveLp = new LinearLayout.LayoutParams(-2, activity.dp(40));
        saveLp.setMarginStart(activity.dp(5));
        footer.addView(save, saveLp);
        shell.addView(footer, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog dialog = activity.darkDialogBuilder().setView(shell).create();
        cancel.setOnClickListener(v -> dialog.dismiss());
        useDefault.setOnClickListener(v -> {
            if (!existing) return;
            OverlayProfileStore.remove(activity, pkg);
            OverlayProfileStore.syncAutomation(activity);
            refresh();
            dialog.dismiss();
        });
        save.setOnClickListener(v -> {
            draft.put(OverlayProfileStore.AUTO, auto.isEnabled() && auto.isChecked());
            draft.put(OverlayProfileStore.KEEP, keep.isEnabled() && keep.isChecked());
            OverlayProfileStore.save(activity, pkg, behavior.getCheckedRadioButtonId() == hide.getId(), draft);
            OverlayProfileStore.syncAutomation(activity);
            refresh();
            dialog.dismiss();
        });
        new DialogStyleManager(activity).show(dialog, false);
    }

    private void addProfileHint(LinearLayout parent, TextView hint) {
        // The third argument of MainActivity.add is a width in pixels, not
        // a top margin. Explicit full-width layout avoids vertical text wrapping.
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = activity.dp(6);
        parent.addView(hint, lp);
    }

    /** Match the grouped settings surfaces without retaining dialog views in global accent listeners. */
    private LinearLayout profilePanel(LinearLayout parent, String title, int iconRes) {
        boolean material = activity.isMaterialUi();
        int accent = activity.getAppAccentColor();
        LinearLayout panel = column();
        panel.setBackground(activity.isMinimalUi() ? AppUiStyle.minimalSurface(activity, activity.dp(6), activity.dp(1)) : surface(material ? GlassStyle.mix(AppUiStyle.CONTAINER, accent, .035f)
                        : 0xff141c26,
                material ? AppUiStyle.OUTLINE : 0xff374658, material ? 18 : 12));
        panel.setPadding(activity.dp(10), activity.dp(10), activity.dp(10), activity.dp(8));

        LinearLayout heading = new LinearLayout(activity);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        ImageView icon = new ImageView(activity);
        icon.setImageResource(iconRes);
        icon.setColorFilter(accent);
        LinearLayout.LayoutParams iconLp = new LinearLayout.LayoutParams(activity.dp(18), activity.dp(18));
        iconLp.setMarginEnd(activity.dp(8));
        if (!activity.isMinimalUi()) heading.addView(icon, iconLp);
        heading.addView(activity.text(title, 13, true, accent),
                new LinearLayout.LayoutParams(0, -2, 1f));
        activity.add(panel, heading, 0, 6);
        activity.add(parent, panel, 0, 10);
        return panel;
    }

    private SettingsToggle profileCheck(String label) {
        SettingsToggle box = new SettingsToggle(activity);
        box.setText(label);
        box.setTextSize(12);
        box.setTextColor(AppUiStyle.foreground(activity));
        box.setGravity(Gravity.CENTER_VERTICAL);
        return box;
    }

    private void divider(LinearLayout parent) {
        View line = new View(activity);
        line.setBackgroundColor(activity.isMinimalUi() ? AppUiStyle.minimalLine(activity) : activity.isMaterialUi() ? AppUiStyle.OUTLINE : 0xff2b3441);
        parent.addView(line, new LinearLayout.LayoutParams(-1, Math.max(1, activity.dp(1))));
    }

    private TextView footerAction(String label, int color, boolean filled) {
        TextView view = activity.text(label, 13, true, color);
        view.setGravity(Gravity.CENTER);
        view.setPadding(activity.dp(12), 0, activity.dp(12), 0);
        view.setFocusable(true);
        int accent = activity.getAppAccentColor();
        view.setBackground(activity.isMinimalUi() ? AppUiStyle.minimalAction(activity, accent, filled, activity.dp(6), activity.dp(1)) : new RippleDrawable(ColorStateList.valueOf(tint(40)),
                filled ? (activity.isMaterialUi() ? surface(AppUiStyle.actionColor(accent), 0, 24)
                        : surface(accent, accent, 24)) : null, surface(Color.WHITE, Color.WHITE, 24)));
        return view;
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
        b.setMinHeight(activity.dp(68));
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
        boolean material = activity.isMaterialUi();
        boolean minimal = activity.isMinimalUi();
        int radius = minimal ? 6 : material ? 20 : 12;
        bg.addState(states[0], surface(minimal ? GlassStyle.mix(AppUiStyle.minimalBg(activity), accent, .16f) : material ? AppUiStyle.accentContainer(accent)
                : GlassStyle.mix(Color.rgb(25, 33, 45), accent, 0.25f), material ? 0 : accent, radius));
        bg.addState(states[1], surface(minimal ? AppUiStyle.minimalSurfaceColor(activity) : material ? AppUiStyle.SURFACE : Color.rgb(25, 33, 45),
                minimal ? AppUiStyle.minimalLine(activity) : material ? 0 : Color.rgb(55, 70, 88), radius));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(tint(40)),
                bg, surface(Color.WHITE, Color.WHITE, radius)));
        return b;
    }

    private void addSlider(LinearLayout parent, Map<String, Object> draft, String key,
                           String title, int min, int max, int step) {
        int saved = Math.max(min, Math.min(max, (Integer) draft.get(key)));
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = activity.text(title + "   " + saved + "%", 12, false, Color.WHITE);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1.15f));
        SeekBar slider = new SeekBar(activity);
        slider.setMax((max - min) / step);
        slider.setProgress((saved - min) / step);
        ColorStateList tint = ColorStateList.valueOf(activity.getAppAccentColor());
        slider.setProgressTintList(tint);
        slider.setThumbTintList(tint);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                int value = min + progress * step;
                label.setText(title + "   " + value + "%");
                if (fromUser) draft.put(key, value);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        slider.setContentDescription(title);
        slider.setPadding(activity.dp(8), 0, activity.dp(8), 0);
        row.addView(slider, new LinearLayout.LayoutParams(0, activity.dp(38), 1f));
        activity.add(parent, row, 0, 2);
    }
}
