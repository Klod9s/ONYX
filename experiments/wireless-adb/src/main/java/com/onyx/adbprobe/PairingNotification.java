package com.onyx.adbprobe;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import java.lang.ref.WeakReference;

/** Explicit, process-local notification reply. No code persistence or exported receiver. */
public final class PairingNotification extends BroadcastReceiver {
    static final long SESSION_MS = 120000L;
    private static final String CHANNEL = "wadb_pairing";
    private static final int ID = 310;
    private static final String REPLY = "com.onyx.adbprobe.PAIR_REPLY";
    private static final String CODE = "pair_code";
    private static final String SESSION = "session";
    private static WeakReference<ProbeActivity> owner = new WeakReference<>(null);

    static void show(ProbeActivity activity, String session) {
        NotificationManager manager = activity.getSystemService(NotificationManager.class);
        if (manager == null) throw new IllegalStateException("Notifications unavailable");
        NotificationChannel channel = new NotificationChannel(CHANNEL, "Wireless ADB pairing",
                NotificationManager.IMPORTANCE_HIGH);
        manager.createNotificationChannel(channel);
        if (manager.getNotificationChannel(CHANNEL).getImportance() == NotificationManager.IMPORTANCE_NONE)
            throw new IllegalStateException("Pairing channel disabled");

        Intent reply = new Intent(activity, PairingNotification.class)
                .setAction(REPLY).putExtra(SESSION, session);
        // RemoteInput needs a mutable PendingIntent. Explicit non-exported component,
        // one-shot token and ephemeral session nonce restrict it to the active pairing session.
        PendingIntent pending = PendingIntent.getBroadcast(activity, ID, reply,
                PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_ONE_SHOT);
        RemoteInput input = new RemoteInput.Builder(CODE).setLabel("Six-digit pairing code").build();
        Notification.Action action = new Notification.Action.Builder(
                android.R.drawable.ic_menu_edit, "Enter pairing code", pending)
                .addRemoteInput(input).build();
        Notification notification = new Notification.Builder(activity, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_lock)
                .setContentTitle("ONYX Wireless ADB pairing")
                .setContentText("Open the pairing dialog in Developer options, then enter its code here.")
                .setStyle(new Notification.BigTextStyle().bigText(
                        "Open Wireless debugging > Pair device with pairing code. Keep the dialog open, then enter its six-digit code here."))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setTimeoutAfter(SESSION_MS)
                .setOnlyAlertOnce(true)
                .addAction(action).build();
        owner = new WeakReference<>(activity);
        manager.notify(ID, notification);
    }

    static void clear(ProbeActivity activity) {
        if (owner.get() != activity) return;
        owner.clear();
        NotificationManager manager = activity.getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel(ID);
        Intent reply = new Intent(activity, PairingNotification.class).setAction(REPLY);
        PendingIntent pending = PendingIntent.getBroadcast(activity, ID, reply,
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_ONE_SHOT);
        if (pending != null) pending.cancel();
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (!REPLY.equals(intent.getAction())) return;
        ProbeActivity activity = owner.get();
        if (activity == null) {
            NotificationManager manager = context.getSystemService(NotificationManager.class);
            if (manager != null) manager.cancel(ID);
            return;
        }
        Bundle values = RemoteInput.getResultsFromIntent(intent);
        CharSequence code = values == null ? null : values.getCharSequence(CODE);
        activity.receivePairingInput(intent.getStringExtra(SESSION), code);
    }
}
