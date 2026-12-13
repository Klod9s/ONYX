package com.onyx.perfmonitor;

import android.content.*;
import android.content.pm.PackageManager;
import android.os.*;
import android.util.Log;
import com.hydra.companion.IForegroundCallback;
import com.hydra.companion.IForegroundSource;

/** Authenticated, event-driven source. Never starts HYDRA or performs foreground queries. */
final class HydraForegroundObserver {
    private static final String HYDRA="com.hydra.kernelmanager";
    private static final String PERMISSION=HYDRA+".permission.READ_FOREGROUND";
    private static final String READY=HYDRA+".FOREGROUND_READY";
    private static final String STOPPED=HYDRA+".FOREGROUND_STOPPED";
    private static final String SERVICE=HYDRA+".profiles.ForegroundBridgeService";
    private final Context context;
    private final Runnable changed;
    private static final long CONNECT_TIMEOUT_MS=3000;
    private final Handler main=new Handler(Looper.getMainLooper());
    private volatile boolean wanted;
    private boolean registered;
    private volatile Link link;
    private volatile SharedForegroundObservation latest;
    // Guarded by this; expires once per unknown burst, not once per callback.
    private long transitionDeadlineMs;
    private Runnable transitionExpiry;
    private long events,invalid,localQueries,agreements,disagreements,allLocalReads;
    private String lastLogged="";
    HydraForegroundObserver(Context context,Runnable changed){
        this.context=context.getApplicationContext();this.changed=changed;
    }
    synchronized SharedForegroundObservation current(){
        SharedForegroundObservation value=latest;
        return wanted&&link!=null&&value!=null&&value.fresh(SystemClock.elapsedRealtime())?value:null;
    }
    // Called under this monitor. A recovered transition must not wake the main thread later.
    private void cancelTransitionExpiry(){
        if(transitionExpiry!=null){main.removeCallbacks(transitionExpiry);transitionExpiry=null;}
    }
    synchronized boolean transitionPending(){
        return wanted&&link!=null&&latest!=null&&latest.transientUnknown
                &&transitionDeadlineMs>SystemClock.elapsedRealtime();
    }
    synchronized void setWanted(boolean next){
        if(wanted==next)return;
        wanted=next;
        if(!next){latest=null;transitionDeadlineMs=0;cancelTransitionExpiry();}
        // A fast off/on can finish before either main-thread message runs.
        // Retire the old subscription even when wanted is already true again.
        Link retiring=next?null:link;
        main.post(()->{
            if(retiring!=null && link==retiring)disconnect();
            reconcile();
        });
    }
    private final BroadcastReceiver ready=new BroadcastReceiver(){
        @Override public void onReceive(Context c,Intent i){
            if(!wanted)return;
            if(STOPPED.equals(i.getAction()))disconnect();
            else if(READY.equals(i.getAction())){
                // A non-auto-create bind made before HYDRA started can be pending
                // without delivering onServiceConnected. READY is a new lifecycle
                // edge, so replace that pending bind instead of ignoring the edge.
                Link pending=link;
                if(pending!=null&&!pending.subscribed)disconnect();
                if(link==null){
                    Log.i("OnyxHydraFG","HYDRA ready; connecting");
                    connect();
                }
            }
        }
    };
    private void reconcile(){
        if(wanted){
            if(!registered){
                try{
                    IntentFilter lifecycle=new IntentFilter(READY);lifecycle.addAction(STOPPED);
                    androidx.core.content.ContextCompat.registerReceiver(context,ready,lifecycle,
                            PERMISSION,null,androidx.core.content.ContextCompat.RECEIVER_EXPORTED);
                    registered=true;
                }catch(RuntimeException e){Log.w("OnyxHydraFG","Ready receiver unavailable",e);}
            }
            connect();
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
            else main.postDelayed(()->{
                if(link==next&&!next.subscribed){disconnect();Log.w("OnyxHydraFG","Subscription deadline expired");}
            },CONNECT_TIMEOUT_MS);
        }catch(RuntimeException e){disconnect();Log.w("OnyxHydraFG","Bridge bind unavailable",e);}
    }
    private void disconnect(){
        Link old;
        synchronized(this){old=link;link=null;latest=null;transitionDeadlineMs=0;cancelTransitionExpiry();}
        if(old==null)return;
        changed.run();
        if(old.bound)try{context.unbindService(old);}catch(RuntimeException ignored){}
        if(old.source!=null)runRpc(()->{try{old.source.unsubscribe(old.callback);}catch(Exception ignored){}});
    }
    // Preserve subscribe/unsubscribe ordering during reconnects. The worker
    // expires when idle. A stalled peer cannot grow an unbounded backlog.
    private final java.util.concurrent.ThreadPoolExecutor rpc=new java.util.concurrent.ThreadPoolExecutor(
            0,1,10,java.util.concurrent.TimeUnit.SECONDS,new java.util.concurrent.ArrayBlockingQueue<>(16),
            r->{Thread t=new Thread(r,"OnyxHydraForegroundRPC");t.setDaemon(true);return t;});
    private void runRpc(Runnable r){
        try{rpc.execute(r);}
        catch(java.util.concurrent.RejectedExecutionException busy){
            // The existing connection deadline retires an unconfirmed binding.
            Log.w("OnyxHydraFG","Bridge queue full; using local foreground detection");
        }
    }
    private final class Link implements ServiceConnection {
        final int uid;
        boolean bound;
        volatile IForegroundSource source;
        volatile boolean subscribed;
        final IForegroundCallback callback=new IForegroundCallback.Stub(){
            @Override public void onObservation(long generation,long sequence,long at,int display,String pkg,
                    boolean valid,boolean interactive,boolean locked){
                if(Binder.getCallingUid()!=uid||link!=Link.this||!wanted)return;
                SharedForegroundObservation next=new SharedForegroundObservation(generation,sequence,at,display,pkg,valid,interactive,locked);
                boolean notify;
                synchronized(HydraForegroundObserver.this){
                    long now=SystemClock.elapsedRealtime();
                    if(link!=Link.this||!wanted||!next.newerThan(latest,now))return;
                    SharedForegroundObservation previous=latest;
                    long priorDeadline=transitionDeadlineMs;
                    transitionDeadlineMs=next.transitionDeadline(previous,priorDeadline,now);
                    latest=next;events++;if(!next.valid)invalid++;
                    notify=next.shouldNotify(previous,now)||(priorDeadline!=0&&transitionDeadlineMs==0);
                    if(transitionDeadlineMs==0)cancelTransitionExpiry();
                    if(transitionDeadlineMs>now){
                        notify=false;
                        if(priorDeadline==0){
                            final long deadline=transitionDeadlineMs;
                            transitionExpiry=new Runnable(){
                                @Override public void run(){
                                    synchronized(HydraForegroundObserver.this){
                                        if(transitionExpiry!=this||link!=Link.this||!wanted
                                                ||transitionDeadlineMs!=deadline
                                                ||latest==null||!latest.transientUnknown)return;
                                        transitionExpiry=null;
                                    }
                                    // Force fallback even if no further event arrives.
                                    changed.run();
                                }
                            };
                            main.postDelayed(transitionExpiry,deadline-now);
                        }
                    }
                    String state=next.valid?"valid "+next.pkg:"invalid";
                    if(!state.equals(lastLogged)){
                        lastLogged=state;
                        Log.i("OnyxHydraFG","Observation "+state+" display="+display+" sequence="+sequence+" events="+events);
                    }
                }
                if(notify)changed.run();
            }
        };
        Link(int uid){this.uid=uid;}
        @Override public void onServiceConnected(ComponentName name,IBinder binder){
            if(link!=this||!wanted)return;
            final IForegroundSource remote=IForegroundSource.Stub.asInterface(binder);source=remote;
            runRpc(()->{
                try{
                    if(link!=this||!wanted)return;
                    if(remote.protocolVersion()!=1)throw new IllegalStateException("Protocol mismatch");
                    if(link!=this||!wanted)return;
                    remote.subscribe(callback);
                    if(link!=this||!wanted)remote.unsubscribe(callback);
                    else {subscribed=true;Log.i("OnyxHydraFG","Authenticated HYDRA protocol v1");}
                }catch(Exception e){main.post(()->{if(link==this)disconnect();});Log.w("OnyxHydraFG","Subscribe failed",e);}
            });
        }
        private void lost(boolean retry){if(link==this){
            disconnect();Log.i("OnyxHydraFG","Publisher disconnected");
            // One event-driven rebind attempt, never a repeating reconnect loop.
            if(retry)main.postDelayed(()->{if(wanted&&link==null)connect();},500);
        }}
        @Override public void onServiceDisconnected(ComponentName name){lost(true);}
        @Override public void onBindingDied(ComponentName name){lost(true);}
        @Override public void onNullBinding(ComponentName name){lost(false);}
    }
    synchronized long localQueryCount(){return allLocalReads;}
    synchronized void localRead(String pkg,int scope){
        allLocalReads++;
        if(!wanted||link==null)return;
        localQueries++;
        SharedForegroundObservation observed=latest;
        if(observed==null||!observed.fresh(SystemClock.elapsedRealtime())||scope>0)return;
        if(observed.pkg.equals(pkg))agreements++;
        else disagreements++;
    }
}
