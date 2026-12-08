package com.onyx.perfmonitor;

import java.util.AbstractList;
import java.util.RandomAccess;

/** Fixed-size primitive graph window, confined to the overlay main thread. */
final class OverlayGraphHistory extends AbstractList<Float> implements RandomAccess {
    private final float[] points;
    private int head, size, transitions;
    private long revision;

    OverlayGraphHistory(int capacity) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity");
        points = new float[capacity];
    }

    @Override public int size() { return size; }

    @Override public Float get(int index) { return valueAt(index); }

    float valueAt(int index) {
        if (index < 0 || index >= size) throw new IndexOutOfBoundsException();
        return points[(head + index) % points.length];
    }

    long revision() { return revision; }

    /** Same visible history and gap semantics as shifting a full ArrayList. */
    boolean append(float reading) {
        float value = GraphSegments.normalize(reading);
        if (size == points.length) {
            if (transitions == 0 && points[head] == value) return false;
            if (size > 1 && valueAt(0) != valueAt(1)) transitions--;
            head = (head + 1) % points.length;
            size--;
        }
        if (size > 0 && valueAt(size - 1) != value) transitions++;
        points[(head + size) % points.length] = value;
        size++;
        revision++;
        modCount++;
        return true;
    }

    @Override public void clear() {
        if (size == 0) return;
        head = size = transitions = 0;
        revision++;
        modCount++;
    }
}
