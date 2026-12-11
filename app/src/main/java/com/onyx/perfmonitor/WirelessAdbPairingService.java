package com.onyx.perfmonitor;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import androidx.annotation.RequiresApi;

/** Short, explicitly user-started pairing notification. The existing controller
 * retains ownership of discovery, credentials, nonce and cancellation. */
public final class WirelessAdbPairingService extends Service {
    static final String START = "com.onyx.perfmonitor.WADB_PAIR_START";
    static final String REPLY = "com.onyx.perfmonitor.WADB_PAIR_SERVICE_REPLY";
    private String session;
    private boolean promoted;

    static Intent intent(Context context, String nonce, String action) {
        return new Intent(context, WirelessAdbPairingService.class).setAction(action)
                .setData(Uri.parse("onyx-wadb://pair/" + nonce));
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (Build.VERSION.SDK_INT < 30) {
            stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        String nonce = WirelessAdbPairingReceiver.session(intent);
        String action = intent == null ? null : intent.getAction();
        if (!WirelessAdbPairingReceiver.active(nonce)
                || (!START.equals(action) && !REPLY.equals(action))) {
            // A stale reply must not stop a newer active foreground session.
            if (!WirelessAdbPairingReceiver.active(session)) stopSelfResult(startId);
            return START_NOT_STICKY;
        }
        session = nonce;
        if (!promoted) {
            try {
                promote(nonce);
                promoted = true;
            } catch (RuntimeException denied) {
                // Retain ordinary notification input if this ROM denies FGS.
                WirelessAdbPairingReceiver.useFallback(this, nonce);
                if (REPLY.equals(action)) WirelessAdbPairingReceiver.deliverReply(intent);
                stopSelfResult(startId);
                return START_NOT_STICKY;
            }
        }
        if (REPLY.equals(action)) WirelessAdbPairingReceiver.deliverReply(intent);
        return START_NOT_STICKY;
    }

    @RequiresApi(30)
    private void promote(String nonce) {
        android.app.Notification notification =
                WirelessAdbPairingReceiver.foregroundNotification(this, nonce);
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(WirelessAdbPairingReceiver.ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE);
        else startForeground(WirelessAdbPairingReceiver.ID, notification);
    }

    @Override public void onTimeout(int startId) {
        if (Build.VERSION.SDK_INT >= 30) WirelessAdbPairingReceiver.serviceEnded(session);
        stopSelf();
    }

    @Override public void onDestroy() {
        if (promoted) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            if (Build.VERSION.SDK_INT >= 30) WirelessAdbPairingReceiver.serviceEnded(session);
        }
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
