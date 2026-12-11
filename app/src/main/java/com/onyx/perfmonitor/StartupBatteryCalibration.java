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
    private static final long INTERVAL_MS=5000;
    private final Context context;
    private final BatteryCurrent current;
    private final Supplier<IOnyxUserService> shizuku;
    private final ScheduledThreadPoolExecutor worker = new ScheduledThreadPoolExecutor(1,r->{
        Thread t=new Thread(r,"OnyxBatterySetup");t.setDaemon(true);return t;
    });
    private final Runnable accessListener=this::start;
    private ScheduledFuture<?> future;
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
        future=worker.scheduleWithFixedDelay(this::tick,0,INTERVAL_MS,TimeUnit.MILLISECONDS);
    }
    private synchronized void park(){
        if(future!=null)future.cancel(false);
        future=null;
    }
    synchronized void close(){
        closed=true;
        HardwareProfileEvents.CALIBRATION_ACCESS.remove(accessListener);
        park();
        worker.shutdownNow();
    }
    private void tick(){
        if(closed)return;
        try{
            runProbe();
        }catch(RuntimeException | LinkageError unavailable){
            // Setup calibration must not crash the application or keep trying
            // a permanently failing framework call indefinitely.
            if(++apiFailures>=3)park();
        }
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
        }
        if((!apiNeeded || apiFailures>=3) && (!sysfsNeeded || "ANDROID".equals(mode) || sysfsFailures>=3)){
            // Access-ready events and Activity resume will restart unresolved sources.
            park();return;
        }
        long now=SystemClock.elapsedRealtime();
        boolean api=apiNeeded && apiFailures<3 && !current.recentApiObservation(now);
        boolean sysfs=sysfsNeeded && sysfsFailures<3 && !"ANDROID".equals(mode)
                && !current.recentSysfsObservation(now);
        if(!api && !sysfs)return;
        Intent battery=context.registerReceiver(null,new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        if(battery==null)return;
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
            long raw=Long.MIN_VALUE;
            try{if(manager!=null)raw=manager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW);}
            catch(RuntimeException ignored){}
            if(BatteryReadPolicy.validCurrent(raw)){
                apiFailures=0;
                if(!closed)current.learnStartupApi(raw,unplugged,flow,SystemClock.elapsedRealtime(),counter);
            }else apiFailures++;
        }
        if(sysfs && !closed && !current.recentSysfsObservation(SystemClock.elapsedRealtime())){
            long raw=readSysfs(mode,service,channel);
            if(BatteryReadPolicy.validCurrent(raw)){
                sysfsFailures=0;
                if(!closed)current.learnStartupSysfs(raw,unplugged,flow,SystemClock.elapsedRealtime(),counter);
            }else sysfsFailures++;
        }
        if(current.apiUnitConfirmed() && current.sysfsUnitConfirmed())park();
    }
    private long readSysfs(String mode,IOnyxUserService service,WirelessAdbHelperChannel channel){
        PathReader reader="ROOT".equals(mode)?new RootPathReader():
                "SHIZUKU".equals(mode)?new ShizukuPathReader(service):null;
        try{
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
        }finally{if(reader!=null)reader.close();}
    }
}
