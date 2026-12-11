package com.onyx.perfmonitor;
import org.junit.Test;
import static org.junit.Assert.*;
public class StartupBatteryCalibrationTest {
    @Test public void recentLiveEvidenceSuppressesSetupProbe(){
        assertFalse(BatteryCurrent.recent(-1,5000));
        assertTrue(BatteryCurrent.recent(1000,1000));
        assertTrue(BatteryCurrent.recent(1000,4999));
        assertFalse(BatteryCurrent.recent(1000,5000));
        assertFalse(BatteryCurrent.recent(1000,999));
    }
}
