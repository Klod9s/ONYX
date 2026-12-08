package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.provider.Settings;

/** Opt-in startup and active sampling recovery only. Never writes USB debugging or other settings. */
@androidx.annotation.RequiresApi(30)
final class WadbAutoBootstrap {
    static final String PERMISSION = "android.permission.WRITE_SECURE_SETTINGS";
    static final String CHOICE = "auto_wireless_start";
    private static final String PENDING = "auto_wireless_grant_pending";

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(WirelessAdbBackend.PREFS, Context.MODE_PRIVATE);
    }

    static boolean enabled(Context c) { return prefs(c).getBoolean(CHOICE, false); }
    static boolean choiceMade(Context c) { return prefs(c).contains(CHOICE); }
    static boolean granted(Context c) {
        return c.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED;
    }

    static synchronized void choose(Context c, boolean enabled) {
        prefs(c).edit().putBoolean(CHOICE, enabled)
                .putBoolean(PENDING, enabled && !granted(c)).apply();
    }

    /** One attempt per explicit opt-in, only after authenticated shell connection. */
    static synchronized boolean claimGrant(Context c) {
        SharedPreferences p = prefs(c);
        if (!enabled(c) || !p.getBoolean(PENDING, false)) return false;
        if (!p.edit().remove(PENDING).commit()) return false;
        return !granted(c);
    }

    static boolean mayEnable(boolean optedIn, boolean permission, boolean usb,
                             boolean hasSession, boolean retainedTicket) {
        return optedIn && permission && usb && !hasSession && !retainedTicket;
    }

    // Backend checks session and retained-ticket recovery grace under its ownership lock.
    static boolean enableWireless(Context c) {
        if (!enabled(c) || !granted(c) || !WirelessAdbBackend.usbEnabled(c)) return false;
        try {
            if (WirelessAdbBackend.wirelessDebuggingEnabled(c)) return true;
            boolean written = Settings.Global.putInt(c.getContentResolver(), "adb_wifi_enabled", 1);
            boolean ready = written && WirelessAdbBackend.wirelessDebuggingEnabled(c);
            android.util.Log.i("OnyxWadb", "Opt-in Wireless debugging startup verified=" + ready);
            return ready;
        } catch (RuntimeException denied) {
            android.util.Log.w("OnyxWadb", "Automatic Wireless debugging unavailable: "
                    + denied.getClass().getSimpleName());
            return false;
        }
    }
}
