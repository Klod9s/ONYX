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
        for(long now=10000;now<=180000;now+=5000)
            assertTrue(b.due(now,true));
        assertFalse(b.due(185000,true));
        assertFalse(b.due(190000,true));
        assertTrue(b.due(210000,true));
        assertFalse(b.due(215000,false));
        assertTrue(b.due(220000,true));
        b.reset();
        assertTrue(b.due(221000,true));
    }
}
