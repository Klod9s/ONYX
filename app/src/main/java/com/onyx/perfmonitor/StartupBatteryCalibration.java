package com.onyx.perfmonitor;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;
import android.os.SystemClock;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/** Activity-lifetime, battery-only calibration. No service, wake lock or
 * monitoring ownership changes. Pausing the Activity does not cancel setup. */
final class StartupBatteryCalibration {
    private static final long FAST_MS=500, SLOW_MS=5000, FAST_WINDOW_MS=11000, BUDGET_MS=180000;
    private long apiStart=-1,sysfsStart=-1,apiLast=-1,sysfsLast=-1;
    private PathReader retainedReader;
    private IOnyxUserService retainedService;
    private String readerMode="";
    private final Context context;
    private final BatteryCurrent current;
    private final Supplier<IOnyxUserService> shizuku;
    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1,r->{
        Thread t=new Thread(r,"OnyxBatterySetup");t.setDaemon(true);return t;
    });
    private final Runnable accessListener=this::start;
    private ScheduledFuture<?> future;
    private long runId;
    private volatile boolean closed;
    private int apiFailures,sysfsFailures;
    private String lastMode="";
    private String preferredPath="";
    StartupBatteryCalibration(Context context,Supplier<IOnyxUserService> shizuku){
        this.context=context.getApplicationContext();
        this.current=BatteryCurrent.shared(this.context);
        this.shizuku=shizuku;
        worker.setRemoveOnCancelPolicy(true);
        worker.setKeepAliveTime(1,TimeUnit.SECONDS);
        worker.allowCoreThreadTimeOut(true);
        HardwareProfileEvents.CALIBRATION_ACCESS.set(accessListener);
    }
    synchronized void start(){
        if(closed || future!=null && !future.isDone())return;
        if(current.apiUnitConfirmed() && current.sysfsUnitConfirmed())return;
        apiFailures=sysfsFailures=0;
        lastMode=preferredPath="";
        apiStart=sysfsStart=apiLast=sysfsLast=-1;
        final long id=++runId;
        future=worker.schedule(()->tick(id),0,TimeUnit.MILLISECONDS);
    }
    private synchronized void park(){
        runId++;
        if(future!=null)future.cancel(false);
        future=null;
        closeReader();
    }
    synchronized void close(){
        closed=true;
        runId++;
        HardwareProfileEvents.CALIBRATION_ACCESS.remove(accessListener);
        if(future!=null)future.cancel(false);
        future=null;
        // Reader cleanup runs on the worker, never blocks Activity destruction.
        worker.execute(this::closeReader);
        worker.shutdown();
    }
    private void tick(long id){
        if(closed)return;
        try{
            runProbe();
        }catch(RuntimeException | LinkageError unavailable){
            // Setup calibration must not crash the application or keep trying
            // a permanently failing framework call indefinitely.
            if(++apiFailures>=3)park();
        } finally {
            synchronized(this) {
                if(!closed && id==runId && future!=null && !future.isCancelled()) {
                    long now=SystemClock.elapsedRealtime();
                    boolean fast=(!current.apiUnitConfirmed() && apiStart>=0 && now-apiStart<FAST_WINDOW_MS)
                            || (!current.sysfsUnitConfirmed() && sysfsStart>=0 && now-sysfsStart<FAST_WINDOW_MS);
                    future=worker.schedule(()->tick(id),fast?FAST_MS:SLOW_MS,TimeUnit.MILLISECONDS);
                }
            }
        }
    }

    private static boolean due(long now,long started,long last) {
        return now-started<=BUDGET_MS && (last<0 || now-last >=
                (now-started<=FAST_WINDOW_MS ? FAST_MS : SLOW_MS));
    }

    private void closeReader(){
        if(retainedReader!=null)retainedReader.close();
        retainedReader=null;retainedService=null;readerMode="";
    }
    private void runProbe(){
        boolean apiNeeded=!current.apiUnitConfirmed();
        boolean sysfsNeeded=!current.sysfsUnitConfirmed();
        if(!apiNeeded && !sysfsNeeded){park();return;}
        final IOnyxUserService service=shizuku.get();
        final WirelessAdbHelperChannel channel=Build.VERSION.SDK_INT>=30
                ? WirelessAdbBackend.scanChannel(context):null;
        String mode=channel!=null?"WADB":
                Build.VERSION.SDK_INT>=30 && WirelessAdbBackend.selectedForDisplay(context)?"ANDROID":
                MonitoringEngine.calibrationRootReady()?"ROOT":
                service!=null && service.asBinder().pingBinder()?"SHIZUKU":"ANDROID";
        if(!mode.equals(lastMode)){
            sysfsFailures=0;preferredPath="";lastMode=mode;
            sysfsStart=sysfsLast=-1;
            closeReader();
        }
        long now=SystemClock.elapsedRealtime();
        if(apiNeeded && apiStart<0)apiStart=now;
        if(sysfsNeeded && !"ANDROID".equals(mode) && sysfsStart<0)sysfsStart=now;
        if(!sysfsNeeded || sysfsFailures>=3 || sysfsStart>=0 && now-sysfsStart>BUDGET_MS)closeReader();
        if((!apiNeeded || apiFailures>=3 || now-apiStart>BUDGET_MS)
                && (!sysfsNeeded || "ANDROID".equals(mode) || sysfsFailures>=3
                        || now-sysfsStart>BUDGET_MS)){
            // Access-ready events and Activity resume will restart unresolved sources.
            park();return;
        }
        boolean api=apiNeeded && apiFailures<3 && due(now,apiStart,apiLast)
                && !current.recentApiObservation(now);
        boolean sysfs=sysfsNeeded && sysfsFailures<3 && !"ANDROID".equals(mode)
                && due(now,sysfsStart,sysfsLast) && !current.recentSysfsObservation(now);
        if(!api && !sysfs)return;
        Intent battery=context.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if(battery==null)return;
        double volts=battery.getIntExtra(BatteryManager.EXTRA_VOLTAGE,-1)/1000.0;
        int status=battery.getIntExtra(BatteryManager.EXTRA_STATUS,-1);
        boolean unplugged=battery.getIntExtra(BatteryManager.EXTRA_PLUGGED,-1)==0;
        int flow=unplugged && status==BatteryManager.BATTERY_STATUS_DISCHARGING?-1:
                !unplugged && status==BatteryManager.BATTERY_STATUS_CHARGING?1:0;
        BatteryManager manager=(BatteryManager)context.getSystemService(Context.BATTERY_SERVICE);
        java.util.function.LongSupplier counter=()->{
            try{return manager==null?Long.MIN_VALUE:manager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER);}
            catch(RuntimeException denied){return Long.MIN_VALUE;}
        };
        if(api){
            apiLast=now;
            long raw=Long.MIN_VALUE;
            try{if(manager!=null)raw=manager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);}
            catch(RuntimeException ignored){}
            if(BatteryReadPolicy.validCurrent(raw)){
                apiFailures=0;
                if(!closed)current.learnStartupApi(raw,unplugged,flow,SystemClock.elapsedRealtime(),volts,counter);
            }else apiFailures++;
        }
        if(sysfs && !closed && !current.recentSysfsObservation(SystemClock.elapsedRealtime())){
            sysfsLast=now;
            long raw=readSysfs(mode,service,channel);
            if(BatteryReadPolicy.validCurrent(raw)){
                sysfsFailures=0;
                if(!closed)current.learnStartupSysfs(raw,unplugged,flow,SystemClock.elapsedRealtime(),volts,counter);
            }else sysfsFailures++;
        }
        if(current.sysfsUnitConfirmed())closeReader();
        if(current.apiUnitConfirmed() && current.sysfsUnitConfirmed())park();
    }
    private long readSysfs(String mode,IOnyxUserService service,WirelessAdbHelperChannel channel){
        if(!mode.equals(readerMode) || ("SHIZUKU".equals(mode) && retainedService!=service)){
            closeReader();
            retainedReader="ROOT".equals(mode)?new RootPathReader():
                    "SHIZUKU".equals(mode)?new ShizukuPathReader(service):null;
            retainedService=service;readerMode=mode;
        }
        PathReader reader=retainedReader;
        {
            HardwarePathProfile profile=HardwarePathProfileManager.get(context).active(mode);
            LinkedHashSet<String> paths=new LinkedHashSet<>();
            if(profile!=null){
                for(HardwarePathProfile.Entry entry:profile.entries(HardwarePathProfile.POWER_CURRENT))
                    paths.add(entry.path);
            }else{
                paths.add(BatteryReadPolicy.BATTERY+"/current_now");
                paths.add(BatteryReadPolicy.BMS+"/current_now");
                java.util.Collections.addAll(paths,BatteryReadPolicy.EXTRA_CURRENT);
            }
            List<String> ordered=new ArrayList<>();
            if(paths.contains(preferredPath))ordered.add(preferredPath);
            for(String path:paths)if(!path.equals(preferredPath))ordered.add(path);
            int attempts=0;
            long zero=Long.MIN_VALUE;
            for(String path:ordered){
                if(closed || ++attempts>12 || !ProbePaths.isSafe(path))break;
                PathReader.Result result;
                if(reader!=null)result=reader.read(path);
                else if(Build.VERSION.SDK_INT>=30 && channel!=null){
                    try{result=ShizukuPathReader.parseReply(WirelessAdbBackend.scanRead(context,channel,"WR\t"+path));}
                    catch(Exception unavailable){break;}
                }else break;
                if(result.ok()){
                    try{
                        long raw=Long.parseLong(BatteryReadPolicy.candidateValue(path,result.text,0).trim());
                        if(BatteryReadPolicy.validCurrent(raw)){
                            if(raw!=0){preferredPath=path;return raw;}
                            zero=0;
                        }
                    }catch(NumberFormatException ignored){}
                }
                if(reader!=null && reader.isBroken())break;
            }
            return zero;
        }
    }
}
