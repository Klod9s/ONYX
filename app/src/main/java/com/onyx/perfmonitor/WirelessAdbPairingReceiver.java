package com.onyx.perfmonitor;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import androidx.annotation.RequiresApi;
import java.lang.ref.WeakReference;

/** Notification input is scoped to one explicit, short-lived pairing session. */
// Android may instantiate a manifest receiver on API 26+. Keep the class
// itself compatible; only the explicitly invoked WADB operations require 30.
public final class WirelessAdbPairingReceiver extends BroadcastReceiver {
    static final long SESSION_MS = 120000L;
    private static final int ID = 310;
    private static final String CHANNEL = "onyx_wadb_pairing";
    private static final String ACTION = "com.onyx.perfmonitor.WADB_PAIR_REPLY";
    private static final String CODE = "pair_code";
    private static WeakReference<WirelessAdbSetupController> owner = new WeakReference<>(null);

    private static Intent reply(Context context, String nonce) {
        return new Intent(context, WirelessAdbPairingReceiver.class)
                .setAction(ACTION)
                .setData(Uri.parse("onyx-wadb://pair/" + nonce));
    }

    @RequiresApi(30)
    static void show(Context context, WirelessAdbSetupController controller, String nonce) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled())
            throw new IllegalStateException("Notifications disabled");
        manager.createNotificationChannel(new NotificationChannel(CHANNEL,
                "Wireless ADB pairing", NotificationManager.IMPORTANCE_HIGH));
        if (manager.getNotificationChannel(CHANNEL).getImportance() == NotificationManager.IMPORTANCE_NONE)
            throw new IllegalStateException("Pairing channel disabled");
        PendingIntent pending = PendingIntent.getBroadcast(context, ID, reply(context, nonce),
                PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_ONE_SHOT);
        RemoteInput input = new RemoteInput.Builder(CODE).setLabel("Six-digit pairing code").build();
        Notification.Action.Builder action = new Notification.Action.Builder(
                android.R.drawable.ic_menu_edit, "Enter pairing code", pending).addRemoteInput(input);
        if (android.os.Build.VERSION.SDK_INT >= 31) action.setAuthenticationRequired(true);
        Notification notice = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentTitle("ONYX Wireless ADB pairing")
                .setContentText("Keep the Android pairing dialog open and enter its six-digit code here.")
                .setStyle(new Notification.BigTextStyle().bigText(
                        "Wireless debugging > Pair device with pairing code. Keep that dialog open, pull down notifications and enter only the six-digit code."))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setTimeoutAfter(SESSION_MS)
                .setOnlyAlertOnce(true)
                .addAction(action.build()).build();
        owner = new WeakReference<>(controller);
        manager.notify(ID, notice);
    }

    @RequiresApi(30)
    static void clear(Context context, WirelessAdbSetupController controller, String nonce) {
        PendingIntent pending = PendingIntent.getBroadcast(context, ID, reply(context, nonce),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_ONE_SHOT);
        if (pending != null) pending.cancel();
        if (owner.get() != controller) return;
        owner.clear();
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel(ID);
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (android.os.Build.VERSION.SDK_INT < 30 || !ACTION.equals(intent.getAction())) return;
        WirelessAdbSetupController controller = owner.get();
        if (controller == null || intent.getData() == null) return;
        Bundle values = RemoteInput.getResultsFromIntent(intent);
        CharSequence code = values == null ? null : values.getCharSequence(CODE);
        controller.receivePairingInput(intent.getData().getLastPathSegment(), code);
    }
}
