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
    static final int ID = 310;
    private static final String CHANNEL = "onyx_wadb_pairing";
    // Retired channel from the two-notification pairing implementation.
    private static final String LEGACY_WAIT_CHANNEL = "onyx_wadb_pairing_wait";
    private static final String LEGACY_WAIT_TAG = "waiting";
    private static final String ACTION = "com.onyx.perfmonitor.WADB_PAIR_REPLY";
    private static final String CODE = "pair_code";
    private static WeakReference<WirelessAdbSetupController> owner = new WeakReference<>(null);
    // All state is accessed on the main thread, including Service callbacks.
    private static String activeNonce;
    private static long deadline;
    private static boolean detected, working, fallback;

    static boolean active(String nonce) {
        return nonce != null && nonce.equals(activeNonce) && owner.get() != null;
    }

    static String session(Intent intent) {
        return intent == null || intent.getData() == null ? null : intent.getData().getLastPathSegment();
    }

    static boolean isFallback() { return fallback; }
    static boolean isWorking() { return working; }

    @RequiresApi(30)
    static Notification foregroundNotification(Context context, String nonce) {
        long left = Math.max(1, deadline - android.os.SystemClock.elapsedRealtime());
        return working ? new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_onyx_notification)
                .setContentTitle("Pairing with Wireless ADB")
                .setContentText("Verifying pairing code…")
                .setVisibility(Notification.VISIBILITY_PRIVATE).setOnlyAlertOnce(true).build()
                : build(context, nonce, detected, left);
    }

    @RequiresApi(30)
    static void useFallback(Context context, String nonce) {
        if (!active(nonce)) return;
        fallback = true;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(ID, foregroundNotification(context, nonce));
    }

    @RequiresApi(30)
    static void serviceEnded(String nonce) {
        if (!active(nonce)) return;
        WirelessAdbSetupController controller = owner.get();
        if (controller != null) controller.pairingServiceEnded(nonce);
    }

    @RequiresApi(30)
    static void deliverReply(Intent intent) {
        String nonce = session(intent);
        if (!active(nonce) || working) return;
        WirelessAdbSetupController controller = owner.get();
        if (controller == null) return;
        Bundle values = RemoteInput.getResultsFromIntent(intent);
        CharSequence code = values == null ? null : values.getCharSequence(CODE);
        controller.receivePairingInput(nonce, code);
    }

    @RequiresApi(30)
    static void beginHandshake(Context context, WirelessAdbSetupController controller, String nonce) {
        if (!active(nonce) || owner.get() != controller) return;
        working = true;
        cancelInput(context, nonce);
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.notify(ID, foregroundNotification(context, nonce));
    }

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
        // Request silent heads-up alerts for new installations, as Shizuku does.
        // Android retains existing channel settings; never reset user choices.
        NotificationChannel pairing = new NotificationChannel(CHANNEL,
                "Wireless ADB pairing", NotificationManager.IMPORTANCE_HIGH);
        pairing.setSound(null, null);
        pairing.setShowBadge(false);
        pairing.setAllowBubbles(false);
        pairing.setDescription("Shows the pairing-code entry prompt when the local Wireless ADB pairing service is detected.");
        manager.createNotificationChannel(pairing);
        if (manager.getNotificationChannel(CHANNEL).getImportance() == NotificationManager.IMPORTANCE_NONE)
            throw new IllegalStateException("Pairing channel disabled");
        // Use one high-importance channel and one notification ID, including
        // the waiting state. Update it in place when discovery succeeds.
        // Never recreate the active channel to override user alert preferences.
        manager.cancel(LEGACY_WAIT_TAG, ID);
        manager.deleteNotificationChannel(LEGACY_WAIT_CHANNEL);
        owner = new WeakReference<>(controller);
        activeNonce = nonce;
        deadline = android.os.SystemClock.elapsedRealtime() + SESSION_MS;
        detected = working = fallback = false;
        try {
            context.startForegroundService(WirelessAdbPairingService.intent(context, nonce,
                    WirelessAdbPairingService.START));
        } catch (RuntimeException unavailable) {
            // Some ROMs reject foreground starts. Preserve the manual reply flow.
            useFallback(context, nonce);
        }
    }

    @RequiresApi(30)
    static void pairingAvailable(Context context, WirelessAdbSetupController controller,
                                 String nonce, long remainingMs) {
        if (owner.get() != controller || !active(nonce) || working || remainingMs <= 0) return;
        detected = true;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return;
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        if (channel == null || channel.getImportance() == NotificationManager.IMPORTANCE_NONE) return;
        manager.notify(ID, build(context, nonce, true, remainingMs));
    }

    @RequiresApi(30)
    private static Notification build(Context context, String nonce, boolean detected, long remainingMs) {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_ONE_SHOT;
        PendingIntent pending = fallback ? PendingIntent.getBroadcast(context, ID, reply(context, nonce), flags)
                : PendingIntent.getForegroundService(context, ID,
                        WirelessAdbPairingService.intent(context, nonce, WirelessAdbPairingService.REPLY), flags);
        RemoteInput input = new RemoteInput.Builder(CODE).setLabel("Six-digit pairing code").build();
        Notification.Action.Builder action = new Notification.Action.Builder(
                android.R.drawable.ic_menu_edit, "Enter pairing code", pending).addRemoteInput(input);
        if (android.os.Build.VERSION.SDK_INT >= 31) action.setAuthenticationRequired(true);
        return new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_onyx_notification)
                .setContentTitle(detected ? "Pairing code ready" : "ONYX Wireless ADB pairing")
                .setContentText(detected ? "Enter the six-digit code from Android's pairing dialog."
                        : "Open Wireless debugging and choose Pair device with pairing code.")
                .setStyle(new Notification.BigTextStyle().bigText(
                        "Wireless debugging > Pair device with pairing code. Keep that dialog open, pull down notifications and enter only the six-digit code."))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setTimeoutAfter(remainingMs)
                .setOnlyAlertOnce(false)
                .addAction(action.build()).build();
    }

    private static void cancelInput(Context context, String nonce) {
        int flags = PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_MUTABLE | PendingIntent.FLAG_ONE_SHOT;
        PendingIntent pending = PendingIntent.getBroadcast(context, ID, reply(context, nonce), flags);
        if (pending != null) pending.cancel();
        PendingIntent service = PendingIntent.getForegroundService(context, ID,
                WirelessAdbPairingService.intent(context, nonce, WirelessAdbPairingService.REPLY), flags);
        if (service != null) service.cancel();
    }

    @RequiresApi(30)
    static void clear(Context context, WirelessAdbSetupController controller, String nonce) {
        cancelInput(context, nonce);
        if (owner.get() != controller || !active(nonce)) return;
        owner.clear();
        activeNonce = null;
        detected = working = fallback = false;
        context.stopService(new Intent(context, WirelessAdbPairingService.class));
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) {
            manager.cancel(ID);
            manager.cancel(LEGACY_WAIT_TAG, ID);
        }
    }

    @Override public void onReceive(Context context, Intent intent) {
        if (android.os.Build.VERSION.SDK_INT < 30 || !ACTION.equals(intent.getAction())) return;
        if (fallback) deliverReply(intent);
    }
}
