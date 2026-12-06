package com.onyx.adbprobe;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/** Short-lived foreground process importance for the explicit FPS test only. */
public final class FpsProbeService extends Service {
    static final String SESSION = "fps_session";
    private static final String CHANNEL = "wadb_fps_test";
    private static final int ID = 311;
    private static volatile String readySession;
    private String activeSession;

    static boolean isReady(String session) {
        return session != null && session.equals(readySession);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String session = intent == null ? null : intent.getStringExtra(SESSION);
        if (session == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                "Wireless ADB FPS test", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, ID,
                new Intent(this, ProbeActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification notice = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setContentTitle("ONYX FPS test running")
                .setContentText("Switch to your game. Return when this notification disappears.")
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE);
            } else {
                startForeground(ID, notice);
            }
            activeSession = session;
            readySession = session;
        } catch (RuntimeException failure) {
            stopSelf(startId);
        }
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onTimeout(int startId) {
        stopSelf(startId);
    }

    @Override public void onDestroy() {
        if (activeSession != null && activeSession.equals(readySession)) readySession = null;
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
