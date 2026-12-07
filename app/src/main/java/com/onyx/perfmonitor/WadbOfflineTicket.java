package com.onyx.perfmonitor;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import java.io.IOException;
import java.security.SecureRandom;

/** Private per-launch capability. Never passed on the command line or logged. */
final class WadbOfflineTicket {
    private static final String PREFS = "wadb_offline_ticket";
    final String secret;
    final int pid;
    final long ticks;
    final int boot;
    WadbOfflineTicket(String secret, int pid, long ticks, int boot) {
        this.secret = secret; this.pid = pid; this.ticks = ticks; this.boot = boot;
    }
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    private static int boot(Context c) {
        try { return Settings.Global.getInt(c.getContentResolver(), Settings.Global.BOOT_COUNT, -1); }
        catch (RuntimeException unavailable) { return -1; }
    }
    static synchronized WadbOfflineTicket load(Context c) {
        SharedPreferences p = prefs(c);
        String secret = p.getString("secret", "");
        int pid = p.getInt("pid", -1), savedBoot = p.getInt("boot", -1);
        long ticks = p.getLong("ticks", -1);
        int now = boot(c);
        if (savedBoot >= 0 && now >= 0 && savedBoot != now) { p.edit().clear().commit(); return null; }
        return secret.matches("[0-9a-f]{64}") && pid > 0 && ticks >= 0
                ? new WadbOfflineTicket(secret, pid, ticks, savedBoot) : null;
    }
    static synchronized WadbOfflineTicket create(Context c, int pid, long ticks) throws IOException {
        if (load(c) != null || ticks < 0) throw new IOException("Previous helper must be resolved");
        byte[] bytes = new byte[32];
        new SecureRandom().nextBytes(bytes);
        StringBuilder hex = new StringBuilder(64);
        for (byte b : bytes) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        WadbOfflineTicket t = new WadbOfflineTicket(hex.toString(), pid, ticks, boot(c));
        if (!prefs(c).edit().putString("secret", t.secret).putInt("pid", pid)
                .putLong("ticks", ticks).putInt("boot", t.boot).commit())
            throw new IOException("Cannot save helper capability");
        return t;
    }
    static synchronized void clear(Context c, WadbOfflineTicket expected) {
        WadbOfflineTicket current = load(c);
        if (expected != null && current != null && current.secret.equals(expected.secret))
            prefs(c).edit().clear().commit();
    }
    static boolean matches(String expected, String candidate) {
        return expected != null && candidate != null && java.security.MessageDigest.isEqual(
                expected.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                candidate.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }
}
