package com.onyx.perfmonitor;

import android.content.Context;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import java.util.UUID;
import java.util.concurrent.*;

/** Two best-effort lifecycle signals. Never wait for root or Binder on the sampling thread. */
final class HydraRecording {
    private static final String PEER="com.hydra.kernelmanager";
    private static final String AUTHORITY=PEER+".advisor";
    private static final ExecutorService events=new ThreadPoolExecutor(0,1,15,TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(8),r->new Thread(r,"OnyxRecordingEvents"),new ThreadPoolExecutor.DiscardPolicy());
    private final Context app;
    private final String id=UUID.randomUUID().toString();

    HydraRecording(Context context){
        app=context.getApplicationContext();
        signal("start");
    }
    String metadata(){return "Meta HYDRA recording,"+id+"\n";}
    void finish(){signal("stop");}
    private void signal(String event){
        long time=SystemClock.elapsedRealtime();
        events.execute(()->{
            try{
                ProviderInfo peer=app.getPackageManager().resolveContentProvider(AUTHORITY,0);
                if(peer==null||!PEER.equals(peer.packageName)||!CompanionTrust.trusted(app,PEER))return;
                Bundle data=new Bundle();
                data.putLong("elapsed",time);
                app.getContentResolver().call(Uri.parse("content://"+AUTHORITY),event,id,data);
            }catch(RuntimeException ignored){ /* Optional companion may be absent or updating. */ }
        });
    }
}
