package com.onyx.perfmonitor;

import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.Region;

/** Cached frame-local silhouette. Transparent pixels connected to the exterior
 * are excluded; the frame and enclosed interior are retained. */
final class FrameInteriorMask {
    static final int ALPHA_THRESHOLD = 32;
    private FrameInteriorMask() {}

    // Bitmap keys are weak; the source path is read-only and never retains the bitmap.
    private static final java.util.WeakHashMap<Bitmap, Path> SOURCE_MASKS = new java.util.WeakHashMap<>();

    static synchronized Path shared(Bitmap bitmap) {
        Path source = SOURCE_MASKS.get(bitmap);
        if (source == null) {
            source = build(bitmap);
            if (SOURCE_MASKS.size() >= 8) SOURCE_MASKS.clear();
            SOURCE_MASKS.put(bitmap, source);
        }
        return source;
    }

    static synchronized void trimCache() {
        SOURCE_MASKS.clear();
    }

    static boolean[] exterior(int[] pixels, int width, int height) {
        int size = width * height;
        boolean[] outside = new boolean[size];
        int[] queue = new int[size];
        int tail = 0;
        for (int x = 0; x < width; x++) {
            tail = visit(pixels, outside, queue, tail, x);
            tail = visit(pixels, outside, queue, tail, (height-1)*width+x);
        }
        for (int y = 0; y < height; y++) {
            tail = visit(pixels, outside, queue, tail, y*width);
            tail = visit(pixels, outside, queue, tail, y*width+width-1);
        }
        for (int head = 0; head < tail; head++) {
            int at = queue[head], x = at % width;
            if (x > 0) tail = visit(pixels, outside, queue, tail, at-1);
            if (x+1 < width) tail = visit(pixels, outside, queue, tail, at+1);
            if (at >= width) tail = visit(pixels, outside, queue, tail, at-width);
            if (at < size-width) tail = visit(pixels, outside, queue, tail, at+width);
        }
        return outside;
    }

    private static int visit(int[] pixels, boolean[] outside, int[] queue, int tail, int at) {
        if (!outside[at] && (pixels[at] >>> 24) < ALPHA_THRESHOLD) {
            outside[at] = true;
            queue[tail++] = at;
        }
        return tail;
    }

    static Path build(Bitmap bitmap) {
        int w = bitmap.getWidth(), h = bitmap.getHeight();
        int[] pixels = new int[w*h];
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
        boolean[] outside = exterior(pixels, w, h);
        Path runs = new Path();
        for (int y = 0; y < h; y++) {
            int x = 0;
            while (x < w) {
                while (x < w && outside[y*w+x]) x++;
                int start = x;
                while (x < w && !outside[y*w+x]) x++;
                if (x > start) runs.addRect(start, y, x, y+1, Path.Direction.CW);
            }
        }
        Region region = new Region();
        region.setPath(runs, new Region(0,0,w,h));
        return region.getBoundaryPath();
    }
}
