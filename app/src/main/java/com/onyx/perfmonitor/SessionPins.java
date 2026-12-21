package com.onyx.perfmonitor;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Temporary, ordered selection shared by all filters. First pin is the baseline. */
final class SessionPins {
    private final List<String> ids = new ArrayList<>();

    void toggle(String id) {
        if (!ids.remove(id)) ids.add(id);
    }

    boolean contains(String id) { return ids.contains(id); }
    int size() { return ids.size(); }
    boolean canCompare() { return size() == 2; }
    void clear() { ids.clear(); }
    boolean remove(Collection<String> removed) { return ids.removeAll(removed); }
    boolean retain(Collection<String> available) { return ids.retainAll(available); }
    List<String> snapshot() { return new ArrayList<>(ids); }

    String badge(String id) {
        int index = ids.indexOf(id);
        if (index < 0) return null;
        if (size() > 2) return Integer.toString(index + 1);
        return index == 0 ? "A" : "B";
    }
}
