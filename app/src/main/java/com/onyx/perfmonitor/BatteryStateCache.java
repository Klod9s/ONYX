package com.onyx.perfmonitor;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.BatteryManager;
import android.os.Build;

/** One process-wide, generation-owned battery snapshot. No timer or service. */
final class BatteryStateCache {
    private static final IntentFilter FILTER = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
    private static Object owner;
    private static int generation;
    private static Context registeredContext;
    private static BroadcastReceiver receiver;
    private static State latest;
    private static long lastStickyRead = -1;

    private BatteryStateCache() {}

    static final class State {
        final int level, tempTenths, status, voltageMv;
        final boolean unplugged;

        State(Intent intent) {
            int rawLevel = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            level = rawLevel >= 0 && scale > 0 ? Math.round(rawLevel * 100f / scale) : -1;
            tempTenths = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1);
            status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
            voltageMv = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1);
            unplugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) == 0;
        }

        boolean charging() {
            return status == BatteryManager.BATTERY_STATUS_CHARGING
                    || status == BatteryManager.BATTERY_STATUS_FULL;
        }
    }

    private static State sticky(Context context) {
        try {
            Intent intent = context.registerReceiver(null, FILTER);
            return intent == null ? null : new State(intent);
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    static synchronized State read(Context context, Object requester, int lease,
                                   boolean freshRecordingPower, boolean refreshPowerState, long now) {
        // One-off device checks must neither acquire nor release a live receiver.
        if (lease == 0 || !OverlayMetricsStore.isCurrentGeneration(lease))
            return sticky(context);
        boolean freshRegistration = false;
        if (owner != requester || generation != lease) {
            clear();
            owner = requester;
            generation = lease;
            Context app = context.getApplicationContext();
            BroadcastReceiver candidate = new BroadcastReceiver() {
                @Override public void onReceive(Context ignored, Intent intent) {
                    synchronized (BatteryStateCache.class) {
                        if (receiver == this && Intent.ACTION_BATTERY_CHANGED.equals(intent.getAction())
                                && OverlayMetricsStore.isCurrentGeneration(generation))
                            latest = new State(intent);
                    }
                }
            };
            try {
                // ACTION_BATTERY_CHANGED is a protected system-only broadcast.
                Intent initial = Build.VERSION.SDK_INT >= 33
                        ? app.registerReceiver(candidate, FILTER, Context.RECEIVER_EXPORTED)
                        : app.registerReceiver(candidate, FILTER);
                registeredContext = app;
                receiver = candidate;
                latest = initial == null ? null : new State(initial);
                lastStickyRead = now;
                freshRegistration = initial != null;
            } catch (RuntimeException unavailable) {
                // Preserve the old sticky-query path if registration is restricted.
                receiver = null;
            }
        }
        // Power/current calibration still gets a bounded fresh sticky snapshot,
        // even if the OEM defers delivery of dynamic broadcasts.
        if ((freshRecordingPower && !freshRegistration) || receiver == null || latest == null
                || (refreshPowerState && SamplingCadence.due(now, lastStickyRead, 2000))) {
            State fresh = sticky(context);
            if (fresh != null) latest = fresh;
            lastStickyRead = now;
            if (fresh == null && (receiver == null || freshRecordingPower)) latest = null;
        }
        return latest;
    }

    static synchronized void release(Object requester) {
        if (owner == requester) clear();
    }

    private static void clear() {
        if (receiver != null && registeredContext != null) {
            try { registeredContext.unregisterReceiver(receiver); }
            catch (RuntimeException ignored) {}
        }
        owner = null;
        generation = 0;
        registeredContext = null;
        receiver = null;
        latest = null;
        lastStickyRead = -1;
    }
}
