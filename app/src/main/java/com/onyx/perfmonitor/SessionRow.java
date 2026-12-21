package com.onyx.perfmonitor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** A section or a recording. Collapsing a section never changes the filter or export scope. */
final class SessionRow {
    final SessionItem item;
    final String group;
    final int count;
    final boolean expanded;

    private SessionRow(SessionItem item, String group, int count, boolean expanded) {
        this.item = item;
        this.group = group;
        this.count = count;
        this.expanded = expanded;
    }

    // An empty group name still identifies a child of the Ungrouped section.
    boolean nested() { return item != null && group != null; }

    boolean sameRow(SessionRow other) {
        return item == null ? other.item == null && group.equals(other.group)
                : other.item != null && item.fileName.equals(other.item.fileName);
    }

    static List<SessionRow> build(List<SessionItem> filtered, Map<String, List<SessionItem>> groups,
                                  boolean showAll, Set<String> expanded) {
        List<SessionRow> rows = new ArrayList<>();
        if (!showAll || groups.isEmpty() || (groups.size() == 1 && groups.containsKey(""))) {
            addItems(rows, filtered, null);
        } else {
            for (String name : destinations(groups)) {
                List<SessionItem> items = groups.get(name);
                if (items == null || items.isEmpty()) continue;
                boolean open = expanded.contains(name);
                rows.add(new SessionRow(null, name, items.size(), open));
                if (open) addItems(rows, items, name);
            }
        }
        return rows;
    }

    static List<String> destinations(Map<String, List<SessionItem>> groups) {
        List<String> names = new ArrayList<>(groups.keySet());
        names.remove("");
        names.add(""); // Ungrouped is always available, even if currently empty.
        return names;
    }

    private static void addItems(List<SessionRow> rows, List<SessionItem> items, String group) {
        for (SessionItem item : items) rows.add(new SessionRow(item, group, 0, false));
    }
}
