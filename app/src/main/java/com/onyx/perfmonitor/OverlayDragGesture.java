package com.onyx.perfmonitor;

/** Pointer-index-zero drag policy for API 26+. One instance per overlay service. */
final class OverlayDragGesture {
    static final int NONE = 0, SAVE = 1, TOGGLE = 2;
    private int pointerId = -1;
    private boolean active, moved, multiTouch;

    void begin(int id) {
        pointerId = id;
        active = true;
        moved = false;
        multiTouch = false;
    }

    boolean active() { return active; }
    int pointerId() { return pointerId; }

    void additionalPointer() {
        if (active) multiTouch = true;
    }

    boolean canMove(int pointerIndex) {
        return active && pointerId >= 0 && pointerIndex == 0;
    }

    boolean move(boolean outsideSlop) {
        if (!active) return false;
        moved |= outsideSlop;
        return moved;
    }

    int pointerUp(int id) {
        if (!active || id != pointerId) return NONE;
        int action = moved ? SAVE : NONE;
        cancel();
        return action;
    }

    int finish() {
        int action = !active ? NONE : moved ? SAVE : multiTouch ? NONE : TOGGLE;
        cancel();
        return action;
    }

    void cancel() {
        active = false;
        moved = false;
        multiTouch = false;
        pointerId = -1;
    }
}
