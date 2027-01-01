package com.onyx.perfmonitor;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

/** Credential-protected settings are available after the first unlock. */
public final class OverlayBootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (Build.VERSION.SDK_INT < 31 || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())
                || FloatingFpsService.isServiceAlive() || !OverlayProfileStore.watchEnabled(context)) return;
        // Boot can be delivered late. Never take ownership from a live session.
        if (FloatingFpsService.openSessionState(context).getBoolean("recording", false)) return;
        // Only re-arm the listener. A window from a previous boot is not a
        // request to show one now, and must never trigger a timed recording.
        context.getSharedPreferences(FloatingFpsService.PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("overlay_enabled", false).putBoolean("overlay_engine_active", false)
                .remove("auto_started").remove("auto_persist").remove(FloatingFpsService.MANUAL_HIDE).apply();
        try {
            context.startForegroundService(new Intent(context, FloatingFpsService.class)
                    .setAction(FloatingFpsService.ACTION_WATCH));
        } catch (IllegalStateException | SecurityException denied) {
            // A restricted device can still re-arm from MainActivity.onResume.
            android.util.Log.w("OnyxOverlay", "Boot watch unavailable", denied);
        }
    }
}
