package com.onyx.perfmonitor;
import org.junit.Test;
import static org.junit.Assert.*;
public class SharedForegroundObservationTest {
    private SharedForegroundObservation event(long generation,long seq,long at,int display,String pkg,boolean valid){
        return new SharedForegroundObservation(generation,seq,at,display,pkg,valid,true,false);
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
