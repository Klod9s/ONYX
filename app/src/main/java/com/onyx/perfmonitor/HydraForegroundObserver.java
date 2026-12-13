package com.onyx.perfmonitor;

import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.util.Log;
import com.hydra.companion.IForegroundCallback;
import com.hydra.companion.IForegroundSource;

/** Observation only: never starts HYDRA or suppresses local detection. */
final class HydraForegroundObserver {
    private static final String HYDRA="com.hydra.kernelmanager";
    private static final String PERMISSION=HYDRA+".permission.READ_FOREGROUND";
    private static final String READY=HYDRA+".FOREGROUND_READY";
    private static final String SERVICE=HYDRA+".profiles.ForegroundBridgeService";
    private final Context context;
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile boolean wanted;
    private boolean registered;
    private volatile Link link;
    private volatile SharedForegroundObservation latest;
    private long events,invalid,localQueries,agreements,disagreements;
    private String lastLogged="";
    HydraForegroundObserver(Context context){this.context=context.getApplicationContext();}
    synchronized void setWanted(boolean next){
        if(wanted==next)return;
        wanted=next;main.post(this::reconcile);
    }
    private final BroadcastReceiver ready=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            if(wanted&&READY.equals(i.getAction())&&link==null)connect();
        }
    };
    private void reconcile(){
        if(wanted){
            if(!registered){
                try{
                    androidx.core.content.ContextCompat.registerReceiver(context,ready,new IntentFilter(READY),
                            PERMISSION,null,androidx.core.content.ContextCompat.RECEIVER_EXPORTED);
                    registered=true;
                }catch(RuntimeException e){Log.w("OnyxHydraFG","Ready receiver unavailable",e);}
                connect();
            }
        }else{
            disconnect();
            if(registered){context.unregisterReceiver(ready);registered=false;}
            synchronized(this){
                if(events!=0||localQueries!=0)Log.i("OnyxHydraFG","Observation ended events="+events
                        +" invalid="+invalid+" localQueries="+localQueries+" matches="+agreements+" mismatches="+disagreements);
                events=invalid=localQueries=agreements=disagreements=0;lastLogged="";
            }
        }
    }
    private void connect(){
        if(!wanted||link!=null)return;
        try{
            if(!CompanionTrust.trusted(context,HYDRA)||context.checkSelfPermission(PERMISSION)!=PackageManager.PERMISSION_GRANTED)
                return;
            Intent intent=new Intent().setComponent(new ComponentName(HYDRA,SERVICE));
            android.content.pm.ResolveInfo resolved=context.getPackageManager().resolveService(intent,0);
            if(resolved==null||resolved.serviceInfo==null||!HYDRA.equals(resolved.serviceInfo.packageName)
                    ||!SERVICE.equals(resolved.serviceInfo.name)||!PERMISSION.equals(resolved.serviceInfo.permission)
                    ||!resolved.serviceInfo.exported)return;
            Link next=new Link(resolved.serviceInfo.applicationInfo.uid);link=next;
            // No BIND_AUTO_CREATE: the source must already be running.
            next.bound=context.bindService(intent,next,Context.BIND_WAIVE_PRIORITY);
            if(!next.bound){link=null;latest=null;try{context.unbindService(next);}catch(RuntimeException ignored){}}
        }catch(RuntimeException e){disconnect();Log.w("OnyxHydraFG","Bridge bind unavailable",e);}
    }
    private void disconnect(){
        Link old=link;link=null;latest=null;
        if(old==null)return;
        if(old.bound)try{context.unbindService(old);}catch(RuntimeException ignored){}
        if(old.source!=null)runRpc(()->{try{old.source.unsubscribe(old.callback);}catch(Exception ignored){}});
    }
    private static void runRpc(Runnable r){
        Thread worker=new Thread(r,"OnyxHydraForegroundRPC");worker.setDaemon(true);worker.start();
    }
    private final class Link implements ServiceConnection {
        final int uid;
        boolean bound;
        volatile IForegroundSource source;
        final IForegroundCallback callback=new IForegroundCallback.Stub(){
            @Override public void onObservation(long generation,long sequence,long at,int display,String pkg,
                    boolean valid,boolean interactive,boolean locked){
                if(Binder.getCallingUid()!=uid||link!=Link.this||!wanted)return;
                SharedForegroundObservation next=new SharedForegroundObservation(generation,sequence,at,display,pkg,valid,interactive,locked);
                synchronized(HydraForegroundObserver.this){
                    if(link!=Link.this||!wanted||!next.newerThan(latest,SystemClock.elapsedRealtime()))return;
                    latest=next;events++;if(!next.valid)invalid++;
                    String state=next.valid?"valid "+next.pkg:"invalid";
                    if(!state.equals(lastLogged)){
                        lastLogged=state;
                        Log.i("OnyxHydraFG","Shadow "+state+" display="+display+" sequence="+sequence+" events="+events);
                    }
                }
            }
        };
        Link(int uid){this.uid=uid;}
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            if(link!=this||!wanted)return;
            final IForegroundSource remote=IForegroundSource.Stub.asInterface(binder);source=remote;
            runRpc(()->{
                try{
                    if(remote.protocolVersion()!=1)throw new IllegalStateException("Protocol mismatch");
                    if(link!=this||!wanted)return;
                    remote.subscribe(callback);
                    if(link!=this||!wanted)remote.unsubscribe(callback);
                    else Log.i("OnyxHydraFG","Authenticated HYDRA protocol v1; observing only");
                }catch(Exception e){main.post(()->{if(link==this)disconnect();});Log.w("OnyxHydraFG","Subscribe failed",e);}
            });
        }
        private void lost(){if(link==this){disconnect();Log.i("OnyxHydraFG","Publisher disconnected; local detection unchanged");}}
        @Override public void onServiceDisconnected(ComponentName name){lost();}
        @Override public void onBindingDied(ComponentName name){lost();}
        @Override public void onNullBinding(ComponentName name){lost();}
    }
    synchronized void localRead(String pkg,int scope){
        if(!wanted||link==null)return;
        localQueries++;
        SharedForegroundObservation observed=latest;
        if(observed==null||!observed.fresh(SystemClock.elapsedRealtime())||scope!=0)return;
        if(observed.pkg.equals(pkg))agreements++;
        else disagreements++;
    }
}
