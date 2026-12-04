package com.onyx.perfmonitor;

import android.content.ComponentName;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.widget.Toast;

import rikka.shizuku.Shizuku;

/** Owns Shizuku permission, binder, and user-service lifecycle. */
final class ShizukuController {
    private static final int REQUEST_CODE = 1001;

    private final MainActivity activity;
    private final Shizuku.UserServiceArgs serviceArgs;
    private boolean holdsShizukuClient = false;

    private final Shizuku.OnRequestPermissionResultListener permissionListener;

    private final ServiceConnection serviceConnection =
            new ServiceConnection();

    private final Shizuku.OnBinderReceivedListener binderReceivedListener;

    private final Shizuku.OnBinderDeadListener binderDeadListener;
    private long bindRequestedAtMs = 0;

    ShizukuController(MainActivity activity) {
        this.activity = activity;

        permissionListener = (requestCode, grantResult) -> {
            if (requestCode != REQUEST_CODE) return;

            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                Toast.makeText(this.activity,
                        "Shizuku permission granted!",
                        Toast.LENGTH_SHORT).show();
                startService();
            } else {
                Toast.makeText(this.activity,
                        "Shizuku permission denied.",
                        Toast.LENGTH_SHORT).show();
            }
        };

        binderReceivedListener = () -> {
            this.activity.cachedMonitoringMode = "";
            if (this.activity.monitoringEngine != null) {
                this.activity.monitoringEngine.resetMonitoringModeCheck();
            }

            this.activity.runOnUiThread(() -> {
                this.activity.shizukuBindRequested = false;
                startService();
            });
        };

        binderDeadListener = () -> {
            setService(null);
            if (this.activity.monitoringEngine != null) {
                this.activity.monitoringEngine.onShizukuDisconnected();
            }
            this.activity.shizukuBindRequested = false;
            this.activity.runOnUiThread(() ->
                    this.activity.setStatus("SHIZUKU · DISCONNECTED", true));
        };

        serviceArgs = new Shizuku.UserServiceArgs(
                new ComponentName(
                        activity.getPackageName(),
                        ShizukuShellService.class.getName()
                )
        )
                .daemon(false)
                .processNameSuffix("onyx")
                .debuggable(false)
                .version(11);
    }

    private static final java.util.concurrent.atomic.AtomicInteger ACTIVE_CLIENTS =
            new java.util.concurrent.atomic.AtomicInteger(0);

    static void acquireUserServiceClient() {
        ACTIVE_CLIENTS.incrementAndGet();
    }

    /** Decrements the count and returns true only when no clients remain. */
    static boolean releaseUserServiceClient() {
        int remaining = ACTIVE_CLIENTS.updateAndGet(v -> Math.max(0, v - 1));
        return remaining == 0;
    }

    void registerListeners() {
        Shizuku.addBinderDeadListener(binderDeadListener);
        Shizuku.addBinderReceivedListener(binderReceivedListener);
        Shizuku.addRequestPermissionResultListener(permissionListener);
    }

    void unregisterListeners() {
        Shizuku.removeBinderDeadListener(binderDeadListener);
        Shizuku.removeBinderReceivedListener(binderReceivedListener);
        Shizuku.removeRequestPermissionResultListener(permissionListener);
    }

    void startService() {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        if (!Shizuku.pingBinder()) {
            activity.shizukuBindRequested = false;
            Toast.makeText(activity,
                    "Shizuku is not running.",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        if (Shizuku.checkSelfPermission()
                != PackageManager.PERMISSION_GRANTED) {
            activity.shizukuBindRequested = false;
            requestAccess();
            return;
        }

        boolean acquiredHere = false;
        try {
            if (activity.shizukuService != null
                    && activity.shizukuService.asBinder().pingBinder()
                    && activity.monitoringEngine != null
                    && activity.monitoringEngine.hasLiveShizukuService()) {
                activity.shizukuBindRequested = false;
                return;
            }
            long now = android.os.SystemClock.elapsedRealtime();
            if (activity.shizukuBindRequested && now - bindRequestedAtMs < 4000) {
                return;
            }

            // A responsive Activity proxy is not proof the engine still owns
            // a usable connection. Rebind through the existing shared client.
            setService(null);
            activity.shizukuBindRequested = true;
            bindRequestedAtMs = now;
            if (!holdsShizukuClient) {
                holdsShizukuClient = true;
                acquiredHere = true;
                acquireUserServiceClient();
            }
            Shizuku.bindUserService(serviceArgs, serviceConnection);
        } catch (Exception e) {
            if (acquiredHere) {
                holdsShizukuClient = false;
                releaseUserServiceClient();
            }
            Toast.makeText(activity,
                    "Failed to start Shizuku service: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
            activity.shizukuBindRequested = false;
        }
    }

    void unbindService() {
        setService(null);
        activity.shizukuBindRequested = false;
        if (holdsShizukuClient && serviceArgs != null) {
            holdsShizukuClient = false;
            boolean removeService = releaseUserServiceClient()
                    && !FloatingFpsService.isOverlayAttached;
            try {
                Shizuku.unbindUserService(serviceArgs, serviceConnection, removeService);
            } catch (Exception ignored) {
            }
        }
    }

    private void requestAccess() {
        if (!Shizuku.pingBinder()) {
            Toast.makeText(activity,
                    "Shizuku is not running. Please start it first.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        if (Shizuku.isPreV11()) {
            Toast.makeText(activity,
                    "Your Shizuku version is not supported.",
                    Toast.LENGTH_LONG).show();
            return;
        }

        if (Shizuku.checkSelfPermission()
                == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(activity,
                    "Shizuku access already granted!",
                    Toast.LENGTH_SHORT).show();
            return;
        }

        Shizuku.requestPermission(REQUEST_CODE);
    }

    private void setService(IOnyxUserService service) {
        activity.shizukuService = service;
        if (activity.monitoringEngine != null) {
            activity.monitoringEngine.setShizukuService(service);
        }
    }

    private final class ServiceConnection
            implements android.content.ServiceConnection {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (binder == null || !binder.pingBinder()) return;
            if (activity.isFinishing() || activity.isDestroyed()) return;

            setService(IOnyxUserService.Stub.asInterface(binder));
            activity.shizukuBindRequested = false;
            activity.runOnUiThread(() -> {
                if (!activity.isFinishing() && !activity.isDestroyed()) {
                    Toast.makeText(activity,
                            "Shizuku service connected!",
                            Toast.LENGTH_SHORT).show();
                }
            });
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            setService(null);
            activity.shizukuBindRequested = false;
            if (Shizuku.pingBinder()) {
                activity.runOnUiThread(ShizukuController.this::startService);
            }
        }
    }
}
