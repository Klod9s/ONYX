package com.onyx.perfmonitor;

import java.util.ArrayDeque;

/** Bounded, in-memory editor history. Continuous gestures share one undo step. */
final class CustomOverlayHistory {
    static final int LIMIT = 50;
    static final class State {
        final CustomOverlayLayout layout;
        final int selected;
        State(CustomOverlayLayout layout, int selected) {
            this(layout, selected, true);
        }
        private State(CustomOverlayLayout layout, int selected, boolean copy) {
            this.layout = copy ? layout.copy() : layout;
            this.selected = selected;
        }
    }

    private final ArrayDeque<State> undo = new ArrayDeque<>(), redo = new ArrayDeque<>();
    private State current;
    private Object group, lastGroup;

    CustomOverlayHistory(CustomOverlayLayout initial, int selected) {
        current = new State(initial, selected);
    }

    void begin(Object token) {
        if (group != token) lastGroup = null;
        group = token;
    }

    void end() { group = null; lastGroup = null; }

    void end(Object token) {
        if (group == token) end();
    }

    void record(CustomOverlayLayout next, int selected) {
        if (current.layout.sameContent(next)) {
            if (current.selected != selected) current = new State(current.layout, selected, false);
            return;
        }
        if (group == null || group != lastGroup) push(undo, current);
        current = new State(next, selected);
        redo.clear();
        lastGroup = group;
    }

    boolean canUndo() { return !undo.isEmpty(); }
    boolean canRedo() { return !redo.isEmpty(); }

    State undo() {
        end();
        if (!canUndo()) return null;
        push(redo, current);
        current = undo.removeLast();
        return new State(current.layout, current.selected);
    }

    State redo() {
        end();
        if (!canRedo()) return null;
        push(undo, current);
        current = redo.removeLast();
        return new State(current.layout, current.selected);
    }

    private static void push(ArrayDeque<State> stack, State state) {
        if (stack.size() == LIMIT) stack.removeFirst();
        stack.addLast(state);
    }
}
