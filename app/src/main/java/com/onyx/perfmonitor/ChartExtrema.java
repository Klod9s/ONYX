package com.onyx.perfmonitor;

import java.util.Arrays;

/** Indices of the first low and high valid readings in each group of sensor samples. */
final class ChartExtrema {
    static final int SIZE = 16;
    private final double[] values;
    private final int[] highs, lows;

    ChartExtrema(double[] values, int size) {
        this.values = values;
        highs = new int[(size + SIZE - 1) / SIZE];
        lows = new int[highs.length];
        Arrays.fill(highs, -1);
        Arrays.fill(lows, -1);
    }

    void include(int i) {
        int block = i / SIZE;
        if (highs[block] < 0 || values[i] > values[highs[block]]) highs[block] = i;
        if (lows[block] < 0 || values[i] < values[lows[block]]) lows[block] = i;
    }

    int high(int i) { return highs[i / SIZE]; }
    int low(int i) { return lows[i / SIZE]; }
}
