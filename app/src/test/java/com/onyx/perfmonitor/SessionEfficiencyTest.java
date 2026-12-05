package com.onyx.perfmonitor;

import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class SessionEfficiencyTest {
    @Test public void constantPowerAndFps() {
        SessionEfficiency e = SessionEfficiency.calculate(Arrays.asList(0d, 1d, 2d),
                Arrays.asList(true,true,true), Arrays.asList(-2d,-2d,-2d),
                Arrays.asList(60d,60d,60d), Arrays.asList("SF Counter","SF Counter","SF Counter"),
                Arrays.asList("game","game","game"), Arrays.asList(false,false,false));
        assertEquals(2d, e.averageWatts, 1e-9);
        assertEquals(4d/3600, e.energyWh, 1e-9);
        assertEquals(30d, e.fpsPerWatt, 1e-9);
        assertEquals(1000d/30, e.milliJoulesPerFrame, 1e-9);
        assertEquals("Battery discharge data: 100% of recorded time\n"
                + "Matched FPS + power data: 100% of recorded time", e.coverage());
    }

    @Test public void excludesGapsChargingMissingAndSourceChanges() {
        SessionEfficiency e = SessionEfficiency.calculate(Arrays.asList(0d,1d,10d,11d,12d,13d,14d),
                Arrays.asList(true,true,true,true,true,true,true), Arrays.asList(-2d,-2d,-2d,2d,Double.NaN,-2d,-2d),
                Arrays.asList(60d,60d,60d,60d,60d,60d,60d),
                Arrays.asList("SF Counter","SF Counter","SF Counter","SF Counter","SF Counter","SF Counter","TimeStats"),
                Arrays.asList("game","game","game","game","game","game","game"),
                Arrays.asList(false,false,false,false,false,false,false));
        assertEquals(2d, e.powerSeconds, 1e-9);
        assertEquals(1d, e.pairedSeconds, 1e-9);
        assertEquals("Battery discharge data: 14% of recorded time\n"
                + "Matched FPS + power data: 7% of recorded time", e.coverage());
        assertEquals(30d, e.fpsPerWatt, 1e-9);
    }

    @Test public void oneWattIsValidAndDifferentAppsAreNotComparable() {
        SessionEfficiency a = example("game", 2d, -1d);
        SessionEfficiency b = example("other", 2d, -2d);
        assertEquals(1d, a.averageWatts, 1e-9);
        assertEquals(60d, a.fpsPerWatt, 1e-9);
        assertTrue(a.comparableTo(example("game", 2d, -2d)));
        assertFalse(a.comparableTo(b));
        assertFalse(a.comparableTo(example("game", 10d, -2d)));
    }

    private static SessionEfficiency example(String app, double end, double power) {
        return SessionEfficiency.calculate(Arrays.asList(0d,1d,end),
                Arrays.asList(true,true,true), Arrays.asList(power,power,power),
                Arrays.asList(60d,60d,60d), Arrays.asList("SF Counter","SF Counter","SF Counter"),
                Arrays.asList(app,app,app), Arrays.asList(false,false,false));
    }

    @Test public void refusesMixedSourcesAndImpreciseTime() {
        SessionEfficiency e = SessionEfficiency.calculate(Arrays.asList(0d,1d,2d,3d,4d),
                Arrays.asList(true,true,true,true,false), Arrays.asList(-2d,-2d,-2d,-2d,-2d),
                Arrays.asList(60d,60d,60d,60d,60d),
                Arrays.asList("SF Counter","SF Counter","TimeStats","TimeStats","TimeStats"),
                Arrays.asList("game","game","game","game","game"),
                Arrays.asList(false,false,false,false,false));
        assertEquals(3d, e.powerSeconds, 1e-9);
        assertEquals(-1d, e.fpsPerWatt, 0);
        assertEquals("Mixed FPS sources", e.source);
    }
}
