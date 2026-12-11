package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class BatteryReadingWarningTest {
    private static Sample discharge(double ma, double watts) {
        Sample s = new Sample();
        s.currentMa = ma; s.power = watts; s.voltage = 4;
        s.currentValid = s.powerValid = s.batteryUnplugged = true;
        return s;
    }

    @Test public void sustainedTinyDischargeWarnsButBriefSpikeDoesNot() {
        BatteryReadingWarning w = new BatteryReadingWarning();
        Sample tiny = discharge(-0.4, -0.0016);
        for (long t = 0; t < 15000; t += 500) assertFalse(w.observe(tiny, t));
        assertTrue(w.observe(tiny, 15000));
        assertFalse(w.observe(discharge(-400, -1.6), 15500));
        assertFalse(w.active());
    }

    @Test public void gapsAndInvalidSamplesRestartEvidence() {
        BatteryReadingWarning w = new BatteryReadingWarning();
        Sample tiny = discharge(-0.4, -0.0016);
        assertFalse(w.observe(tiny, 0));
        assertFalse(w.observe(tiny, 20000));
        tiny.powerValid = false;
        assertFalse(w.observe(tiny, 20500));
        assertFalse(w.active());
    }

    @Test public void chargingAndZeroNeverWarn() {
        BatteryReadingWarning w = new BatteryReadingWarning();
        Sample s = discharge(-0.4, -0.0016);
        s.batteryUnplugged = false;
        for (long t = 0; t <= 20000; t += 500) assertFalse(w.observe(s, t));
        s.batteryUnplugged = true;
        s.power = 0;
        for (long t = 0; t <= 20000; t += 500) assertFalse(w.observe(s, t));
    }
}
