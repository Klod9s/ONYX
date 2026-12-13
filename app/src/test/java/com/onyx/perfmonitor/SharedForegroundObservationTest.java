package com.onyx.perfmonitor;
import org.junit.Test;
import static org.junit.Assert.*;
public class SharedForegroundObservationTest {
    private SharedForegroundObservation event(long generation,long seq,long at,int display,String pkg,boolean valid){
        return new SharedForegroundObservation(generation,seq,at,display,pkg,valid,true,false);
    }
    @Test public void handoffRequiresFreshDefaultDisplayAndUnlockedScreen(){
        SharedForegroundObservation first=event(1,1,100,0,"com.game.app",true);
        assertTrue(first.usableFor(-1,100));assertTrue(first.usableFor(0,100));
        assertFalse(first.usableFor(2,100));assertFalse(first.usableFor(-2,100));
        assertFalse(first.usableFor(0,99));assertFalse(first.usableFor(0,12101));
        assertFalse(new SharedForegroundObservation(1,2,101,0,"com.game.app",true,true,true).usableFor(0,101));
        assertFalse(new SharedForegroundObservation(1,2,101,0,"com.game.app",true,false,false).usableFor(0,101));
    }
    @Test public void heartbeatDoesNotWakeConsumerButLossAndRecoveryDo(){
        SharedForegroundObservation first=event(1,1,100,0,"com.game.app",true);
        assertTrue(first.shouldNotify(null,100));
        SharedForegroundObservation heartbeat=event(1,2,5100,0,"com.game.app",true);
        assertFalse(heartbeat.shouldNotify(first,5100));
        assertTrue(event(1,3,5200,0,"com.home.app",true).shouldNotify(heartbeat,5200));
        SharedForegroundObservation lost=event(1,4,5300,-1,"",false);
        assertTrue(lost.shouldNotify(heartbeat,5300));
        assertFalse(event(1,5,5400,-1,"",false).shouldNotify(lost,5400));
        assertTrue(event(1,6,5500,0,"com.game.app",true).shouldNotify(lost,5500));
        assertTrue(event(1,7,17200,0,"com.game.app",true).shouldNotify(heartbeat,17200));
    }
    @Test public void rejectsStaleAndWrongDisplay(){
        SharedForegroundObservation first=event(1,1,100,0,"com.game.app",true);
        assertTrue(first.newerThan(null,100));
        assertTrue(first.fresh(12000));
        assertFalse(first.fresh(12101));
        assertFalse(event(1,1,101,0,"com.game.app",true).newerThan(first,101));
        assertFalse(event(2,2,101,0,"com.game.app",true).newerThan(first,101));
        assertFalse(event(1,2,99,0,"com.game.app",true).newerThan(first,101));
        assertFalse(event(1,2,102,0,"com.game.app",true).newerThan(first,101));
        assertFalse(event(1,2,101,1,"com.game.app",true).valid);
        assertFalse(event(1,2,101,0,"com.android.systemui",true).valid);
        assertTrue(event(1,2,101,-1,"",false).newerThan(first,101));
    }
}
