package com.onyx.perfmonitor;

/** Bounded hidden calibration demand, driven only by existing active samples. */
final class BatteryCalibrationBurst {
    private static final long INTERVAL_MS=5000, BUDGET_MS=180000;
    private long started=-1,last=-1;
    void reset(){started=last=-1;}
    boolean due(long now,boolean unknown){
        if(!unknown){reset();return false;}
        if(started<0 || now<started){started=now;last=-1;}
        if(now-started>BUDGET_MS)return false;
        if(last>=0 && now-last<INTERVAL_MS)return false;
        last=now;
        return true;
    }
}
