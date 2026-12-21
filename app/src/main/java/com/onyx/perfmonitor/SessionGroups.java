package com.onyx.perfmonitor;

import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.InputFilter;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Group membership follows the stable session ID. Empty groups disappear automatically. */
final class SessionGroups {
    private final MainActivity activity;
    private Map<String, List<SessionItem>> groups = Collections.emptyMap();
    private List<SessionItem> all = Collections.emptyList();
    private TextView picker;
    private String selected; // null = all, empty = ungrouped

    SessionGroups(MainActivity activity) {
        this.activity = activity;
    }

    static String clean(String value) {
        String group = SessionLabels.clean(value);
        return group.length() <= 48 ? group : group.substring(0, 48).trim();
    }

    static String group(Context context, String id) {
        return context.getSharedPreferences("session_meta", Context.MODE_PRIVATE).getString(id + ".group", "");
    }

    void attach(LinearLayout parent) {
        picker = activity.text("", 14, true, activity.getAppAccentColor());
        activity.appAccentTextViews.add(picker);
        picker.setSingleLine(true);
        picker.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        picker.setGravity(Gravity.CENTER_VERTICAL);
        picker.setMinHeight(activity.dp(44));
        picker.setVisibility(View.GONE);
        picker.setOnClickListener(v -> choose(null));
        parent.addView(picker, new LinearLayout.LayoutParams(-1, -2));
    }

    boolean filtered() { return selected != null; }
    boolean canCompare() { return all.size() > 1; }

    static Map<String, List<SessionItem>> index(List<SessionItem> items, SharedPreferences meta) {
        Map<String, List<SessionItem>> result = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (SessionItem item : items) {
            String name = meta.getString(item.fileName + ".group", "");
            result.computeIfAbsent(name, key -> new ArrayList<>()).add(item);
        }
        return result;
    }

    void submit(List<SessionItem> items, boolean scroll) {
        all = items;
        groups = index(items, activity.getSharedPreferences("session_meta", Context.MODE_PRIVATE));
        boolean grouped = groups.size() > (groups.containsKey("") ? 1 : 0);
        if (!grouped || (filtered() && !groups.containsKey(selected))) selected = null;
        picker.setVisibility(grouped ? View.VISIBLE : View.GONE);
        picker.setText((filtered() ? title(selected) : "All sessions") + "  ▾");
        List<SessionItem> visible = filtered() ? groups.get(selected) : items;
        activity.sessionsAdapter.submit(visible, items);
        activity.sessionsCount.setText(visible.size() + (activity.isMaterialUi() ? " saved" : " SAVED"));
        if (scroll) activity.sessionsList.scrollToPosition(0);
    }

    private static String title(String name) { return name.isEmpty() ? "Ungrouped" : name; }

    private SharedPreferences.Editor editor() {
        return activity.getSharedPreferences("session_meta", Context.MODE_PRIVATE).edit();
    }

    // A null ID changes the filter. A session ID moves just that recording.
    void choose(String id) {
        List<String> names = new ArrayList<>(groups.keySet());
        if (id != null && !groups.containsKey("")) names.add(0, "");
        List<String> options = new ArrayList<>();
        if (id == null) options.add("All sessions  ·  " + all.size());
        for (String name : names) options.add(title(name) + "  ·  " + groups.getOrDefault(name, Collections.emptyList()).size());
        options.add("New group…");
        activity.showDarkDialog(activity.darkDialogBuilder()
                .setTitle(id == null ? "Session groups" : "Move to group")
                .setItems(options.toArray(new String[0]), (dialog, index) -> {
                    if (index == options.size() - 1) {
                        edit(null, id);
                    } else if (id == null) {
                        selected = index == 0 ? null : names.get(index - 1);
                        submit(all, true);
                    } else {
                        String name = names.get(index);
                        if (name.isEmpty()) editor().remove(id + ".group").apply();
                        else editor().putString(id + ".group", name).apply();
                        submit(all, false);
                    }
                }), false);
    }

    void addActions(LinearLayout menu, android.widget.PopupWindow popup) {
        menu.addView(activity.menuRow("New group", android.graphics.Color.WHITE, () -> {
            popup.dismiss();
            edit(null, null);
        }));
        if (filtered() && !selected.isEmpty()) {
            menu.addView(activity.menuRow("Edit group", android.graphics.Color.WHITE, () -> {
                popup.dismiss();
                edit(selected, null);
            }));
        }
    }

    private void edit(String existing, String initialId) {
        if (all.isEmpty()) {
            Toast.makeText(activity, "Save a session first", Toast.LENGTH_SHORT).show();
            return;
        }
        // Hold the IDs shown in this dialog even if a recording finishes while it is open.
        List<SessionItem> rows = all;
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
            titles[i] = (label.isEmpty() ? date : label + " · " + date)
                    + (name.isEmpty() ? "" : " · " + name);
            checked[i] = existing == null ? id.equals(initialId) : existing.equalsIgnoreCase(name);
        }
        EditText input = new EditText(activity);
        input.setHint("Group name");
        input.setText(existing);
        input.setSingleLine();
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(48)});
        input.setTextColor(AppUiStyle.foreground(activity));
        input.setHintTextColor(activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : AppUiStyle.MUTED);
        input.setBackgroundTintList(android.content.res.ColorStateList.valueOf(activity.getAppAccentColor()));
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(activity.dp(20), activity.dp(16), activity.dp(20), activity.dp(8));
        header.addView(activity.text(existing == null ? "New group" : "Edit group", 18, true,
                AppUiStyle.foreground(activity)));
        header.addView(input, new LinearLayout.LayoutParams(-1, -2));
        header.addView(activity.text("Selected sessions move into this group.", 12, false,
                activity.isMinimalUi() ? AppUiStyle.minimalMuted(activity) : AppUiStyle.MUTED));
        AlertDialog.Builder builder = activity.darkDialogBuilder().setCustomTitle(header)
                .setMultiChoiceItems(titles, checked, (d, index, value) -> checked[index] = value)
                .setPositiveButton("Save", null).setNegativeButton("Cancel", null);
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
            if (name.isEmpty() || name.equalsIgnoreCase("All sessions") || name.equalsIgnoreCase("Ungrouped")) {
                input.setError("Choose a group name");
                return;
            }
            if (groups.containsKey(name) && !name.equalsIgnoreCase(existing)) {
                input.setError("That group already exists");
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
            submit(all, true);
            dialog.dismiss();
        });
    }
}
