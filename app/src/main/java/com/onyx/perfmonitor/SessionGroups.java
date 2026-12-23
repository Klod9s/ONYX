package com.onyx.perfmonitor;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.text.InputFilter;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.BaseAdapter;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/** Group membership follows the stable session ID. Empty groups disappear automatically. */
final class SessionGroups {
    private final MainActivity activity;
    private Map<String, List<SessionItem>> groups = Collections.emptyMap();
    private List<SessionItem> all = Collections.emptyList();
    private final Set<String> expanded = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
    private LinearLayout filter;
    private TextView picker, hint;
    private String selected; // null = all, empty = ungrouped

    SessionGroups(MainActivity activity) {
        this.activity = activity;
        expanded.add("");
    }

    static String clean(String value) {
        String group = SessionLabels.clean(value);
        return group.length() <= 48 ? group : group.substring(0, 48).trim();
    }

    static String group(Context context, String id) {
        return readGroup(context.getSharedPreferences("session_meta", Context.MODE_PRIVATE), id);
    }

    private static String readGroup(SharedPreferences meta, String id) {
        try {
            return meta.getString(id + ".group", "");
        } catch (ClassCastException invalid) {
            return "";
        }
    }

    void attach(LinearLayout parent) {
        picker = activity.text("", 14, true, activity.getAppAccentColor());
        activity.appAccentTextViews.add(picker);
        picker.setSingleLine(true);
        picker.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        picker.setGravity(Gravity.CENTER_VERTICAL);
        filter = new LinearLayout(activity);
        filter.setGravity(Gravity.CENTER_VERTICAL);
        filter.setMinimumHeight(activity.dp(44));
        filter.addView(picker, new LinearLayout.LayoutParams(0, -2, 1f));
        hint = activity.text("Hold/swipe to pin", 12, false,
                activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : AppUiStyle.MUTED);
        hint.setPaddingRelative(activity.dp(8), 0, 0, 0);
        filter.addView(hint);
        filter.setVisibility(View.GONE);
        filter.setOnClickListener(v -> choose(Collections.emptyList()));
        filter.setFocusable(true);
        activity.add(parent, filter, 0, 8);
    }

    void updateHint() {
        hint.setVisibility(activity.pins.size() == 0 && !matching().isEmpty() ? View.VISIBLE : View.GONE);
    }

    boolean filtered() { return selected != null; }

    static Map<String, List<SessionItem>> index(List<SessionItem> items, SharedPreferences meta) {
        Map<String, List<SessionItem>> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (SessionItem item : items) {
            String name = readGroup(meta, item.fileName);
            result.computeIfAbsent(name, key -> new ArrayList<>()).add(item);
        }
        return result;
    }

    void submit(List<SessionItem> items, boolean scroll) {
        boolean newHistory = all != items;
        all = items;
        groups = index(items, activity.getSharedPreferences("session_meta", Context.MODE_PRIVATE));
        if (items.isEmpty() || (filtered() && !selected.isEmpty() && !groups.containsKey(selected)))
            selected = null;
        expanded.removeIf(name -> !name.isEmpty() && !groups.containsKey(name));
        if (activity.pins.size() > 0) {
            Set<String> available = new java.util.HashSet<>();
            for (SessionItem item : items) available.add(item.fileName);
            if (activity.pins.retain(available)) activity.updatePinUi(true);
        }
        if (newHistory) activity.sessionsAdapter.updateHistory(items);
        render(scroll);
    }

    private List<SessionItem> matching() {
        return filtered() ? groups.getOrDefault(selected, Collections.emptyList()) : all;
    }

    List<String> fileNames() {
        List<String> names = new ArrayList<>();
        for (SessionItem item : matching()) names.add(item.fileName);
        return names;
    }

    void toggleSection(String name) {
        if (!expanded.remove(name)) expanded.add(name);
        render(false);
    }

    private void render(boolean scroll) {
        List<SessionItem> visible = matching();
        filter.setVisibility(all.isEmpty() ? View.GONE : View.VISIBLE);
        updateHint();
        picker.setText((filtered() ? title(selected) : "All") + "  ·  " + visible.size());
        activity.sessionsAdapter.submit(SessionRow.build(visible, groups, !filtered(), expanded));
        activity.sessionsEmpty.setText(all.isEmpty()
                ? "No saved sessions yet.\nStart a session on the Monitor tab and it will show up here."
                : "No ungrouped sessions.");
        activity.sessionsEmpty.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
        activity.sessionsList.setVisibility(visible.isEmpty() ? View.GONE : View.VISIBLE);
        if (scroll && !visible.isEmpty()) activity.sessionsList.scrollToPosition(0);
    }

    static String title(String name) { return name.isEmpty() ? "Ungrouped" : name; }

    private SharedPreferences.Editor editor() {
        return activity.getSharedPreferences("session_meta", Context.MODE_PRIVATE).edit();
    }

    // A mixed selection has no current destination. The empty string means Ungrouped.
    static String commonGroup(List<String> ids, SharedPreferences meta) {
        String current = null;
        for (String id : ids) {
            String name = readGroup(meta, id);
            if (current == null) current = name;
            else if (!current.equalsIgnoreCase(name)) return null;
        }
        return current;
    }

    // All is a filter only. Moving to Ungrouped removes membership.
    void choose(List<String> ids) {
        boolean browse = ids.isEmpty();
        String current = browse ? selected : commonGroup(ids,
                activity.getSharedPreferences("session_meta", Context.MODE_PRIVATE));
        TextView heading = activity.text(browse ? "Session groups" : "Move to group",
                activity.isMaterialUi() ? 22 : 20, true, AppUiStyle.foreground(activity));
        heading.setPadding(activity.dp(24), activity.dp(18), activity.dp(24), activity.dp(14));
        List<String> names = SessionRow.destinations(groups);
        names.remove("");
        names.add(0, "");
        if (browse) names.add(0, null);
        Map<String, List<SessionItem>> snapshot = groups;
        int[] counts = new int[names.size()];
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            counts[i] = name == null ? all.size() : groups.getOrDefault(name, Collections.emptyList()).size();
        }
        // Let the dialog's list recycle rows. Keep checked, ordinary and create
        // rows in separate pools so their colors and icons cannot bleed across.
        BaseAdapter choices = new BaseAdapter() {
            @Override public int getCount() { return names.size() + 1; }
            @Override public Object getItem(int position) { return position == names.size() ? null : names.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public int getViewTypeCount() { return 5; }
            @Override public int getItemViewType(int position) {
                if (position == names.size()) return 4;
                String name = names.get(position);
                boolean divider = (browse && position == 1) || position == (browse ? 2 : 1);
                boolean active = name == null ? current == null : name.equalsIgnoreCase(current);
                return (divider ? 2 : 0) + (active ? 1 : 0);
            }
            @Override public View getView(int position, View recycled, android.view.ViewGroup parent) {
                int type = getItemViewType(position);
                if (type == 4 && recycled != null) return recycled;
                String name = type == 4 ? null : names.get(position);
                String label = name == null ? "All" : title(name);
                if (recycled != null) {
                    LinearLayout row = (LinearLayout) recycled.getTag();
                    ((TextView) row.getChildAt(0)).setText(label);
                    ((TextView) row.getChildAt(1)).setText(String.valueOf(counts[position]));
                    describe(row, label, counts[position]);
                    return recycled;
                }
                LinearLayout body = new LinearLayout(activity);
                body.setOrientation(LinearLayout.VERTICAL);
                int inset = activity.dp(activity.isMaterialUi() ? 16 : 12);
                body.setPadding(inset, 0, inset, 0);
                if (type >= 2) pickerDivider(body);
                LinearLayout row = type == 4 ? choice("New group", null, false)
                        : choice(label, counts[position], (type & 1) != 0);
                body.addView(row);
                body.setTag(row);
                return body;
            }
        };
        activity.dialogStyleManager.show(activity.darkDialogBuilder().setCustomTitle(heading)
                .setAdapter(choices, (dialog, position) -> {
                    dialog.dismiss();
                    if (snapshot != groups) return;
                    if (position == names.size()) {
                        edit(null, browse ? activity.pins.snapshot() : ids);
                    } else if (browse) {
                        selected = names.get(position);
                        render(true);
                    } else {
                        move(ids, names.get(position));
                    }
                }), false);
    }

    private static void describe(View row, String title, int count) {
        row.setContentDescription(title + ", " + count + (count == 1 ? " session" : " sessions"));
    }

    private void pickerDivider(LinearLayout body) {
        View line = new View(activity);
        line.setBackgroundColor(activity.isMinimalUi() ? AppUiStyle.minimalLine(activity)
                : activity.isMaterialUi() ? AppUiStyle.OUTLINE : 0xff374658);
        LinearLayout.LayoutParams rule = new LinearLayout.LayoutParams(-1, activity.dp(1));
        rule.setMargins(activity.dp(12), activity.dp(6), activity.dp(12), activity.dp(6));
        body.addView(line, rule);
    }

    private LinearLayout choice(String title, Integer count, boolean active) {
        boolean minimal = activity.isMinimalUi(), material = activity.isMaterialUi();
        int accent = activity.getAppAccentColor();
        int muted = minimal ? AppUiStyle.minimalMuted(activity) : AppUiStyle.MUTED;
        int radius = activity.dp(minimal ? 6 : material ? 28 : 12);
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(activity.dp(material ? 56 : 52));
        row.setPadding(activity.dp(12), activity.dp(8), activity.dp(12), activity.dp(8));
        row.setFocusable(false);
        row.setSelected(active);
        if (minimal) {
            row.setBackground(AppUiStyle.minimalChoice(activity, accent, active, radius, activity.dp(1)));
        } else if (active && !material) {
            row.setBackground(AppUiStyle.monitorAction(accent, false, radius, activity.dp(1)));
        } else {
            row.setBackground(AppUiStyle.actionRipple(active ? AppUiStyle.accentContainer(accent)
                    : Color.TRANSPARENT, radius));
        }

        boolean create = count == null;
        TextView label = activity.text(title, material ? 16 : 15, active || create,
                create || (active && !material) ? accent : AppUiStyle.foreground(activity));
        label.setGravity(Gravity.CENTER_VERTICAL);
        label.setMaxLines(2);
        label.setEllipsize(TextUtils.TruncateAt.END);
        int icon = create ? R.drawable.ic_profile_add : R.drawable.ic_builder_done;
        // Reserve the checkmark's width even when hidden. Minimal puts it beside the count.
        if (minimal && !create) {
            label.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, icon, 0);
        } else {
            label.setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0);
        }
        label.setCompoundDrawableTintList(ColorStateList.valueOf(active || create ? accent : Color.TRANSPARENT));
        label.setCompoundDrawablePadding(activity.dp(10));
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
        if (!create) {
            TextView total = activity.text(String.valueOf(count), 13, active, active ? accent : muted);
            total.setGravity(Gravity.CENTER);
            total.setMinWidth(activity.dp(32));
            total.setPadding(activity.dp(8), activity.dp(3), activity.dp(8), activity.dp(3));
            if (!minimal) total.setBackground(AppUiStyle.solid(
                    material ? AppUiStyle.SURFACE : 0xff101923, activity.dp(16)));
            LinearLayout.LayoutParams end = new LinearLayout.LayoutParams(-2, -2);
            end.setMarginStart(activity.dp(8));
            row.addView(total, end);
            describe(row, title, count);
        }
        return row;
    }

    private void move(List<String> ids, String name) {
        SharedPreferences.Editor changes = editor();
        for (String id : ids) {
            if (name.isEmpty()) changes.remove(id + ".group");
            else changes.putString(id + ".group", name);
        }
        changes.apply();
        selected = name;
        expanded.add(name);
        activity.clearPins();
        submit(all, true);
    }

    void addActions(LinearLayout menu, android.widget.PopupWindow popup) {
        if (filtered() && !selected.isEmpty()) {
            menu.addView(activity.menuRow("Edit group", android.graphics.Color.WHITE, () -> {
                popup.dismiss();
                edit(selected, Collections.emptyList());
            }));
        }
    }

    private void edit(String existing, List<String> ids) {
        if (all.isEmpty()) {
            Toast.makeText(activity, "Save a session first", Toast.LENGTH_SHORT).show();
            return;
        }
        // Hold the IDs shown in this dialog even if a recording finishes while it is open.
        List<SessionItem> rows = ids.isEmpty() ? all : Collections.emptyList();
        boolean[] checked = new boolean[rows.size()];
        String[] titles = new String[rows.size()];
        DateFormat dates = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM);
        for (int i = 0; i < rows.size(); i++) {
            SessionItem item = rows.get(i);
            String id = item.fileName;
            String name = group(activity, id);
            String label = SessionLabels.get(activity, id);
            if (label.isEmpty() && item.imported) label = item.originalName;
            String date = dates.format(new Date(item.sessionTimeMs));
            titles[i] = label.isEmpty() ? date : label + " · " + date;
            checked[i] = existing != null && existing.equalsIgnoreCase(name);
        }
        EditText input = new EditText(activity);
        input.setHint("Group name");
        input.setText(existing);
        input.setSingleLine();
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(48)});
        input.setTextColor(AppUiStyle.foreground(activity));
        input.setHintTextColor(activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : AppUiStyle.MUTED);
        input.setBackgroundTintList(ColorStateList.valueOf(activity.getAppAccentColor()));
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(activity.dp(20), activity.dp(16), activity.dp(20), activity.dp(8));
        header.addView(activity.text(existing == null ? "New group" : "Edit group", 18, true,
                AppUiStyle.foreground(activity)));
        header.addView(input, new LinearLayout.LayoutParams(-1, -2));
        header.addView(activity.text(ids.isEmpty() ? "Selected sessions move into this group."
                : ids.size() == 1 ? "1 session" : ids.size() + " sessions", 12, false,
                activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : AppUiStyle.MUTED));
        AlertDialog.Builder builder = activity.darkDialogBuilder()
                .setPositiveButton("Save", null).setNegativeButton("Cancel", null);
        if (ids.isEmpty()) {
            builder.setCustomTitle(header)
                    .setMultiChoiceItems(titles, checked, (d, index, value) -> checked[index] = value);
        } else {
            builder.setView(header);
        }
        if (existing != null) builder.setNeutralButton("Ungroup all", (d, w) ->
                activity.showDarkDialog(activity.darkDialogBuilder().setTitle("Remove group?")
                        .setMessage("All recordings will stay in Sessions.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Ungroup", (confirm, which) -> {
                            SharedPreferences.Editor changes = editor();
                            for (SessionItem item : all) {
                                if (existing.equalsIgnoreCase(group(activity, item.fileName)))
                                    changes.remove(item.fileName + ".group");
                            }
                            changes.apply();
                            selected = null;
                            submit(all, true);
                        }), false));
        AlertDialog dialog = builder.create();
        activity.dialogStyleManager.show(dialog, false);
        // AlertDialog checks only the custom body for editors. Ours is above its built-in list.
        if (dialog.getWindow() != null) dialog.getWindow().clearFlags(
                android.view.WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String name = clean(input.getText().toString());
            if (name.isEmpty() || name.equalsIgnoreCase("All") || name.equalsIgnoreCase("Ungrouped")
                    || name.equalsIgnoreCase("New group") || name.equalsIgnoreCase("New group…")) {
                input.setError("Choose a group name");
                return;
            }
            if (groups.containsKey(name) && !name.equalsIgnoreCase(existing)) {
                input.setError("That group already exists");
                return;
            }
            if (!ids.isEmpty()) {
                move(ids, name);
                dialog.dismiss();
                return;
            }
            SharedPreferences.Editor changes = editor();
            boolean any = false;
            for (int i = 0; i < rows.size(); i++) {
                String id = rows.get(i).fileName;
                if (checked[i]) {
                    changes.putString(id + ".group", name);
                    any = true;
                } else if (existing != null && existing.equalsIgnoreCase(group(activity, id))) {
                    changes.remove(id + ".group");
                }
            }
            if (!any) {
                Toast.makeText(activity, "Select at least one session", Toast.LENGTH_SHORT).show();
                return;
            }
            changes.apply();
            selected = name;
            expanded.add(name);
            submit(all, true);
            dialog.dismiss();
        });
    }
}
