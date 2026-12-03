package com.onyx.perfmonitor;

/** Pure graph coordinates, deliberately independent of Android graphics and View initialization. */
final class CustomOverlayGraphGeometry {
    private CustomOverlayGraphGeometry() {}

    static float graphX(int index, float width, int capacity) {
        return width * index / (capacity - 1f);
    }
}
