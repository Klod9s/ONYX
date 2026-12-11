package com.onyx.perfmonitor;
import org.junit.Test;
import static org.junit.Assert.*;
public class BatteryCalibrationBurstTest {
    @Test public void boundedCadenceAndConfirmation(){
        BatteryCalibrationBurst b=new BatteryCalibrationBurst();
        assertFalse(b.due(0,false));
        assertTrue(b.due(0,true));
        assertFalse(b.due(4999,true));
        assertTrue(b.due(5000,true));
        assertTrue(b.due(180000,true));
        assertFalse(b.due(185000,true));
        assertFalse(b.due(190000,false));
        assertTrue(b.due(195000,true));
        b.reset();
        assertTrue(b.due(196000,true));
    }
}
