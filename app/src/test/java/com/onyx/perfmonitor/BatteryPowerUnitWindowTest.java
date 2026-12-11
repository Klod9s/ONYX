package com.onyx.perfmonitor;
import org.junit.Test;
import static org.junit.Assert.*;

public class BatteryPowerUnitWindowTest {
    @Test public void unknownVendorMilliampAndMicroampBothSaveAfterTenSeconds(){
        for(long raw:new long[]{-400,-400000}){
            CurrentUnitCalibration c=new CurrentUnitCalibration();
            for(long now=0;now<=10000;now+=500){
                assertEquals(-400,c.convert(raw,false,-1,now,4,()->{throw new AssertionError();}),0);
                assertEquals(now==10000,c.confirmed());
            }
            assertTrue(c.powerInferred());
        }
    }
    @Test public void ambiguousAndConflictingSamplesNeverLock(){
        for(long raw:new long[]{0,-15000,-5,-20000000}){
            BatteryPowerUnitWindow w=new BatteryPowerUnitWindow();
            for(long now=0;now<=10000;now+=500)assertEquals(0,w.observe(raw,4,-1,now));
        }
        BatteryPowerUnitWindow w=new BatteryPowerUnitWindow();
        for(long now=0;now<=10000;now+=500)
            assertEquals(0,w.observe(now==5000?-400000:-400,4,-1,now));
    }
    @Test public void duplicateTimestampsAndUnknownFlowCannotLock(){
        BatteryPowerUnitWindow w=new BatteryPowerUnitWindow();
        for(int i=0;i<30;i++)assertEquals(0,w.observe(-400,4,-1,0));
        assertEquals(0,w.observe(-400,4,-1,10000));
        w.reset();
        for(long now=0;now<=10000;now+=500)assertEquals(0,w.observe(-400,4,0,now));
    }
    @Test public void slowMonitoringCanConfirmAndAmbiguousWindowCanRetry(){
        BatteryPowerUnitWindow w=new BatteryPowerUnitWindow();
        for(long now=0;now<25000;now+=5000){
            assertEquals(0,w.observe(-400000,4,-1,now));
            assertEquals(now>=10000,w.finished());
        }
        assertEquals(CurrentUnitCalibration.MICROAMPS,w.observe(-400000,4,-1,25000));
        w.reset();
        for(long now=0;now<=10000;now+=500)assertEquals(0,w.observe(-15000,4,-1,now));
        assertTrue(w.finished());
        for(long now=15000;now<40000;now+=5000)assertEquals(0,w.observe(-400,4,-1,now));
        assertEquals(CurrentUnitCalibration.MILLIAMPS,w.observe(-400,4,-1,40000));
    }
    @Test public void counterFallbackRemainsAvailable(){
        CurrentUnitCalibration c=new CurrentUnitCalibration();
        final int[] reads={0};
        for(long now=0;now<=130000;now+=5000){
            final long q=5000000-Math.round(400*now/3600.0);
            c.convert(-400,false,-1,now,-1,()->{reads[0]++;return q;});
            if(now<10000)assertEquals(0,reads[0]);
            if(now==10000)assertEquals(1,reads[0]);
            if(now<130000)assertFalse(c.confirmed());
        }
        assertEquals(25,reads[0]);
        assertTrue(c.confirmed());
        assertEquals(CurrentUnitCalibration.MILLIAMPS,c.confirmedUnit());
        assertFalse(c.powerInferred());
    }
}
