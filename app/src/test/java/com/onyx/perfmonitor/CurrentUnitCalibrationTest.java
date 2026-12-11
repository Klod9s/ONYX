package com.onyx.perfmonitor;

import org.junit.Test;
import static org.junit.Assert.*;

public class CurrentUnitCalibrationTest {
    private static final long BASE = 5_000_000;
    private static long charge(long ms, double ma, int flow) {
        return BASE + Math.round(flow * ma * ms / 3600.0);
    }

    @Test public void normalMicroampsNeverReadCounterAndLowSamplesStayMicroamps() {
        CurrentUnitCalibration c = new CurrentUnitCalibration();
        assertEquals(-409, c.convert(-409000, false, -1, 0, () -> { throw new AssertionError(); }), 0.0);
        assertFalse(c.confirmed());
        c.convert(-409000, false, -1, 5000, () -> { throw new AssertionError(); });
        c.convert(-409000, false, -1, 10000, () -> { throw new AssertionError(); });
        assertEquals(-0.4, c.convert(-400, false, -1, 15000, () -> { throw new AssertionError(); }), 0.0);
        assertTrue(c.confirmed());
    }

    @Test public void lowMagnitudeAloneDoesNotProveMilliamps() {
        CurrentUnitCalibration c = new CurrentUnitCalibration();
        for (long t = 0; t <= 180000; t += 5000) {
            assertEquals(-0.4, c.convert(-400, false, -1, t, () -> Long.MIN_VALUE), 0.0);
        }
        assertFalse(c.confirmed());
    }

    @Test public void twoIndependentDischargeWindowsConfirmMilliamps() {
        CurrentUnitCalibration c = new CurrentUnitCalibration();
        for (long t = 0; t <= 120000; t += 5000) {
            final long q = charge(t, 400, -1);
            assertEquals(t < 120000 ? -0.4 : -400,
                    c.convert(-400, false, -1, t, () -> q), 0.0);
        }
        assertTrue(c.confirmed());
        assertTrue(c.description(false).contains("counter-confirmed"));
        assertTrue(Double.isNaN(c.convert(-410000, false, -1, 125000, () -> { throw new AssertionError(); })));
        assertEquals(-400, c.convert(-400, false, -1, 130000, () -> { throw new AssertionError(); }), 0.0);
    }

    @Test public void confirmedUnitSurvivesDirectionAndGap() {
        CurrentUnitCalibration c = new CurrentUnitCalibration();
        for (long t = 0; t <= 120000; t += 5000) {
            final long q = charge(t, 600, 1);
            c.convert(600, false, 1, t, () -> q);
        }
        assertEquals(600, c.convert(600, false, 1, 125000, () -> charge(125000, 600, 1)), 0.0);
        assertEquals(-600, c.convert(-600, false, -1, 130000, () -> BASE), 0.0);
        assertTrue(c.confirmed());
        assertEquals(600, c.convert(600, false, 0, 150000, () -> { throw new AssertionError(); }), 0.0);
    }

    @Test public void reversedOrUnchangingCounterCannotConfirmMilliamps() {
        CurrentUnitCalibration c = new CurrentUnitCalibration();
        for (long t = 0; t <= 180000; t += 5000) {
            final long q = charge(t, 400, 1);
            assertEquals(-0.4, c.convert(-400, false, -1, t, () -> q), 0.0);
        }
        assertFalse(c.confirmed());
        c.reset();
        for (long t = 0; t <= 180000; t += 5000) {
            assertEquals(-0.4, c.convert(-400, false, -1, t, () -> BASE), 0.0);
        }
        assertFalse(c.confirmed());
    }

    @Test public void confirmedUnitDoesNotNeedCounter() {
        CurrentUnitCalibration c = new CurrentUnitCalibration();
        for (long t = 0; t <= 120000; t += 5000) {
            final long q = charge(t, 400, -1);
            c.convert(-400, false, -1, t, () -> q);
        }
        assertTrue(c.confirmed());
        assertEquals(-400, c.convert(-400, false, -1, 125000, () -> { throw new AssertionError(); }), 0.0);
        assertTrue(c.confirmed());
    }

    @Test public void existingHonorDefaultRemainsUntilEvidenceOverridesIt() {
        CurrentUnitCalibration c = new CurrentUnitCalibration();
        assertEquals(-400, c.convert(-400, true, -1, 0, () -> Long.MIN_VALUE), 0.0);
        assertEquals(-400, c.convert(-400000, true, -1, 5000, () -> { throw new AssertionError(); }), 0.0);
        assertEquals(-400, c.convert(-400, true, -1, 10000, () -> Long.MIN_VALUE), 0.0);
        assertFalse(c.confirmed());
        for(long t=15000;t<=35000;t+=5000)
            c.convert(-400000,true,-1,t,()->{throw new AssertionError();});
        assertTrue(c.confirmed());
        assertEquals(-0.4,c.convert(-400,true,-1,40000,()->{throw new AssertionError();}),0.0);
    }

    @Test public void milliampCounterMistakenForMicroampCounterCannotOverrideHonorDefault() {
        CurrentUnitCalibration c=new CurrentUnitCalibration();
        for(long t=0;t<=180000;t+=5000){
            final long q=charge(t,0.4,-1);
            assertEquals(-400,c.convert(-400,true,-1,t,()->q),0.0);
        }
        assertTrue(c.confirmed());
        assertTrue(c.fromCompatibility());
        assertEquals(CurrentUnitCalibration.MILLIAMPS,c.confirmedUnit());
    }

    @Test public void compatibilityRequiresSpacedSamplesAndSurvivesOneSpike() {
        CurrentUnitCalibration c=new CurrentUnitCalibration();
        for(long t=0;t<=10000;t+=1000) {
            c.convert(-400,true,-1,t,()->{throw new AssertionError();});
            assertEquals(t>=10000,c.confirmed());
        }
        assertTrue(c.fromCompatibility());
        c.convert(-400000,true,-1,15000,()->{throw new AssertionError();});
        assertEquals(-400,c.convert(-400,true,-1,20000,()->{throw new AssertionError();}),0);
        assertTrue(c.fromCompatibility());
        for(long t=25000;t<=45000;t+=5000)
            c.convert(-400000,true,-1,t,()->{throw new AssertionError();});
        assertEquals(CurrentUnitCalibration.MICROAMPS,c.confirmedUnit());
        assertFalse(c.fromCompatibility());
    }

    @Test public void conflictingAmbiguousSysfsDoesNotOverrideUsableApi() {
        assertTrue(MonitoringEngine.preferApiForAmbiguousSysfs(false, -0.4, -400));
        assertFalse(MonitoringEngine.preferApiForAmbiguousSysfs(true, -0.4, -400));
        assertFalse(MonitoringEngine.preferApiForAmbiguousSysfs(false, -400, -410));
    }
}
