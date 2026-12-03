package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.Locale;
import static org.junit.Assert.*;

public class SessionNumericPrefixTest {
    @Test public void elapsedTimeKeepsOriginalFormatting() {
        for (long time : new long[]{0, 1234, 59000, 60000, 6000000, -1000}) {
            StringBuilder row = new StringBuilder();
            SessionCsvFormatter.appendElapsed(row, time);
            assertEquals(String.format(Locale.US, "%02d:%02d",
                    time / 60000, (time / 1000) % 60), row.toString());
        }
    }

    @Test public void numericPrefixPreservesColumnOrderAndUnavailableValues() {
        Sample s = new Sample();
        s.currentMa = -134.5;
        s.voltage = 3.94567;
        s.power = 0.624;
        s.battery = 82;
        s.temperatureC = 36.25;
        for (double fps : new double[]{-1, 0, 59.95, 119.98, Double.NaN}) {
            s.fps = fps;
            StringBuilder row = new StringBuilder();
            SessionCsvFormatter.appendBasicMetrics(row, s);
            String expected = (fps < 0 ? "" : String.format(Locale.US, "%.1f", fps))
                    + String.format(Locale.US, ",%.0f,%.3f,%.2f,%d,%.1f",
                    s.currentMa, s.voltage, s.power, s.battery, s.temperatureC);
            assertEquals(expected, row.toString());
        }
    }
}
