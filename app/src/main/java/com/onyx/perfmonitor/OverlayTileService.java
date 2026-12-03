package com.onyx.perfmonitor;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import androidx.annotation.RequiresApi;

@RequiresApi(Build.VERSION_CODES.N)
public class OverlayTileService extends TileService {

    private static final String PREFS = "overlay_settings";

    /** Notifies SystemUI to refresh the tile when overlay state changes elsewhere. */
    static void requestSync(Context context) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;
        try {
            Context app = context.getApplicationContext();
            requestListeningState(app, new ComponentName(app, OverlayTileService.class));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onTileAdded() {
        super.onTileAdded();
        updateTile(isOverlayActive());
    }

    @Override
    public void onStartListening() {
        super.onStartListening();
        updateTile(isOverlayActive());
    }

    @Override
    public void onClick() {
        super.onClick();

        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        if (isOverlayActive() || prefs.getBoolean("overlay_enabled", false)) {
            stopService(new Intent(this, FloatingFpsService.class));
            FloatingFpsService.isOverlayAttached = false;
            OverlayProfileStore.clearForeground();
            prefs.edit()
                    .putBoolean("overlay_enabled", false)
                    .putBoolean("overlay_engine_active", false)
                    .apply();
            updateTile(false);
            return;
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M
                && !Settings.canDrawOverlays(this)) {
            Intent permIntent = new Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            permIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

            launchSettingsAndCollapse(permIntent);
            updateTile(false);
            return;
        }

        prefs.edit().putBoolean("overlay_enabled", true).apply();

        Intent serviceIntent = new Intent(this, FloatingFpsService.class);
        // Only hand off sampling to the service when MainActivity's Monitor tab
        // isn't already actively sampling, avoiding two engines running at once.
        if (!OverlayMetricsStore.isAppSamplingNeeded()) {
            serviceIntent.setAction(FloatingFpsService.ACTION_ENGINE_HANDOFF);
            serviceIntent.putExtra(FloatingFpsService.EXTRA_REATTACH, true);
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent);
            } else {
                startService(serviceIntent);
            }
            // A successful start request is not a successful window attachment.
            // setAttached() requests a fresh tile state after attachment.
            updateTile(isOverlayActive());
        } catch (Exception ignored) {
            prefs.edit()
                    .putBoolean("overlay_enabled", false)
                    .putBoolean("overlay_engine_active", false)
                    .apply();
            updateTile(false);
        }
    }

    private boolean isOverlayActive() {
        return FloatingFpsService.isOverlayAttached;
    }

    private void updateTile(boolean active) {
        Tile tile = getQsTile();
        if (tile == null) return;
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.setSubtitle(active ? "On" : "Off");
        }
        tile.updateTile();
    }

    @SuppressWarnings("deprecation")
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    private void launchSettingsAndCollapse(Intent intent) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            PendingIntent pi = PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            startActivityAndCollapse(pi);
        } else {
            startActivityAndCollapse(intent);
        }
    }
}