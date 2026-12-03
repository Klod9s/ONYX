package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.Locale;
import java.util.Random;
import static org.junit.Assert.assertEquals;

public class FastDecimalTest {
    @Test public void matchesExistingCsvPrecisionAndRounding() {
        double[] values = {0, -0.0, 8.333333, 16.666667, 1.005, 2.675, 9.9995,
                -1.005, -0.0001, Double.NaN, Double.POSITIVE_INFINITY, -1e20, 10000};
        for (int places : new int[]{0, 1, 2, 3, 6}) {
            for (double value : values) check(value, places);
            Random random = new Random(123);
            for (int i = 0; i < 2000; i++) check((random.nextDouble() - .5) * 20000, places);
        }
    }

    private static void check(double value, int places) {
        StringBuilder out = new StringBuilder("prefix,");
        FastDecimal.append(out, value, places);
        assertEquals("prefix," + String.format(Locale.US, "%." + places + "f", value), out.toString());
    }
}
